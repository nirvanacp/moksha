//! Local servelets: an applet's backend, a wasm module that runs on the phone.
//!
//! A servelet has one SQLite database per `servelet.json` id, at
//! `<files>/servelets/_shared/<id>/data.sqlite3`; `_` is not allowed in an applet id, so the
//! folder cannot meet an applet's. Every applet that bundles a servelet of that id uses it, and a
//! newer build of the module opens the same database, whose own schema migrations bring it up to
//! date. Running instances and compiled modules are keyed by the id and the module's SHA-256, so
//! applets that bundle the same build share one instance. Each request carries the requesting
//! applet's id as its `caller`, so the servelet can keep each applet's data to that applet.
//!
//! The id comes from the applet's own bundle, so the host decides who may open the shared
//! database: `members.json` beside it maps each member applet to the module SHA-256 it last ran.
//! A member may open it with any build, so updates keep their data. Another applet joins only
//! with the module a member last ran or has installed now, so the order in which updated applets
//! are first opened does not matter; the first applet to open a database without members joins,
//! which also takes in a database from a version that kept no members. An applet that may not
//! join gets its own database at `<servelets>/<applet>/<service>/`, and the host logs why.
//! Known limit of 0.3.0: a member is trusted with any later build, so an applet that joined with
//! the genuine module can update to another one and read every member's rows. Binding membership
//! to the publisher closes this; until then a bundle may not use one servelet id twice.
//!
//! One worker thread, `moksha-servelet`, owns every running servelet. It opens one at its first
//! request, compiles each module once, and answers a job with the JSON of a `ServiceResponse` or
//! `ServiceFailed` shell event, which the shell relays back to `dispatch`, so a local reply
//! finishes the operation the same way a remote one does.
//!
//! Earlier versions kept a database per build at `_shared/<id>/<sha256>/`; a member's first use of
//! an id moves the one of the running build, else the most recently changed, to `_shared/<id>/`
//! and merges the others into it. Before that, each applet had its own database at
//! `<servelets>/<applet>/<service>/`; a member's first request merges it into the shared one. A
//! merge first opens both databases with the running module, so its migrations give them the same
//! schema, then copies in one transaction every row the shared database lacks, table by table,
//! drops copied rows whose parent row was not copied, and gives the rows of an `owner` column left
//! empty to the applet the old file belonged to. Only after the commit is the old file renamed to
//! `data.sqlite3.merged`; a failed merge leaves it in place and is logged once with its reason.
use crate::sink::{EventSink, Logger, deliver};
use moksha_contracts::{ErrorCode, ShellEvent};
use moksha_servelet_runtime::{Compiled, Failure, Level, Limits, Log, Request, Servelet};
use rusqlite::{Connection, TransactionBehavior};
use std::{
    collections::{BTreeMap, BTreeSet},
    panic::{AssertUnwindSafe, catch_unwind},
    path::{Path, PathBuf},
    sync::{
        Arc, Mutex, OnceLock,
        mpsc::{Sender, channel},
    },
    time::{Instant, SystemTime},
};

/// Requests waiting for the worker, at most; one more is refused with `QuotaExceeded`.
const QUEUED_MAX: usize = 64;
/// Requests of one applet waiting for the worker, at most, so one applet cannot fill the queue.
const QUEUED_PER_APPLET_MAX: usize = 32;
/// Running servelets kept open; opening another drops the least recently used.
const INSTANCES_MAX: usize = 3;
/// Compiled modules kept; compiling another drops the least recently used.
const MODULES_MAX: usize = 3;
/// The folder of the shared databases inside the worker's root.
const SHARED: &str = "_shared";
/// A servelet's database file in its folder.
const DATABASE: &str = "data.sqlite3";
/// Added to an old database file once its rows are in the shared one.
const MERGED: &str = ".merged";
/// The applets that may open a shared database, beside it: applet id to module SHA-256.
const MEMBERS: &str = "members.json";
/// The method of the host's erase request: the servelet deletes the caller's data. Applets cannot
/// send it, because `services::route` takes only the HTTP methods.
const ERASE: &str = "ERASE";

/// A local service of an installed revision, read from its `servelets/<service>/servelet.json`.
#[derive(Clone, Debug)]
pub struct LocalServelet {
    /// The servelet's own id from `servelet.json`, which may differ from the service id.
    pub id: String,
    pub wasm: PathBuf,
    pub sha256: String,
}

impl LocalServelet {
    /// The same build: the same id and module, so one running instance serves both.
    pub fn same(&self, other: &LocalServelet) -> bool {
        self.id == other.id && self.sha256 == other.sha256
    }

    fn name(&self) -> String {
        format!("{}@{}", self.id, &self.sha256[..8.min(self.sha256.len())])
    }

    /// The folder of the database every build of this id uses.
    fn directory(&self, root: &Path) -> PathBuf {
        root.join(SHARED).join(&self.id)
    }
}

pub struct ServeletJob {
    pub request_id: u64,
    pub applet_id: String,
    pub service_id: String,
    pub servelet: LocalServelet,
    pub request: Request,
    /// Each installed applet that bundles a servelet of this id, to the module SHA-256 its current
    /// revision bundles, so a member updated but not yet run admits the applets that match it.
    pub installed: BTreeMap<String, String>,
}

/// One applet's servelet that `erase_applet` clears.
pub struct ErasedServelet {
    pub servelet: LocalServelet,
    /// The other installed applets that bundle a servelet of the same id, with their copies, a
    /// copy of the same module first. When there are any, only this applet's data goes.
    pub copies: Vec<(String, LocalServelet)>,
}

enum Message {
    /// A request, with the applet's generation when it was queued.
    Handle(ServeletJob, u64),
    /// The applet stopped using its servelets; one no applet uses any more stops.
    Drop(String),
    /// Deletes the applet's data in its servelets and its databases from earlier versions.
    Erase(String, Vec<ErasedServelet>),
    /// No installed applet bundles a servelet of this id any more: its database is deleted.
    Retire(LocalServelet),
}

struct Instance {
    servelet_ref: LocalServelet,
    /// The shared database, or the own database of an applet that may not open it.
    database: PathBuf,
    /// The applets that sent it requests since they last closed.
    users: BTreeSet<String>,
    servelet: Servelet,
}

#[derive(Default)]
struct Applet {
    /// Raised when the applet closes or its data is erased; older queued requests are skipped.
    generation: u64,
    queued: usize,
}

// Process lifetime, like the storage worker. Control messages are never refused, so the channel
// is unbounded and `APPLETS` bounds the requests alone.
static MESSAGES: OnceLock<Sender<Message>> = OnceLock::new();
static APPLETS: Mutex<BTreeMap<String, Applet>> = Mutex::new(BTreeMap::new());

fn applets() -> std::sync::MutexGuard<'static, BTreeMap<String, Applet>> {
    APPLETS.lock().unwrap_or_else(|e| e.into_inner())
}

pub fn initialized() -> bool {
    MESSAGES.get().is_some()
}

pub fn start(root: PathBuf, sink: Arc<dyn EventSink>, logger: Arc<dyn Logger>) -> Result<(), String> {
    if initialized() {
        return Ok(());
    }
    let (sender, receiver) = channel::<Message>();
    std::thread::Builder::new()
        .name("moksha-servelet".into())
        .spawn(move || {
            let mut worker = Worker {
                root,
                logger,
                instances: Vec::new(),
                modules: Vec::new(),
                prepared: BTreeSet::new(),
                unmerged: BTreeSet::new(),
                refused: BTreeSet::new(),
            };
            for message in receiver {
                match message {
                    Message::Handle(job, generation) => {
                        let current = {
                            let mut applets = applets();
                            let applet = applets.entry(job.applet_id.clone()).or_default();
                            applet.queued = applet.queued.saturating_sub(1);
                            applet.generation
                        };
                        let event = if current != generation {
                            failed(job.request_id, ErrorCode::Retired, format!("The applet closed before servelet {} answered", job.service_id))
                        } else {
                            catch_unwind(AssertUnwindSafe(|| worker.handle(&job))).unwrap_or_else(|_| {
                                worker.close(&job.servelet);
                                failed(job.request_id, ErrorCode::ServiceFailure, format!("Servelet {} failed", job.service_id))
                            })
                        };
                        deliver(&*sink, &event);
                    }
                    Message::Drop(applet_id) => worker.drop_applet(&applet_id),
                    Message::Erase(applet_id, servelets) => {
                        if catch_unwind(AssertUnwindSafe(|| worker.erase(&applet_id, &servelets))).is_err() {
                            worker.log(Level::Error, &format!("erasing the servelet data of {applet_id} failed"));
                        }
                    }
                    Message::Retire(servelet) => worker.retire(&servelet),
                }
            }
        })
        .map_err(|e| e.to_string())?;
    MESSAGES.set(sender).map_err(|_| "Servelet worker already configured".into())
}

/// Queues a request; false when the queue is full or the worker never started.
pub fn submit(job: ServeletJob) -> bool {
    let Some(messages) = MESSAGES.get() else { return false };
    let generation = {
        let mut applets = applets();
        if applets.values().map(|a| a.queued).sum::<usize>() >= QUEUED_MAX {
            return false;
        }
        let applet = applets.entry(job.applet_id.clone()).or_default();
        if applet.queued >= QUEUED_PER_APPLET_MAX {
            return false;
        }
        applet.queued += 1;
        applet.generation
    };
    let applet_id = job.applet_id.clone();
    let sent = messages.send(Message::Handle(job, generation)).is_ok();
    if !sent && let Some(applet) = applets().get_mut(&applet_id) {
        applet.queued = applet.queued.saturating_sub(1);
    }
    sent
}

/// Skips the applet's queued requests from now on.
fn cancel_queued(applet_id: &str) {
    let mut applets = applets();
    let applet = applets.entry(applet_id.into()).or_default();
    applet.generation += 1;
}

/// The applet closed or changed: its queued requests are skipped, and a servelet that no other
/// open applet uses stops. The next request opens it again.
pub fn drop_applet(applet_id: &str) {
    cancel_queued(applet_id);
    if let Some(messages) = MESSAGES.get() {
        let _ = messages.send(Message::Drop(applet_id.into()));
    }
}

/// Skips the applet's queued requests and deletes its servelet data: a servelet only this applet
/// bundles loses its database, a shared one deletes the applet's data on request.
pub fn erase_applet(applet_id: &str, servelets: Vec<ErasedServelet>) {
    cancel_queued(applet_id);
    if let Some(messages) = MESSAGES.get() {
        let _ = messages.send(Message::Erase(applet_id.into(), servelets));
    }
}

/// No installed applet bundles a servelet of this id any more; see `Message::Retire`.
pub fn retire(servelet: LocalServelet) {
    if let Some(messages) = MESSAGES.get() {
        let _ = messages.send(Message::Retire(servelet));
    }
}

struct Worker {
    root: PathBuf,
    logger: Arc<dyn Logger>,
    /// Most recently used last.
    instances: Vec<Instance>,
    /// By module SHA-256, most recently used last.
    modules: Vec<(String, Compiled)>,
    /// Servelet ids whose databases from per-build folders were already looked for.
    prepared: BTreeSet<String>,
    /// Old databases whose merge failed; they are tried again after a restart.
    unmerged: BTreeSet<PathBuf>,
    /// Applet and servelet ids already logged as kept out of the shared database.
    refused: BTreeSet<(String, String)>,
}

impl Worker {
    fn log(&self, level: Level, line: &str) {
        self.logger.servelet_line(level, line);
    }

    fn handle(&mut self, job: &ServeletJob) -> ShellEvent {
        let started = Instant::now();
        let database = self.database(job);
        // Only a member's module opens the shared database, also to merge older databases in.
        if database == job.servelet.directory(&self.root).join(DATABASE) {
            self.prepare(&job.servelet);
            self.adopt_legacy(job);
        }
        let index = match self.instance(&job.servelet, &database) {
            Ok(index) => index,
            Err(failure) => {
                self.log(Level::Error, &format!("{} for {}/{}: {failure}", job.servelet.name(), job.applet_id, job.service_id));
                return failure_event(job, failure);
            }
        };
        self.instances[index].users.insert(job.applet_id.clone());
        let opened = started.elapsed();
        let result = self.instances[index].servelet.handle(&job.request);
        let outcome = match &result {
            Ok(response) => response.status.to_string(),
            Err(failure) => failure.to_string(),
        };
        self.log(
            Level::Debug,
            &format!(
                "{} for {}/{} {} {} {outcome} in {} ms (open {} ms)",
                job.servelet.name(),
                job.applet_id,
                job.service_id,
                job.request.method,
                job.request.path,
                started.elapsed().as_millis(),
                opened.as_millis()
            ),
        );
        match result {
            Ok(response) => ShellEvent::ServiceResponse { request_id: job.request_id, status: response.status, body: response.body },
            Err(failure) => {
                // A trapped or stopped module may have left its memory in any state.
                if matches!(failure, Failure::Trap(_) | Failure::Deadline) {
                    self.instances.remove(index);
                }
                failure_event(job, failure)
            }
        }
    }

    /// The database the job's applet opens: the shared one when the applet is a member or may
    /// join, else its own. See the module documentation.
    fn database(&mut self, job: &ServeletJob) -> PathBuf {
        let servelet = &job.servelet;
        let directory = servelet.directory(&self.root);
        let mut members = self.members(servelet).unwrap_or_default();
        match members.get(&job.applet_id) {
            Some(sha256) if *sha256 == servelet.sha256 => return directory.join(DATABASE),
            // A member that changed its build, or an applet that joins.
            Some(_) => {}
            None if members.is_empty()
                || members.iter().any(|(applet, sha256)| {
                    *sha256 == servelet.sha256 || job.installed.get(applet).is_some_and(|now| *now == servelet.sha256)
                }) => {}
            None => {
                if self.refused.insert((job.applet_id.clone(), servelet.id.clone())) {
                    let builds = members.iter().map(|(applet, sha256)| format!("{applet}@{}", &sha256[..8.min(sha256.len())])).collect::<Vec<_>>();
                    self.log(
                        Level::Info,
                        &format!(
                            "{}: {} uses its own database, because the shared one admits only the modules its members run ({})",
                            servelet.name(),
                            job.applet_id,
                            builds.join(", ")
                        ),
                    );
                }
                return self.root.join(&job.applet_id).join(&job.service_id).join(DATABASE);
            }
        }
        members.insert(job.applet_id.clone(), servelet.sha256.clone());
        if let Err(e) = write_members(&directory, &members) {
            self.log(Level::Error, &format!("{}: cannot record {} as a member: {e}", servelet.name(), job.applet_id));
        }
        directory.join(DATABASE)
    }

    /// The members of the servelet's shared database; `None` when none are recorded, as for a new
    /// database or one from a version that kept no members.
    fn members(&self, servelet: &LocalServelet) -> Option<BTreeMap<String, String>> {
        let file = servelet.directory(&self.root).join(MEMBERS);
        let bytes = std::fs::read(&file).ok()?;
        match serde_json::from_slice(&bytes) {
            Ok(members) => Some(members),
            Err(e) => {
                self.log(Level::Error, &format!("{}: {} is not readable, so the next applet joins as the first member: {e}", servelet.name(), file.display()));
                None
            }
        }
    }

    /// The running instance of the servelet on `database`, opened when missing.
    fn instance(&mut self, servelet: &LocalServelet, database: &Path) -> Result<usize, Failure> {
        if let Some(index) = self.instances.iter().position(|i| i.servelet_ref.same(servelet) && i.database == database) {
            let instance = self.instances.remove(index);
            self.instances.push(instance);
            return Ok(self.instances.len() - 1);
        }
        if self.instances.len() >= INSTANCES_MAX {
            self.instances.remove(0);
        }
        let compiled = self.compiled(servelet)?;
        if let Some(directory) = database.parent() {
            std::fs::create_dir_all(directory)
                .map_err(|e| Failure::Unavailable(format!("cannot create its data directory: {e}")))?;
        }
        let opened = Servelet::open_compiled(&compiled, database, Limits::default(), self.lines(servelet))?;
        self.instances.push(Instance { servelet_ref: servelet.clone(), database: database.to_path_buf(), users: BTreeSet::new(), servelet: opened });
        Ok(self.instances.len() - 1)
    }

    /// The servelet's log lines, named after its build.
    fn lines(&self, servelet: &LocalServelet) -> Log {
        let name = servelet.name();
        let logger = self.logger.clone();
        Box::new(move |level: Level, line: &str| logger.servelet_line(level, &format!("{name}: {line}")))
    }

    /// The compiled module, compiled at its first use.
    fn compiled(&mut self, servelet: &LocalServelet) -> Result<Compiled, Failure> {
        if let Some(index) = self.modules.iter().position(|(sha256, _)| *sha256 == servelet.sha256) {
            let module = self.modules.remove(index);
            let compiled = module.1.clone();
            self.modules.push(module);
            return Ok(compiled);
        }
        let wasm = std::fs::read(&servelet.wasm).map_err(|e| Failure::Unavailable(format!("cannot read the module: {e}")))?;
        let compiled = Compiled::new(&wasm)?;
        if self.modules.len() >= MODULES_MAX {
            self.modules.remove(0);
        }
        self.modules.push((servelet.sha256.clone(), compiled.clone()));
        Ok(compiled)
    }

    /// Moves the databases of earlier versions, kept per build in `_shared/<id>/<sha256>/`, to the
    /// one database of the id, once per id: the one of this build, else the most recently changed,
    /// moves; the others merge into it.
    fn prepare(&mut self, servelet: &LocalServelet) {
        if !self.prepared.insert(servelet.id.clone()) {
            return;
        }
        let directory = servelet.directory(&self.root);
        let Ok(entries) = std::fs::read_dir(&directory) else { return };
        let mut builds: Vec<(bool, SystemTime, PathBuf)> = entries
            .filter_map(Result::ok)
            .map(|entry| entry.path())
            .filter(|path| path.join(DATABASE).is_file())
            .map(|path| {
                let current = path.file_name().is_some_and(|name| *name == *servelet.sha256);
                let changed = std::fs::metadata(path.join(DATABASE)).and_then(|m| m.modified()).unwrap_or(SystemTime::UNIX_EPOCH);
                (current, changed, path)
            })
            .collect();
        builds.sort_by(|a, b| (b.0, b.1).cmp(&(a.0, a.1)));
        for (_, _, build) in builds {
            if directory.join(DATABASE).exists() {
                self.merge(servelet, &build.join(DATABASE), None);
                continue;
            }
            match move_database(&build, &directory) {
                Ok(()) => {
                    let _ = std::fs::remove_dir(&build);
                    self.log(Level::Info, &format!("{}: moved the database of {} to {}", servelet.name(), build.display(), directory.display()));
                }
                Err(e) => self.log(Level::Error, &format!("{}: cannot move the database of {}: {e}", servelet.name(), build.display())),
            }
        }
    }

    /// Merges the applet's database from the per-applet layout of earlier versions into the
    /// shared one; see the module documentation.
    fn adopt_legacy(&mut self, job: &ServeletJob) {
        let old = self.root.join(&job.applet_id).join(&job.service_id).join(DATABASE);
        if !old.is_file() || self.unmerged.contains(&old) {
            return;
        }
        self.merge(&job.servelet, &old, Some(&job.applet_id));
    }

    /// Copies the rows of the old database at `old` that the servelet's database lacks into it,
    /// in one transaction, and then renames `old` to `data.sqlite3.merged`. `owner` is the applet
    /// the old database belonged to: rows of an `owner` column left empty become its.
    fn merge(&mut self, servelet: &LocalServelet, old: &Path, owner: Option<&str>) {
        let name = servelet.name();
        let directory = servelet.directory(&self.root);
        let shared = directory.join(DATABASE);
        let merged = (|| -> Result<usize, String> {
            let compiled = self.compiled(servelet).map_err(|e| e.to_string())?;
            std::fs::create_dir_all(&directory).map_err(|e| format!("cannot create {}: {e}", directory.display()))?;
            // No other connection writes while the rows move.
            self.instances.retain(|i| i.servelet_ref.id != servelet.id);
            // Opening runs the module's migrations, which bring both to its schema.
            for path in [old, shared.as_path()] {
                Servelet::open_compiled(&compiled, path, Limits::default(), self.lines(servelet))
                    .map_err(|e| format!("cannot open {}: {e}", path.display()))?;
            }
            let rows = merge_database(&shared, old, owner).map_err(|e| e.to_string())?;
            for suffix in ["", "-wal", "-shm"] {
                let from = PathBuf::from(format!("{}{suffix}", old.display()));
                if from.exists() {
                    std::fs::rename(&from, format!("{}{MERGED}{suffix}", old.display()))
                        .map_err(|e| format!("merged its rows, but cannot rename {}: {e}", from.display()))?;
                }
            }
            Ok(rows)
        })();
        match merged {
            Ok(rows) => {
                self.log(Level::Info, &format!("{name}: merged {rows} rows of {} into the shared database; the old file is now {}{MERGED}", old.display(), old.display()));
            }
            Err(e) => {
                if self.unmerged.insert(old.to_path_buf()) {
                    self.log(Level::Error, &format!("{name}: the old database {} stays: {e}", old.display()));
                }
            }
        }
    }

    fn close(&mut self, servelet: &LocalServelet) {
        self.instances.retain(|i| !i.servelet_ref.same(servelet));
    }

    fn drop_applet(&mut self, applet_id: &str) {
        for instance in &mut self.instances {
            instance.users.remove(applet_id);
        }
        self.instances.retain(|i| !i.users.is_empty());
    }

    fn erase(&mut self, applet_id: &str, servelets: &[ErasedServelet]) {
        self.drop_applet(applet_id);
        for erased in servelets {
            let directory = erased.servelet.directory(&self.root);
            if erased.copies.is_empty() {
                self.instances.retain(|i| i.servelet_ref.id != erased.servelet.id);
                if let Err(e) = remove_dir(&directory) {
                    self.log(Level::Error, &format!("{}: cannot delete its database: {e}", erased.servelet.name()));
                }
                continue;
            }
            // An applet that is not a member kept its data in its own database, deleted below.
            let mut members = self.members(&erased.servelet);
            if members.as_ref().is_some_and(|m| !m.contains_key(applet_id)) {
                continue;
            }
            // Only a member's copy runs on the shared database: an applet the members refuse
            // never runs its module there, not even to erase.
            let copy = erased.copies.iter().find(|(other, _)| members.as_ref().is_none_or(|m| m.contains_key(other)));
            match copy {
                Some((_, servelet)) => {
                    self.prepare(servelet);
                    if !directory.join(DATABASE).exists() {
                        continue;
                    }
                    let request = Request { method: ERASE.into(), path: "/".into(), body: None, caller: applet_id.into() };
                    let database = directory.join(DATABASE);
                    let result = self.instance(servelet, &database).and_then(|index| {
                        let result = self.instances[index].servelet.handle(&request);
                        if self.instances[index].users.is_empty() || result.is_err() {
                            self.instances.remove(index);
                        }
                        result
                    });
                    match result {
                        Ok(response) if (200..300).contains(&response.status) => {
                            self.log(Level::Info, &format!("{}: erased the data of {applet_id}", servelet.name()));
                        }
                        Ok(response) => self.log(
                            Level::Error,
                            &format!("{}: kept the data of {applet_id}; the servelet answered {} to {ERASE}", servelet.name(), response.status),
                        ),
                        Err(failure) => self.log(Level::Error, &format!("{}: kept the data of {applet_id}: {failure}", servelet.name())),
                    }
                }
                None => self.log(
                    Level::Info,
                    &format!("{}: kept the data of {applet_id}, because no other member bundles a module to run {ERASE}", erased.servelet.name()),
                ),
            }
            let Some(members) = members.as_mut() else { continue };
            members.remove(applet_id);
            if members.is_empty() {
                self.retire(&erased.servelet);
            } else if let Err(e) = write_members(&directory, members) {
                self.log(Level::Error, &format!("{}: cannot remove {applet_id} from its members: {e}", erased.servelet.name()));
            }
        }
        if let Err(e) = remove_dir(&self.root.join(applet_id)) {
            self.log(Level::Error, &format!("cannot delete the old servelet databases of {applet_id}: {e}"));
        }
    }

    fn retire(&mut self, servelet: &LocalServelet) {
        self.instances.retain(|i| i.servelet_ref.id != servelet.id);
        if let Err(e) = remove_dir(&servelet.directory(&self.root)) {
            self.log(Level::Error, &format!("{}: cannot delete its database: {e}", servelet.name()));
        }
    }
}

/// Replaces the members record in `directory`.
fn write_members(directory: &Path, members: &BTreeMap<String, String>) -> Result<(), String> {
    std::fs::create_dir_all(directory).map_err(|e| e.to_string())?;
    let json = serde_json::to_vec(members).map_err(|e| e.to_string())?;
    let partial = directory.join(format!("{MEMBERS}.partial"));
    std::fs::write(&partial, json).map_err(|e| e.to_string())?;
    std::fs::rename(&partial, directory.join(MEMBERS)).map_err(|e| e.to_string())
}

/// Moves `data.sqlite3` and its journal files from one folder to another.
fn move_database(from: &Path, to: &Path) -> std::io::Result<()> {
    for suffix in ["", "-wal", "-shm"] {
        let file = from.join(format!("{DATABASE}{suffix}"));
        if file.exists() {
            std::fs::rename(&file, to.join(format!("{DATABASE}{suffix}")))?;
        }
    }
    Ok(())
}

/// A column of a table, as `PRAGMA table_info` gives it: name, declared type and primary key
/// position (0 when not part of it).
type Column = (String, String, i64);

/// Copies the rows of `old` that `shared` lacks into it, in one transaction, and returns how
/// many. Both must be at the same schema version with the same tables and columns. A row whose
/// key `shared` already has stays as `shared` has it, and a copied row whose parent row was not
/// copied (its key was taken) is dropped again, so a merge that failed before still goes through.
/// A table keyed by an integer id is refused, because the same id may name different rows in the
/// two files. With `owner`, an `owner` column left NULL in the copied rows' keys is set to it.
fn merge_database(shared: &Path, old: &Path, owner: Option<&str>) -> Result<usize, String> {
    let mut db = Connection::open(shared).map_err(|e| e.to_string())?;
    db.busy_timeout(std::time::Duration::from_secs(1)).map_err(|e| e.to_string())?;
    // Off while the rows move, in any table order; `drop_orphans` checks the keys before the commit.
    db.execute_batch("PRAGMA foreign_keys = OFF").map_err(|e| e.to_string())?;
    db.execute("ATTACH DATABASE ?1 AS old", [old.to_string_lossy()]).map_err(|e| e.to_string())?;
    let version = |schema: &str| db.query_row(&format!("PRAGMA {schema}.user_version"), [], |row| row.get::<_, i64>(0));
    let (new_version, old_version) = (version("main").map_err(|e| e.to_string())?, version("old").map_err(|e| e.to_string())?);
    if new_version != old_version {
        return Err(format!("its schema version is {old_version}, the shared one's {new_version}"));
    }
    let tx = db.transaction_with_behavior(TransactionBehavior::Immediate).map_err(|e| e.to_string())?;
    let rows = copy_tables(&tx, owner)?;
    let rows = rows.saturating_sub(drop_orphans(&tx)?);
    tx.commit().map_err(|e| e.to_string())?;
    db.execute_batch("DETACH DATABASE old").map_err(|e| e.to_string())?;
    Ok(rows)
}

fn copy_tables(db: &Connection, owner: Option<&str>) -> Result<usize, String> {
    let tables = {
        let mut statement = db
            .prepare("SELECT name FROM old.sqlite_schema WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY rowid")
            .map_err(|e| e.to_string())?;
        statement.query_map([], |row| row.get::<_, String>(0)).and_then(Iterator::collect::<Result<Vec<String>, _>>).map_err(|e| e.to_string())?
    };
    let mut rows = 0;
    for table in tables {
        let columns = table_columns(db, "main", &table)?;
        if columns.is_empty() || columns != table_columns(db, "old", &table)? {
            return Err(format!("table {table} differs between the two files"));
        }
        let keys: Vec<&Column> = columns.iter().filter(|c| c.2 > 0).collect();
        if keys.len() == 1 && keys[0].1.eq_ignore_ascii_case("INTEGER") {
            return Err(format!("table {table} is keyed by an integer id, which may name different rows in the two files"));
        }
        let quoted = |names: &mut dyn Iterator<Item = &String>| names.map(|n| format!("\"{}\"", n.replace('"', "\"\""))).collect::<Vec<_>>().join(", ");
        let table_name = format!("\"{}\"", table.replace('"', "\"\""));
        let list = quoted(&mut columns.iter().map(|c| &c.0));
        rows += db
            .execute(&format!("INSERT OR IGNORE INTO main.{table_name} ({list}) SELECT {list} FROM old.{table_name} EXCEPT SELECT {list} FROM main.{table_name}"), [])
            .map_err(|e| format!("table {table}: {e}"))?;
        if let Some(owner) = owner
            && !keys.is_empty()
            && columns.iter().any(|c| c.0 == "owner")
        {
            let key_list = quoted(&mut keys.iter().map(|c| &c.0));
            db.execute(
                &format!("UPDATE main.{table_name} SET owner = ?1 WHERE owner IS NULL AND ({key_list}) IN (SELECT {key_list} FROM old.{table_name})"),
                [owner],
            )
            .map_err(|e| format!("table {table}: {e}"))?;
        }
    }
    Ok(rows)
}

/// Deletes the rows whose foreign key names no row, and the rows that named those, and returns
/// how many.
fn drop_orphans(db: &Connection) -> Result<usize, String> {
    let mut dropped = 0;
    loop {
        let orphans = {
            let mut statement = db.prepare("PRAGMA main.foreign_key_check").map_err(|e| e.to_string())?;
            statement
                .query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, Option<i64>>(1)?)))
                .and_then(Iterator::collect::<Result<BTreeSet<(String, Option<i64>)>, _>>)
                .map_err(|e| e.to_string())?
        };
        if orphans.is_empty() {
            return Ok(dropped);
        }
        for (table, rowid) in &orphans {
            let rowid = rowid.ok_or_else(|| format!("table {table} has a row whose parent row is missing and no rowid to delete it by"))?;
            db.execute(&format!("DELETE FROM main.\"{}\" WHERE rowid = ?1", table.replace('"', "\"\"")), [rowid])
                .map_err(|e| format!("table {table}: {e}"))?;
        }
        dropped += orphans.len();
    }
}

fn table_columns(db: &Connection, schema: &str, table: &str) -> Result<Vec<Column>, String> {
    let mut statement = db.prepare(&format!("SELECT name, type, pk FROM pragma_table_info(?1, '{schema}') ORDER BY cid")).map_err(|e| e.to_string())?;
    statement
        .query_map([table], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)))
        .and_then(Iterator::collect::<Result<Vec<Column>, _>>)
        .map_err(|e| e.to_string())
}

fn remove_dir(directory: &Path) -> std::io::Result<()> {
    match std::fs::remove_dir_all(directory) {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        other => other,
    }
}

fn failure_event(job: &ServeletJob, failure: Failure) -> ShellEvent {
    let service = &job.service_id;
    let (code, message) = match failure {
        Failure::Unavailable(reason) => (ErrorCode::ServiceFailure, format!("Servelet {service} is unavailable: {reason}")),
        Failure::Trap(reason) => (ErrorCode::ServiceFailure, format!("Servelet {service} failed: {reason}")),
        Failure::Deadline => (ErrorCode::Deadline, format!("Servelet {service} took too long to answer")),
        Failure::TooLarge(reason) => (ErrorCode::MessageTooLarge, format!("Servelet {service}: {reason}")),
    };
    failed(job.request_id, code, message)
}

fn failed(request_id: u64, code: ErrorCode, message: String) -> ShellEvent {
    ShellEvent::ServiceFailed { request_id, code, message }
}
