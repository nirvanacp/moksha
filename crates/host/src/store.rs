//! The watch store: the last value of each subscribed watch stream, kept off the UI thread so a
//! subscription can show it before the page has read anything.
//!
//! One thread, `hacklet-store`, owns every value. The UI thread only sends a watch message's
//! bytes here; the thread parses them, applies snapshots and patches in stream order, and answers a lookup
//! with a `StoreCached` shell event. A message it cannot place, because one before it never
//! arrived, drops the value and sends `StoreResync`, so the host asks the page for a snapshot. A
//! value is never served once a message of its stream went missing.
//!
//! A value is kept per watch, URL and, for a keyed feed's watch, the key its specification names,
//! so each entity of a keyed feed keeps its own value. An applet keeps at most `VALUES_MAX` values
//! and `KEPT_MAX_BYTES` of them; past either, the least recently used go.
//!
//! The values of watches subscribed with `persist` are also written to
//! `<files>/applets/<applet>/store/<hash>.json`, at most once per `WRITE_INTERVAL_MS` per value
//! and `PERSISTED_MAX_BYTES` per applet, and read back the first time the applet asks for one
//! after a start. A file older than `PERSISTED_MAX_AGE_MS` is deleted unread. A file records when
//! its value was last used, so the least recently used values go first after a restart too.
//!
//! A website often renders after the page's first read, and no message says that an empty page
//! is done: a covered page can rest, or stall, with its list still empty. So a value that read
//! nothing, a list without items or a null, never replaces a kept value that has data: the file
//! keeps that value, and a lookup is answered with it, until the page reads data again. With no
//! such value, an empty one is written once it has stayed that way for the hold, which is the time
//! a page has to become ready (`documentReadyMs`). A value that read nothing is never served
//! itself: it shows nothing.
use crate::debug_log;
use crate::sink::{EventSink, deliver};
use hacklet_contracts::{EmitKind, ShellEvent};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::{
    collections::{HashMap, HashSet},
    panic::{AssertUnwindSafe, catch_unwind},
    path::PathBuf,
    sync::{
        Arc, OnceLock,
        atomic::{AtomicUsize, Ordering},
        mpsc::{Receiver, RecvTimeoutError, Sender, channel},
    },
    time::{Duration, Instant},
};

/// Watch messages waiting for the thread, at most; past it the host drops the stream's value.
const QUEUED_MAX: usize = 256;
/// Values kept per applet; another drops the least recently used.
const VALUES_MAX: usize = 64;
/// The values one applet keeps in memory, as JSON, at most; past it the least recently used go.
const KEPT_MAX_BYTES: usize = 8 * 1024 * 1024;
/// The largest value kept, as JSON. A larger one is followed but not kept.
const VALUE_MAX_BYTES: usize = 256 * 1024;
/// A persisted value is written at most this often.
const WRITE_INTERVAL_MS: u64 = 2_000;
/// The persisted values of one applet, at most; past it the least recently used are deleted.
const PERSISTED_MAX_BYTES: u64 = 4 * 1024 * 1024;
/// A persisted value older than this is deleted when the applet's values are read.
const PERSISTED_MAX_AGE_MS: u64 = 7 * 24 * 60 * 60 * 1000;
/// The position of a value whose stream position is unknown: read from a file, or after the page
/// reported an error. Only a snapshot continues it.
const NO_POSITION: u64 = u64::MAX;

/// One value: the applet's watch `stream` in `context`, read from `url` without its fragment.
/// `feed_key` is the entity a keyed feed's watch reads (`key` in its specification), or empty.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct Key {
    pub applet_id: String,
    pub context: String,
    pub stream: String,
    pub url: String,
    pub feed_key: String,
}

impl Key {
    /// The key of the watch `stream` subscribed with `spec`.
    pub fn new(applet_id: &str, context: &str, stream: &str, url: &str, spec: &Value) -> Self {
        let feed_key = feed_key(spec);
        Self { applet_id: applet_id.into(), context: context.into(), stream: stream.into(), url: without_fragment(url).into(), feed_key }
    }
}

/// The entity a keyed feed's watch reads: the reader specification's `key`, or empty for any
/// other watch. A DOM list's `key` is a field, not an entity, so it stays out of the store key.
fn feed_key(spec: &Value) -> String {
    match (spec.get("reader"), spec.get("key")) {
        (Some(Value::String(_)), Some(Value::String(key))) => key.clone(),
        _ => String::new(),
    }
}

/// One watch message of a subscribed stream. `spec` is the subscription's fingerprint, so a
/// value read with another specification is never served.
pub struct Emit {
    pub key: Key,
    pub spec: u64,
    pub kind: EmitKind,
    pub generation: u64,
    pub n: u64,
    pub seq: u64,
    /// The message's data as JSON, parsed on the store thread.
    pub data: Vec<u8>,
    /// The value is also written to the phone.
    pub persist: bool,
}

type Delivery = (u64, u64, String, Option<crate::projection::Window>);

enum Message {
    Emit(usize, Emit, Option<Delivery>),
    /// Answers `StoreCached` when a value of `spec` is kept for the key.
    Get { key: Key, spec: u64, serial: u64 },
    /// Drops the values of one stream, at every URL: a message of it was not queued.
    Drop { applet_id: String, context: String, stream: String },
    /// Forgets the applet's values, of one context or all, in memory and on the phone.
    Forget { applet_id: String, context: Option<String> },
    /// Deletes the values of one applet, or of every applet.
    Erase(Option<String>),
}

/// What became of a watch message.
#[derive(Debug, PartialEq, Eq)]
pub enum Sent {
    Queued,
    /// The queue is full: the message is lost, so the stream's value must be dropped.
    Full,
    /// The thread never started.
    Off,
}

// Process lifetime, like the servelet worker. Control messages are never refused, so the
// channel is unbounded and `QUEUED` bounds the watch messages alone.
static MESSAGES: OnceLock<Sender<Message>> = OnceLock::new();
static QUEUED_BYTES: AtomicUsize = AtomicUsize::new(0);
static QUEUED: AtomicUsize = AtomicUsize::new(0);

pub fn initialized() -> bool {
    MESSAGES.get().is_some()
}

/// Starts the thread; `root` is `<files>/applets`, and `empty_hold_ms` is how long a value that
/// read nothing, and replaced no value with data, waits before it is written.
pub fn start(root: PathBuf, empty_hold_ms: u64, sink: Arc<dyn EventSink>) -> Result<(), String> {
    if initialized() {
        return Ok(());
    }
    let (sender, receiver) = channel::<Message>();
    std::thread::Builder::new()
        .name("hacklet-store".into())
        .spawn(move || {
            let mut store = Store { root, empty_hold_ms, values: HashMap::new(), loaded: HashSet::new(), clock: 0, started: Instant::now() };
            while let Some(message) = next(&receiver, store.next_write()) {
                let event = catch_unwind(AssertUnwindSafe(|| match message {
                    None => None,
                    Some(Message::Emit(cost, emit, delivery)) => {
                        QUEUED.fetch_sub(1, Ordering::SeqCst);
                        QUEUED_BYTES.fetch_sub(cost, Ordering::SeqCst);
                        let window = delivery.as_ref().and_then(|d| d.3.clone());
                        let mut ready = delivery.map(|(serial, epoch, payload, _)| ShellEvent::ProjectionReady {
                            applet_id: emit.key.applet_id.clone(), context: emit.key.context.clone(), stream: emit.key.stream.clone(),
                            serial, epoch, seq: emit.seq, generation: emit.generation, turn: emit.n, kind: emit.kind, payload,
                        });
                        let resync = store.apply_projected(emit, &mut ready);
                        if resync.is_none() && let (Some(window), Some(event)) = (window, &mut ready) {
                            window.project(event);
                        }
                        resync.or(ready)
                    }
                    Some(Message::Get { key, spec, serial }) => store.get(key, spec, serial),
                    Some(Message::Drop { applet_id, context, stream }) => {
                        store.load(&applet_id);
                        store.retain(&applet_id, |k| !(k.context == context && k.stream == stream));
                        None
                    }
                    Some(Message::Forget { applet_id, context }) => {
                        store.load(&applet_id);
                        store.retain(&applet_id, |k| context.as_ref().is_some_and(|c| *c != k.context));
                        None
                    }
                    Some(Message::Erase(applet_id)) => {
                        store.erase(applet_id.as_deref());
                        None
                    }
                }));
                // A value that broke the thread midway may be half applied: memory starts over
                // from the files, which hold only whole values.
                let event = event.unwrap_or_else(|_| {
                    store.values.clear();
                    store.loaded.clear();
                    None
                });
                store.write_due();
                if let Some(event) = event {
                    deliver(&*sink, &event);
                }
            }
        })
        .map_err(|e| e.to_string())?;
    MESSAGES.set(sender).map_err(|_| "Store already configured".into())
}

/// The next message, `Some(None)` once a write is due, or `None` when the channel closed.
fn next(receiver: &Receiver<Message>, write_in: Option<Duration>) -> Option<Option<Message>> {
    match write_in {
        None => receiver.recv().ok().map(Some),
        Some(wait) => match receiver.recv_timeout(wait) {
            Ok(message) => Some(Some(message)),
            Err(RecvTimeoutError::Timeout) => Some(None),
            Err(RecvTimeoutError::Disconnected) => None,
        },
    }
}

/// Queues a watch message. `emit` builds it only when the queue has room for it.
pub fn emit(cost: usize, delivery: Option<Delivery>, emit: impl FnOnce() -> Emit) -> Sent {
    let Some(messages) = MESSAGES.get() else { return Sent::Off };
    if QUEUED.fetch_add(1, Ordering::SeqCst) >= QUEUED_MAX {
        QUEUED.fetch_sub(1, Ordering::SeqCst);
        return Sent::Full;
    }
    if QUEUED_BYTES.fetch_add(cost, Ordering::SeqCst) + cost > KEPT_MAX_BYTES {
        QUEUED_BYTES.fetch_sub(cost, Ordering::SeqCst);
        QUEUED.fetch_sub(1, Ordering::SeqCst);
        return Sent::Full;
    }
    if messages.send(Message::Emit(cost, emit(), delivery)).is_err() {
        QUEUED_BYTES.fetch_sub(cost, Ordering::SeqCst);
        QUEUED.fetch_sub(1, Ordering::SeqCst);
        return Sent::Off;
    }
    Sent::Queued
}

/// Asks for the value kept for `key`, for subscription `serial`.
pub fn get(key: Key, spec: u64, serial: u64) {
    send(Message::Get { key, spec, serial });
}

/// Drops the stream's values after the messages already queued.
pub fn drop_stream(applet_id: &str, context: &str, stream: &str) {
    send(Message::Drop { applet_id: applet_id.into(), context: context.into(), stream: stream.into() });
}

/// Forgets the applet's values of `context`, or of every context, after the messages already queued.
pub fn forget(applet_id: &str, context: Option<String>) {
    send(Message::Forget { applet_id: applet_id.into(), context });
}

/// Deletes the values of `applet_id`, or of every applet, after the messages already queued.
pub fn erase(applet_id: Option<&str>) {
    send(Message::Erase(applet_id.map(Into::into)));
}

fn send(message: Message) {
    if let Some(messages) = MESSAGES.get() {
        let _ = messages.send(message);
    }
}

/// The URL without its fragment: a fragment change shows the same page.
pub fn without_fragment(url: &str) -> &str {
    url.split('#').next().unwrap_or(url)
}

/// A 64-bit FNV-1a hash of the value's JSON.
pub fn fingerprint(value: &Value) -> u64 {
    fnv(value.to_string().as_bytes())
}

fn fnv(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf2_9ce4_8422_2325, |hash, byte| (hash ^ u64::from(*byte)).wrapping_mul(0x0100_0000_01b3))
}

/// The stream position and value of one key.
struct Entry {
    spec: u64,
    generation: u64,
    n: u64,
    seq: u64,
    /// The `ready` snapshot with every patch since applied; `None` while it is too large to keep.
    snapshot: Option<Value>,
    /// The snapshot's size as JSON, at most: exact after a snapshot, then each patch adds its
    /// own size. The snapshot is measured again only when this passes `VALUE_MAX_BYTES`.
    size_estimate: usize,
    /// Epoch milliseconds of the last change.
    at: u64,
    /// When the page's read last became empty (milliseconds of the thread's clock); `None` while
    /// it has data, and for a value read from a file.
    empty_since: Option<u64>,
    /// The value with data that an empty snapshot, or a patch that emptied the list, replaced,
    /// and when it last changed.
    before: Option<(Value, u64)>,
    /// When the entry was last used (the thread's counter), for least-recently-used eviction.
    used: u64,
    /// Epoch milliseconds of the last use, written to the file so the order survives a restart.
    used_ms: u64,
    persist: bool,
    /// The value changed since it was last written.
    unsaved: bool,
    /// When it was last written (milliseconds of the thread's clock), and the file's size.
    written_ms: Option<u64>,
    saved_bytes: u64,
}

impl Entry {
    /// The bytes of the value kept in memory, about; a value too large to keep counts nothing.
    fn kept_bytes(&self) -> usize {
        if self.snapshot.is_some() { self.size_estimate } else { 0 }
    }

    /// The value a lookup is answered with, and when it last changed: the value itself when it
    /// has data, or else the one with data it replaced.
    fn cached(&self) -> Option<(Value, u64)> {
        match &self.snapshot {
            Some(snapshot) if !temporary_empty(snapshot) => Some((snapshot.clone(), self.at)),
            _ => self.before.clone(),
        }
    }

    /// The last value with data, and when it last changed.
    fn with_data(self) -> Option<(Value, u64)> {
        match self.snapshot {
            Some(snapshot) if !empty(&snapshot) => Some((snapshot, self.at)),
            _ => self.before,
        }
    }

    /// When the value may be written (milliseconds of the thread's clock); `None` when no write waits.
    /// An empty value is never written over the value with data it replaced.
    fn write_at(&self, hold_ms: u64) -> Option<u64> {
        if !(self.persist && self.unsaved && self.snapshot.is_some()) || self.before.is_some() {
            return None;
        }
        let interval = self.written_ms.map_or(0, |written| written + WRITE_INTERVAL_MS);
        let hold = self.empty_since.map_or(0, |since| since + hold_ms);
        Some(interval.max(hold))
    }
}

/// One persisted value, as written to its file.
#[derive(Deserialize, Serialize)]
struct Saved {
    context: String,
    stream: String,
    url: String,
    /// The keyed feed's entity; absent for every other watch.
    #[serde(default, skip_serializing_if = "String::is_empty")]
    key: String,
    spec: u64,
    at: u64,
    /// Epoch milliseconds of the value's last use before the write; absent in older files.
    #[serde(default)]
    used: u64,
    snapshot: Value,
}

struct Store {
    root: PathBuf,
    /// How long a value that read nothing, and replaced no value with data, waits before it is written.
    empty_hold_ms: u64,
    values: HashMap<Key, Entry>,
    /// Applets whose persisted values were read since the start.
    loaded: HashSet<String>,
    clock: u64,
    started: Instant,
}

impl Store {
    #[cfg(test)]
    fn apply(&mut self, emit: Emit) -> Option<ShellEvent> {
        self.apply_projected(emit, &mut None)
    }

    fn apply_projected(&mut self, emit: Emit, ready: &mut Option<ShellEvent>) -> Option<ShellEvent> {
        let Emit { key, spec, kind, generation, n, seq, data: bytes, persist } = emit;
        self.load(&key.applet_id);
        self.clock += 1;
        // The host took these bytes from a parsed message, so they parse. If they do not, the message
        // is lost: the value goes, and the stream's next snapshot starts it again.
        let Ok(data) = serde_json::from_slice::<Value>(&bytes) else {
            self.remove(&key);
            return None;
        };
        if kind == EmitKind::Snapshot {
            if data.get("status").and_then(Value::as_str) != Some("ready") {
                // The page could not read: the kept value stays, but only a snapshot continues it.
                if let Some(entry) = self.values.get_mut(&key) {
                    entry.generation = NO_POSITION;
                }
                return None;
            }
            let size_estimate = bytes.len();
            let snapshot = (size_estimate <= VALUE_MAX_BYTES).then_some(data);
            let old = self.values.remove(&key);
            let (written_ms, saved_bytes) = old.as_ref().map_or((None, 0), |e| (e.written_ms, e.saved_bytes));
            let at = crate::host::now_ms();
            let empty_since = snapshot.as_ref().is_some_and(temporary_empty).then(|| self.now());
            // An empty read keeps the value it replaced until the page had its time to render.
            let before = empty_since.and(old).filter(|e| e.spec == spec).and_then(Entry::with_data);
            // A value too large to keep leaves no file either: the file would be older than the page.
            let unpersist = !persist || snapshot.is_none();
            let entry = Entry { spec, generation, n, seq, snapshot, size_estimate, at, empty_since, before, used: self.clock, used_ms: at, persist, unsaved: true, written_ms, saved_bytes };
            self.values.insert(key.clone(), entry);
            self.unpersist_if(&key, unpersist);
            self.evict(&key.applet_id);
            return None;
        }
        let now = self.now();
        let entry = self.values.get_mut(&key)?;
        if entry.spec != spec || entry.generation != generation || entry.n != n || seq != entry.seq + 1 {
            if entry.generation == NO_POSITION && kind == EmitKind::Status {
                return None;
            }
            self.remove(&key);
            if debug_log::on(&key.applet_id) {
                debug_log::host(&key.applet_id, "store.gap", json!({ "context": key.context, "watch": key.stream, "seq": seq }));
            }
            return Some(ShellEvent::StoreResync { applet_id: key.applet_id, context: key.context, stream: key.stream });
        }
        entry.seq = seq;
        entry.used = self.clock;
        entry.used_ms = crate::host::now_ms();
        if kind == EmitKind::Status {
            if data.get("status").and_then(Value::as_str) == Some("error") {
                entry.generation = NO_POSITION;
            }
            return None;
        }
        let mut replaced = None;
        if let Some(snapshot) = &mut entry.snapshot {
            // A patch that empties a list keeps the list it replaced, as an empty snapshot does.
            if !empty(snapshot) && empties(&data) {
                replaced = Some((snapshot.clone(), entry.at));
            }
            if let Some(ShellEvent::ProjectionReady { payload, .. }) = ready {
                compact_patch(snapshot, &data, payload);
            }
            patch(snapshot, &data);
            entry.size_estimate += bytes.len();
            if entry.size_estimate > VALUE_MAX_BYTES {
                entry.size_estimate = json_len(snapshot);
                if entry.size_estimate > VALUE_MAX_BYTES {
                    entry.snapshot = None;
                }
            }
        }
        entry.empty_since = match &entry.snapshot {
            Some(snapshot) if temporary_empty(snapshot) => entry.empty_since.or(Some(now)),
            _ => None,
        };
        if entry.empty_since.is_none() {
            entry.before = None;
        } else if replaced.is_some() {
            entry.before = replaced;
        }
        entry.at = crate::host::now_ms();
        entry.unsaved = true;
        entry.persist = persist;
        // A value that outgrew the limit leaves no file either: the file would be older than the page.
        let unpersist = !persist || entry.snapshot.is_none();
        self.unpersist_if(&key, unpersist);
        None
    }

    fn get(&mut self, key: Key, spec: u64, serial: u64) -> Option<ShellEvent> {
        self.load(&key.applet_id);
        self.clock += 1;
        let entry = self.values.get_mut(&key).filter(|e| e.spec == spec)?;
        entry.used = self.clock;
        entry.used_ms = crate::host::now_ms();
        let (snapshot, at) = entry.cached()?;
        let Key { applet_id, context, stream, url, .. } = key;
        Some(ShellEvent::StoreCached { applet_id, context, stream, serial, url, at, snapshot })
    }

    /// Keeps only the applet's values whose key passes `keep`.
    fn retain(&mut self, applet_id: &str, keep: impl Fn(&Key) -> bool) {
        let gone: Vec<Key> = self.values.keys().filter(|k| k.applet_id == applet_id && !keep(k)).cloned().collect();
        for key in gone {
            self.remove(&key);
        }
    }

    /// Drops a value and deletes its file.
    fn remove(&mut self, key: &Key) {
        if self.values.remove(key).is_some_and(|e| e.written_ms.is_some()) {
            let _ = std::fs::remove_file(self.file(key));
        }
    }

    /// Deletes the file of a value that is no longer persisted, or no longer kept.
    fn unpersist_if(&mut self, key: &Key, gone: bool) {
        let Some(entry) = self.values.get_mut(key).filter(|e| gone && e.written_ms.is_some()) else { return };
        entry.written_ms = None;
        entry.saved_bytes = 0;
        let _ = std::fs::remove_file(self.file(key));
    }

    fn erase(&mut self, applet_id: Option<&str>) {
        self.values.retain(|k, _| applet_id.is_some_and(|a| k.applet_id != a));
        let applets: Vec<String> = match applet_id {
            Some(applet_id) => vec![applet_id.into()],
            None => std::fs::read_dir(&self.root)
                .map(|entries| entries.filter_map(|e| e.ok()?.file_name().into_string().ok()).collect())
                .unwrap_or_default(),
        };
        for applet_id in applets {
            let _ = std::fs::remove_dir_all(self.root.join(&applet_id).join("store"));
            self.loaded.remove(&applet_id);
        }
    }

    /// Drops the applet's least recently used values past `VALUES_MAX` or `KEPT_MAX_BYTES`.
    fn evict(&mut self, applet_id: &str) {
        loop {
            let kept = self.values.iter().filter(|(k, _)| k.applet_id == applet_id);
            let (count, bytes) = kept.clone().fold((0, 0), |(count, bytes), (_, e)| (count + 1, bytes + e.kept_bytes()));
            if count <= VALUES_MAX && bytes <= KEPT_MAX_BYTES {
                return;
            }
            let Some(oldest) = kept.min_by_key(|(_, e)| e.used).map(|(k, _)| k.clone()) else { return };
            self.remove(&oldest);
        }
    }

    // ---- Persistence -------------------------------------------------------------------------

    /// The value's file. A key without a feed key keeps the name it had before keyed feeds.
    fn file(&self, key: &Key) -> PathBuf {
        let mut name = format!("{}\0{}\0{}", key.context, key.stream, key.url);
        if !key.feed_key.is_empty() {
            name = format!("{name}\0{}", key.feed_key);
        }
        let name = fnv(name.as_bytes());
        self.root.join(&key.applet_id).join("store").join(format!("{name:016x}.json"))
    }

    fn now(&self) -> u64 {
        self.started.elapsed().as_millis() as u64
    }

    /// How long until the next persisted value may be written; `None` when none waits.
    fn next_write(&self) -> Option<Duration> {
        let now = self.now();
        let next = self.values.values().filter_map(|e| e.write_at(self.empty_hold_ms)).min()?;
        Some(Duration::from_millis(next.saturating_sub(now)))
    }

    /// Writes every persisted value that changed and was not written in the last interval. A
    /// write that failed is tried again after the interval; the file before it, if any, stays.
    fn write_due(&mut self) {
        let now = self.now();
        let due: Vec<Key> = self
            .values
            .iter()
            .filter(|(_, e)| e.write_at(self.empty_hold_ms).is_some_and(|at| now >= at))
            .map(|(k, _)| k.clone())
            .collect();
        let mut applets = HashSet::new();
        for key in due {
            let Some(entry) = self.values.get(&key) else { continue };
            let saved = Saved {
                context: key.context.clone(),
                stream: key.stream.clone(),
                url: key.url.clone(),
                key: key.feed_key.clone(),
                spec: entry.spec,
                at: entry.at,
                used: entry.used_ms,
                snapshot: entry.snapshot.clone().unwrap_or_default(),
            };
            let Ok(bytes) = serde_json::to_vec(&saved) else { continue };
            let written = crate::applets::write_atomic(&self.file(&key), &bytes);
            if debug_log::on(&key.applet_id) {
                let error = written.as_ref().err();
                debug_log::host(&key.applet_id, "store.write", json!({ "context": key.context, "watch": key.stream, "bytes": bytes.len(), "error": error }));
            }
            let Some(entry) = self.values.get_mut(&key) else { continue };
            entry.written_ms = Some(now);
            if written.is_ok() {
                entry.unsaved = false;
                entry.saved_bytes = bytes.len() as u64;
            }
            applets.insert(key.applet_id);
        }
        for applet_id in applets {
            self.limit_files(&applet_id);
        }
    }

    /// Deletes the applet's least recently used persisted values past `PERSISTED_MAX_BYTES`.
    fn limit_files(&mut self, applet_id: &str) {
        loop {
            let saved = self.values.iter().filter(|(k, e)| k.applet_id == applet_id && e.written_ms.is_some());
            if saved.clone().map(|(_, e)| e.saved_bytes).sum::<u64>() <= PERSISTED_MAX_BYTES {
                return;
            }
            let Some(oldest) = saved.min_by_key(|(_, e)| e.used).map(|(k, _)| k.clone()) else { return };
            self.remove(&oldest);
        }
    }

    /// Reads the applet's persisted values once per start, deleting the expired and unreadable.
    fn load(&mut self, applet_id: &str) {
        if !self.loaded.insert(applet_id.into()) {
            return;
        }
        let directory = self.root.join(applet_id).join("store");
        let Ok(entries) = std::fs::read_dir(&directory) else { return };
        let oldest = crate::host::now_ms().saturating_sub(PERSISTED_MAX_AGE_MS);
        let (mut values, mut bytes, mut deleted) = (0, 0, 0);
        let mut found = Vec::new();
        for path in entries.filter_map(|e| Some(e.ok()?.path())) {
            let read = std::fs::read(&path).ok().and_then(|b| Some((b.len() as u64, serde_json::from_slice::<Saved>(&b).ok()?)));
            let Some((size, saved)) = read.filter(|(_, s)| s.at >= oldest) else {
                let _ = std::fs::remove_file(&path);
                deleted += 1;
                continue;
            };
            let key = Key { applet_id: applet_id.into(), context: saved.context, stream: saved.stream, url: saved.url, feed_key: saved.key };
            if self.file(&key) != path || self.values.contains_key(&key) {
                let _ = std::fs::remove_file(&path);
                deleted += 1;
                continue;
            }
            let entry = Entry {
                spec: saved.spec,
                generation: NO_POSITION,
                n: 0,
                seq: 0,
                snapshot: Some(saved.snapshot),
                // The file holds the snapshot and a few fields more.
                size_estimate: size as usize,
                at: saved.at,
                empty_since: None,
                before: None,
                used: 0,
                used_ms: saved.used.max(saved.at),
                persist: true,
                unsaved: false,
                written_ms: Some(0),
                saved_bytes: size,
            };
            found.push((key, entry));
            values += 1;
            bytes += size;
        }
        // The values go in their order of last use, all before anything used since the start.
        found.sort_by_key(|(_, e)| e.used_ms);
        for (key, mut entry) in found {
            self.clock += 1;
            entry.used = self.clock;
            self.values.insert(key, entry);
        }
        self.evict(applet_id);
        self.limit_files(applet_id);
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "store.load", json!({ "values": values, "bytes": bytes, "deleted": deleted }));
        }
    }
}

// Only called for a contiguous patch on a retained snapshot. Keep the sequence
// even when every field agrees, so the foreground still returns its credit.
fn compact_patch(snapshot: &Value, change: &Value, payload: &mut String) {
    let same_order = change.get("order").is_some_and(|order| Some(order) == snapshot.get("order"));
    let redundant = |key: &str, row: &Value| {
        snapshot.get("records").and_then(|records| records.get(key)) == Some(row)
    };
    // A remove followed by an upsert restores the row, even if its value matches.
    let prune = change.get("remove").is_none_or(|v| v.as_array().is_some_and(Vec::is_empty))
        && change.get("upsert").and_then(Value::as_object).is_some_and(|rows| rows.iter().any(|(k, v)| redundant(k, v)));
    if !same_order && !prune { return; }
    let Ok(mut event) = serde_json::from_str::<Value>(payload) else { return };
    let Some(body) = event.pointer_mut("/data/data").and_then(Value::as_object_mut) else { return };
    if same_order { body.remove("order"); }
    if prune && let Some(rows) = body.get_mut("upsert").and_then(Value::as_object_mut) {
        rows.retain(|key, row| !redundant(key, row));
        if rows.is_empty() { body.remove("upsert"); }
    }
    if let Ok(smaller) = serde_json::to_string(&event) && smaller.len() < payload.len() {
        *payload = smaller;
    }
}

/// Applies a list patch: `upsert` records by key, `remove` keys, a new `order`, `complete`.
fn patch(snapshot: &mut Value, change: &Value) {
    let Value::Object(snapshot) = snapshot else { return };
    let records = snapshot.entry("records").or_insert_with(|| Value::Object(Default::default()));
    if let Value::Object(records) = records {
        if let Some(Value::Array(remove)) = change.get("remove") {
            for key in remove.iter().filter_map(Value::as_str) {
                records.remove(key);
            }
        }
        if let Some(Value::Object(upsert)) = change.get("upsert") {
            for (key, record) in upsert {
                records.insert(key.clone(), record.clone());
            }
        }
    }
    for field in ["order", "complete"] {
        if let Some(value) = change.get(field) {
            snapshot.insert(field.into(), value.clone());
        }
    }
}

/// The patch leaves its list without items.
fn empties(change: &Value) -> bool {
    change.get("order").and_then(Value::as_array).is_some_and(Vec::is_empty)
}

fn temporary_empty(snapshot: &Value) -> bool {
    empty(snapshot) && (snapshot["complete"] != true || snapshot["truncated"] == true)
}

/// The snapshot read nothing: a list without items, or a null value.
pub fn empty(snapshot: &Value) -> bool {
    match snapshot.get("order") {
        Some(order) => order.as_array().is_some_and(Vec::is_empty),
        None => snapshot.get("value").is_none_or(Value::is_null),
    }
}

fn json_len(value: &Value) -> usize {
    serde_json::to_vec(value).map_or(usize::MAX, |b| b.len())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store() -> Store {
        let root = std::env::temp_dir().join(format!("hacklet-store-test-{}-{}", std::process::id(), fnv(format!("{:?}", Instant::now()).as_bytes())));
        Store { root, empty_hold_ms: 100, values: HashMap::new(), loaded: HashSet::new(), clock: 0, started: Instant::now() }
    }

    fn snapshot(order: &[&str]) -> Emit {
        let records: serde_json::Map<String, Value> = order.iter().map(|k| (k.to_string(), json!({ "id": k }))).collect();
        let data = json!({ "status": "ready", "order": order, "records": records });
        Emit { key: Key::new("a", "c", "home", "https://example.com/home", &json!({})), spec: 1, kind: EmitKind::Snapshot, generation: 1, n: 1, seq: 0, data: serde_json::to_vec(&data).expect("json"), persist: true }
    }

    fn cached_order(store: &mut Store) -> Option<Value> {
        match store.get(Key::new("a", "c", "home", "https://example.com/home", &json!({})), 1, 1)? {
            ShellEvent::StoreCached { snapshot, .. } => snapshot.get("order").cloned(),
            _ => None,
        }
    }

    #[test]
    fn an_empty_read_never_replaces_a_kept_value_with_data() {
        let mut store = store();
        store.apply(snapshot(&["1", "2"]));
        store.write_due();
        store.apply(snapshot(&[]));
        store.started -= Duration::from_millis(1_000);
        assert_eq!(store.next_write(), None);
        store.write_due();
        assert_eq!(cached_order(&mut store), Some(json!(["1", "2"])));
        let file: Saved = serde_json::from_slice(&std::fs::read(store.file(&snapshot(&[]).key)).expect("file")).expect("saved");
        assert_eq!(file.snapshot.get("order"), Some(&json!(["1", "2"])));
        store.apply(snapshot(&["3"]));
        assert_eq!(cached_order(&mut store), Some(json!(["3"])));
        let _ = std::fs::remove_dir_all(&store.root);
    }

    #[test]
    fn a_patch_that_empties_the_list_never_replaces_the_kept_value() {
        let mut store = store();
        store.apply(snapshot(&["1", "2"]));
        store.write_due();
        let change = json!({ "remove": ["1", "2"], "order": [] });
        let emit = Emit { kind: EmitKind::Patch, seq: 1, data: serde_json::to_vec(&change).expect("json"), ..snapshot(&[]) };
        store.apply(emit);
        store.started -= Duration::from_millis(1_000);
        assert_eq!(store.next_write(), None);
        store.write_due();
        assert_eq!(cached_order(&mut store), Some(json!(["1", "2"])));
        let file: Saved = serde_json::from_slice(&std::fs::read(store.file(&snapshot(&[]).key)).expect("file")).expect("saved");
        assert_eq!(file.snapshot.get("order"), Some(&json!(["1", "2"])));
        let _ = std::fs::remove_dir_all(&store.root);
    }

    #[test]
    fn an_empty_read_with_nothing_kept_is_written_after_the_hold() {
        let mut store = store();
        store.apply(snapshot(&[]));
        assert_eq!(cached_order(&mut store), None);
        assert!(store.next_write().is_some());
        let _ = std::fs::remove_dir_all(&store.root);
    }
}
