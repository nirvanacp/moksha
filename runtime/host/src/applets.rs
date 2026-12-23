//! Installed applets: `files/applets/index.json` and one directory per current revision.
//!
//! An applet built for another version of Moksha stays in the index with its status and mismatches, so
//! the launcher lists it and refuses to start it. Every load classifies the installed
//! `bundle.json` again, so an upgrade turns old revisions incompatible without touching them.
use crate::{
    compat,
    imports::{IncompatibleBundle, VerifiedFiles},
    servelets::LocalServelet,
    source::Source,
};
use moksha_contracts::{
    AppletStatus, Bundle, BundleHeader, Channel, Compatibility, Direction, LauncherEntry, Manifest, Mismatch, ReleaseCapabilities,
    foreground_origin, legacy::SCREENS_PATH,
};
use serde::{Deserialize, Serialize};
use std::{
    collections::{BTreeMap, BTreeSet, HashMap},
    fs,
    io::Write,
    path::{Path, PathBuf},
    time::UNIX_EPOCH,
};

/// One line of `index.json`. Entries written before statuses existed have only the id and revision.
#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct IndexEntry {
    applet_id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    revision: Option<u64>,
    #[serde(default)]
    name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    accent: Option<String>,
    #[serde(default = "current")]
    status: AppletStatus,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    direction: Option<Direction>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    mismatches: Vec<Mismatch>,
    /// Absent on entries written before sources existed.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    source: Option<Source>,
}

/// Bundled applets the user removed, so staging does not bring them back.
const REMOVED_BUNDLED: &str = "removed-bundled.json";

fn current() -> AppletStatus {
    AppletStatus::Current
}

/// The local services of a revision by service id; an invalid servelet keeps its reason.
pub type LocalServelets = BTreeMap<String, Result<LocalServelet, String>>;

pub enum Installed {
    Current {
        revision: u64,
        manifest: Box<Manifest>,
        servelets: LocalServelets,
    },
    /// `revision` names files an older version of Moksha installed; an import of an incompatible bundle writes none.
    Incompatible {
        revision: Option<u64>,
        name: String,
        accent: Option<String>,
        direction: Direction,
        mismatches: Vec<Mismatch>,
        /// Read from the installed files; empty when there are none.
        origins: Vec<String>,
    },
}

#[derive(Default)]
pub struct Applets {
    root: PathBuf,
    installed: BTreeMap<String, Installed>,
    sources: BTreeMap<String, Source>,
    removed_bundled: BTreeSet<String>,
    /// `index.json` did not parse and could not be moved aside, so it is never overwritten.
    index_kept: bool,
    /// Each applet's `page.js` with its revision, read once, since every start of the applet
    /// needs it. A revision's files never change; a removed applet's numbering starts again.
    page_scripts: HashMap<String, (u64, String)>,
}

impl Applets {
    /// Reads the index and classifies every installed revision. An entry whose `bundle.json` is
    /// missing or has no readable header is dropped from the launcher; one whose manifest no
    /// longer parses stays as outdated.
    pub fn load(files_dir: &Path, light_registry: bool) -> Self {
        let root = files_dir.join("applets");
        let (entries, index_kept) = read_index(&root.join("index.json"));
        let mut sources = BTreeMap::new();
        let installed = entries
            .into_iter()
            .filter_map(|entry| {
                if let Some(source) = entry.source.clone() {
                    sources.insert(entry.applet_id.clone(), source);
                }
                let installed = match entry.revision {
                    Some(revision) => classify(&root.join(&entry.applet_id).join(revision.to_string()), revision, light_registry)?,
                    None => Installed::Incompatible {
                        revision: None,
                        name: entry.name,
                        accent: entry.accent,
                        direction: entry.direction.unwrap_or(Direction::Outdated),
                        mismatches: entry.mismatches,
                        origins: Vec::new(),
                    },
                };
                Some((entry.applet_id, installed))
            })
            .collect();
        let removed_bundled = fs::read(root.join(REMOVED_BUNDLED))
            .ok()
            .and_then(|bytes| serde_json::from_slice(&bytes).ok())
            .unwrap_or_default();
        let mut applets = Self { root, installed, sources, removed_bundled, index_kept, page_scripts: HashMap::new() };
        applets.sources.retain(|id, _| applets.installed.contains_key(id));
        applets
    }

    /// None when the applet is not installed, `Some(None)` for an entry without a source.
    pub fn source(&self, applet_id: &str) -> Option<Option<&Source>> {
        self.installed.contains_key(applet_id).then(|| self.sources.get(applet_id))
    }

    /// Every installed applet with its source.
    pub fn sources(&self) -> impl Iterator<Item = (&String, &Source)> {
        self.sources.iter()
    }

    /// Records a new source for an installed applet without writing a revision.
    pub fn set_source(&mut self, applet_id: &str, source: Source) -> Result<(), String> {
        let previous = self.sources.insert(applet_id.into(), source);
        let written = self.write_index();
        if written.is_err() {
            match previous {
                Some(previous) => self.sources.insert(applet_id.into(), previous),
                None => self.sources.remove(applet_id),
            };
        }
        written
    }

    pub fn removed_bundled(&self, applet_id: &str) -> bool {
        self.removed_bundled.contains(applet_id)
    }

    /// Deletes the applet's entry and files. A bundled applet is remembered as removed.
    pub fn remove(&mut self, applet_id: &str) -> Result<(), String> {
        let Some(installed) = self.installed.remove(applet_id) else { return Err(format!("Applet {applet_id} is not installed")) };
        self.page_scripts.remove(applet_id);
        let source = self.sources.remove(applet_id);
        if let Err(error) = self.write_index() {
            self.installed.insert(applet_id.into(), installed);
            if let Some(source) = source {
                self.sources.insert(applet_id.into(), source);
            }
            return Err(error);
        }
        let _ = fs::remove_dir_all(self.root.join(applet_id));
        if matches!(source, Some(Source::Bundled { .. })) && self.removed_bundled.insert(applet_id.into()) {
            self.write_removed_bundled()?;
        }
        Ok(())
    }

    fn write_removed_bundled(&self) -> Result<(), String> {
        let encoded = serde_json::to_vec(&self.removed_bundled).map_err(|e| e.to_string())?;
        write_atomic(&self.root.join(REMOVED_BUNDLED), &encoded)
    }

    /// Installs `manifest` as the current revision 1, in memory only.
    #[cfg(test)]
    pub fn install_in_memory(&mut self, manifest: Manifest) {
        let id = manifest.id.clone();
        self.installed.insert(id, Installed::Current { revision: 1, manifest: Box::new(manifest), servelets: LocalServelets::new() });
    }

    /// Records a source without writing the index.
    #[cfg(test)]
    pub fn set_source_in_memory(&mut self, applet_id: &str, source: Source) {
        self.sources.insert(applet_id.into(), source);
    }

    /// The applet's revision and manifest, when it is installed and current.
    pub fn current(&self, applet_id: &str) -> Option<(u64, &Manifest)> {
        match self.installed.get(applet_id)? {
            Installed::Current { revision, manifest, .. } => Some((*revision, manifest)),
            Installed::Incompatible { .. } => None,
        }
    }

    /// The bundled servelet that answers `service_id` for the current revision; None for a
    /// remote service.
    pub fn local_servelet(&self, applet_id: &str, service_id: &str) -> Option<&Result<LocalServelet, String>> {
        match self.installed.get(applet_id)? {
            Installed::Current { servelets, .. } => servelets.get(service_id),
            Installed::Incompatible { .. } => None,
        }
    }

    /// The servelets the applet's current revision bundles and can run.
    pub fn servelets_of(&self, applet_id: &str) -> Vec<LocalServelet> {
        match self.installed.get(applet_id) {
            Some(Installed::Current { servelets, .. }) => servelets.values().filter_map(|s| s.as_ref().ok()).cloned().collect(),
            _ => Vec::new(),
        }
    }

    /// Each installed applet that bundles a servelet of `servelet_id`, to that module's SHA-256.
    pub fn installed_copies(&self, servelet_id: &str) -> BTreeMap<String, String> {
        self.installed
            .keys()
            .filter_map(|applet| {
                let copy = self.servelets_of(applet).into_iter().find(|s| s.id == servelet_id)?;
                Some((applet.clone(), copy.sha256))
            })
            .collect()
    }

    /// The other installed applets' servelets of the same id, which share its database, each with
    /// its applet's id; copies of the same module come first.
    pub fn shared_copies(&self, applet_id: &str, servelet: &LocalServelet) -> Vec<(String, LocalServelet)> {
        let mut copies: Vec<(String, LocalServelet)> = self
            .installed
            .keys()
            .filter(|other| other.as_str() != applet_id)
            .flat_map(|other| self.servelets_of(other).into_iter().map(move |s| (other.clone(), s)))
            .filter(|(_, s)| s.id == servelet.id)
            .collect();
        copies.sort_by_key(|(_, s)| !s.same(servelet));
        copies
    }

    /// The absolute path of the current revision's icon, when its manifest names one that exists.
    pub fn icon(&self, applet_id: &str) -> Option<String> {
        let (revision, manifest) = self.current(applet_id)?;
        let relative = manifest.shell.as_ref()?.icon.as_ref()?;
        let path = self.root.join(applet_id).join(revision.to_string()).join(relative);
        path.is_file().then(|| path.to_string_lossy().into_owned())
    }

    /// The current applets that declare the website `origin`, in id order.
    pub fn for_origin(&self, origin: &str) -> Vec<String> {
        let declares = |manifest: &Manifest| manifest.origins.iter().any(|o| origin_of(o).as_deref() == Some(origin));
        self.installed
            .iter()
            .filter(|(_, installed)| matches!(installed, Installed::Current { manifest, .. } if declares(manifest)))
            .map(|(id, _)| id.clone())
            .collect()
    }

    pub fn launcher(&self) -> Vec<LauncherEntry> {
        self.installed.keys().filter_map(|id| self.entry(id)).collect()
    }

    /// The launcher entry with the source's details and the install time.
    pub fn entry(&self, applet_id: &str) -> Option<LauncherEntry> {
        let installed = self.installed.get(applet_id)?;
        let mut entry = entry(applet_id, installed);
        entry.icon = self.icon(applet_id);
        entry.installed_at = revision_of(installed).and_then(|revision| self.installed_at(applet_id, revision));
        if let Some(source) = self.sources.get(applet_id) {
            entry.version = source.version().map(String::from);
            entry.source = Some(source.label());
            entry.source_kind = Some(source.kind());
            entry.bundle_sha256 = Some(source.bundle_sha256().into());
            if let Some(remote) = source.remote() {
                entry.publisher = remote.full_name.split_once('/').map(|(owner, _)| owner.to_string());
                entry.private = remote.private;
                entry.branch = if remote.channel == Channel::Branch { remote.branch.clone() } else { None };
                entry.repository = Some(remote.full_name);
                entry.path = Some(remote.path);
            }
        }
        Some(entry)
    }

    /// The modified time of the revision directory, written once when the revision was installed.
    fn installed_at(&self, applet_id: &str, revision: u64) -> Option<u64> {
        let modified = fs::metadata(self.root.join(applet_id).join(revision.to_string())).ok()?.modified().ok()?;
        modified.duration_since(UNIX_EPOCH).ok().map(|d| d.as_millis() as u64)
    }

    pub fn foreground_url(&self, applet_id: &str, revision: u64, entry: &str) -> String {
        format!("{}/{SCREENS_PATH}/{applet_id}/{revision}/{entry}", foreground_origin(applet_id))
    }

    /// The revision's `page.js`, from memory after the first read.
    pub fn page_script(&mut self, applet_id: &str, revision: u64) -> Result<String, String> {
        if let Some((cached, script)) = self.page_scripts.get(applet_id)
            && *cached == revision
        {
            return Ok(script.clone());
        }
        let script = self.read_text(applet_id, revision, "page.js")?;
        self.page_scripts.insert(applet_id.into(), (revision, script.clone()));
        Ok(script)
    }

    pub fn read_text(&self, applet_id: &str, revision: u64, path: &str) -> Result<String, String> {
        fs::read_to_string(self.root.join(applet_id).join(revision.to_string()).join(path))
            .map_err(|e| format!("Cannot read {path}: {e}"))
    }

    /// Writes the next revision and switches the index to it, with its source. Returns the new
    /// revision and the previous one, whose files the caller removes once no view uses them.
    /// Installing from any source but the APK forgets that a bundled applet was removed.
    pub fn install(&mut self, bundle: &Bundle, files: VerifiedFiles, source: Source) -> Result<(u64, Option<u64>), String> {
        let id = bundle.manifest.id.clone();
        if !matches!(source, Source::Bundled { .. }) && self.removed_bundled.remove(&id) {
            self.write_removed_bundled()?;
        }
        let previous = self.installed.get(&id).and_then(revision_of);
        let revision = previous.unwrap_or(0) + 1;
        let directory = self.root.join(&id).join(revision.to_string());
        if let Err(error) = write_revision(&directory, bundle, files) {
            let _ = fs::remove_dir_all(&directory);
            return Err(error);
        }
        // The index written by `replace` carries the source, so it changes only now.
        let previous_source = self.sources.insert(id.clone(), source);
        let servelets = local_servelets(&directory, bundle);
        let installed = Installed::Current { revision, manifest: Box::new(bundle.manifest.clone()), servelets };
        if let Err(error) = self.replace(&id, installed) {
            match previous_source {
                Some(previous) => self.sources.insert(id.clone(), previous),
                None => self.sources.remove(&id),
            };
            let _ = fs::remove_dir_all(&directory);
            return Err(error);
        }
        Ok((revision, previous))
    }

    /// Only a first install can create a disabled placeholder. A failed upgrade never owns the old files.
    pub fn record_incompatible(&mut self, bundle: IncompatibleBundle) -> Result<(), String> {
        if self.installed.contains_key(&bundle.id) {
            return Err("Cannot replace an installed applet with an incompatible bundle".into());
        }
        let installed = Installed::Incompatible {
            revision: None,
            name: bundle.name,
            accent: None,
            direction: bundle.direction,
            mismatches: bundle.mismatches,
            origins: Vec::new(),
        };
        self.replace(&bundle.id, installed)
    }

    /// Deletes a revision's files that the index no longer lists.
    pub fn remove_revision(&self, applet_id: &str, revision: u64) {
        let _ = fs::remove_dir_all(self.root.join(applet_id).join(revision.to_string()));
    }

    /// Replaces the entry and writes the index; on a write failure memory keeps agreeing with disk.
    fn replace(&mut self, id: &str, installed: Installed) -> Result<(), String> {
        let replaced = self.installed.insert(id.into(), installed);
        let written = self.write_index();
        if written.is_err() {
            match replaced {
                Some(previous) => self.installed.insert(id.into(), previous),
                None => self.installed.remove(id),
            };
        }
        written
    }

    fn write_index(&self) -> Result<(), String> {
        if self.index_kept {
            return Err("The list of installed applets cannot be read. Restart Moksha.".into());
        }
        let entries: Vec<IndexEntry> = self
            .installed
            .iter()
            .map(|(id, installed)| {
                let entry = entry(id, installed);
                IndexEntry {
                    applet_id: entry.applet_id,
                    revision: revision_of(installed),
                    name: entry.name,
                    accent: entry.accent,
                    status: entry.status,
                    direction: entry.direction,
                    mismatches: entry.mismatches,
                    source: self.sources.get(id).cloned(),
                }
            })
            .collect();
        let encoded = serde_json::to_vec(&entries).map_err(|e| e.to_string())?;
        write_atomic(&self.root.join("index.json"), &encoded)
    }
}

/// Reads `index.json` entry by entry, so one entry this version of Moksha cannot read loses only itself.
/// An entry whose source does not parse is kept without one, as an entry from before sources.
/// A file that is not a JSON array is moved to `index.json.bad`, so the next write cannot replace
/// the only copy, and the index starts empty. A missing file is an empty index. The flag is set
/// when an unreadable file could not be moved, so it must not be written over.
fn read_index(path: &Path) -> (Vec<IndexEntry>, bool) {
    let Ok(bytes) = fs::read(path) else { return (Vec::new(), false) };
    let Ok(values) = serde_json::from_slice::<Vec<serde_json::Value>>(&bytes) else {
        let bad = path.with_extension("json.bad");
        let kept = match fs::rename(path, &bad) {
            Ok(()) => {
                eprintln!("moksha-host: {} is not a list of applets; moved it to {}", path.display(), bad.display());
                false
            }
            Err(error) => {
                eprintln!("moksha-host: {} is not a list of applets and cannot be moved: {error}", path.display());
                true
            }
        };
        return (Vec::new(), kept);
    };
    let entries = values
        .into_iter()
        .filter_map(|mut value| {
            if let Ok(entry) = serde_json::from_value::<IndexEntry>(value.clone()) {
                return Some(entry);
            }
            if let Some(object) = value.as_object_mut() {
                object.remove("source");
            }
            let id = value.get("appletId").and_then(|id| id.as_str()).unwrap_or("?").to_string();
            match serde_json::from_value::<IndexEntry>(value) {
                Ok(entry) => {
                    eprintln!("moksha-host: index entry {id} has a source this version of Moksha cannot read; kept without it");
                    Some(entry)
                }
                Err(error) => {
                    eprintln!("moksha-host: skipped index entry {id}: {error}");
                    None
                }
            }
        })
        .collect();
    (entries, false)
}

/// The launcher needs validated capabilities and local services before any applet opens.
fn classify(directory: &Path, revision: u64, light_registry: bool) -> Option<Installed> {
    let bytes = fs::read(directory.join("bundle.json")).ok()?;
    let current = |bundle: Bundle| {
        let servelets = local_servelets(directory, &bundle);
        Installed::Current { revision, manifest: Box::new(bundle.manifest), servelets }
    };
    // Avoid building a second, generic JSON tree on the common path. Keep the header
    // classifier for old shapes, invalid manifests and detailed mismatch reporting.
    if light_registry && let Ok(bundle) = serde_json::from_slice::<Bundle>(&bytes)
        && compat::current(&bundle) && crate::outbound::validate(&bundle.manifest).is_ok()
    {
        return Some(current(bundle));
    }
    let header: BundleHeader = serde_json::from_slice(&bytes).ok()?;
    let accent = || header.manifest.rest.get("shell")?.get("accent")?.as_str().map(String::from);
    let origins = || -> Vec<String> {
        let listed = header.manifest.rest.get("origins").and_then(|o| o.as_array());
        listed.into_iter().flatten().filter_map(|o| o.as_str().map(String::from)).collect()
    };
    let incompatible = |direction, mismatches| Installed::Incompatible {
        revision: Some(revision),
        name: header.manifest.name.clone(),
        accent: accent(),
        direction,
        mismatches,
        origins: origins(),
    };
    match compat::evaluate(&header) {
        Compatibility::Incompatible { direction, mismatches } => Some(incompatible(direction, mismatches)),
        Compatibility::Current => Some(match serde_json::from_slice::<Bundle>(&bytes) {
            Ok(bundle) if crate::outbound::validate(&bundle.manifest).is_ok() => current(bundle),
            // A manifest in an older shape under the same version numbers stays listed as outdated,
            // with its source, so the user can update or remove it.
            _ => incompatible(Direction::Outdated, vec![Mismatch {
                field: "manifest".into(),
                applet: "older format".into(),
                host: "current format".into(),
            }]),
        }),
    }
}

fn revision_of(installed: &Installed) -> Option<u64> {
    match installed {
        Installed::Current { revision, .. } => Some(*revision),
        Installed::Incompatible { revision, .. } => *revision,
    }
}

/// The entry the installed revision describes, without source details.
fn entry(applet_id: &str, installed: &Installed) -> LauncherEntry {
    let blank = |name: &str, accent: Option<String>, status| LauncherEntry {
        applet_id: applet_id.into(),
        name: name.into(),
        accent,
        icon: None,
        status,
        direction: None,
        mismatches: Vec::new(),
        version: None,
        source: None,
        source_kind: None,
        update: None,
        origins: Vec::new(),
        services: Vec::new(),
        local_services: Vec::new(),
        storage: false,
        notifications: None,
        publisher: None,
        repository: None,
        path: None,
        installed_at: None,
        bundle_sha256: None,
        private: false,
        branch: None,
        update_problem: None,
    };
    match installed {
        Installed::Current { manifest, servelets, .. } => {
            let accent = manifest.shell.as_ref().and_then(|s| s.accent.clone());
            let capabilities = capabilities(manifest);
            let (local_services, services): (Vec<_>, _) = capabilities.services.into_iter().partition(|s| servelets.contains_key(s));
            LauncherEntry {
                origins: manifest.origins.clone(),
                services,
                // A servelet keeps its database on the phone, which Clear data erases.
                storage: capabilities.storage || !local_services.is_empty(),
                local_services,
                notifications: manifest.capabilities.notifications.clone().map(Box::new),
                ..blank(&manifest.name, accent, AppletStatus::Current)
            }
        }
        Installed::Incompatible { name, accent, direction, mismatches, origins, .. } => LauncherEntry {
            direction: Some(*direction),
            mismatches: mismatches.clone(),
            origins: origins.clone(),
            ..blank(name, accent.clone(), AppletStatus::Incompatible)
        },
    }
}

/// The storage and services a manifest declares, as a release record lists them.
pub fn capabilities(manifest: &Manifest) -> ReleaseCapabilities {
    ReleaseCapabilities {
        storage: manifest.capabilities.storage.unwrap_or(false),
        services: manifest.capabilities.services.iter().flatten().map(|s| s.id.clone()).collect(),
    }
}

/// The servelets a current revision bundles: each declared service with a
/// `servelets/<id>/servelet.json` in the bundle. Install checked every file against
/// `bundle.files`, so the module's hash is the one listed there.
fn local_servelets(directory: &Path, bundle: &Bundle) -> LocalServelets {
    let hashes: BTreeMap<&str, &str> = bundle.files.iter().map(|f| (f.path.as_str(), f.sha256.as_str())).collect();
    let declared = bundle.manifest.capabilities.services.iter().flatten();
    let mut ids = BTreeSet::new();
    declared
        .filter(|service| hashes.contains_key(format!("servelets/{}/servelet.json", service.id).as_str()))
        .map(|service| {
            // Two services with one servelet id would let a second module open the database the
            // first one joined, so only the first runs.
            let servelet = local_servelet(directory, &service.id, &hashes).and_then(|servelet| {
                if ids.insert(servelet.id.clone()) {
                    Ok(servelet)
                } else {
                    Err(format!("another service of this applet already bundles servelet {}", servelet.id))
                }
            });
            (service.id.clone(), servelet)
        })
        .collect()
}

/// Reads one `servelet.json` and checks that this version of Moksha can run its module.
fn local_servelet(directory: &Path, service_id: &str, hashes: &BTreeMap<&str, &str>) -> Result<LocalServelet, String> {
    let base = format!("servelets/{service_id}");
    let bytes = fs::read(directory.join(&base).join("servelet.json")).map_err(|e| format!("cannot read servelet.json: {e}"))?;
    let declaration: serde_json::Value = serde_json::from_slice(&bytes).map_err(|e| format!("servelet.json is not JSON: {e}"))?;
    let text = |field: &str| declaration.get(field).and_then(|v| v.as_str());
    let abi = declaration.get("abi").and_then(|v| v.as_u64());
    if abi != Some(u64::from(moksha_servelet_runtime::ABI)) {
        return Err(format!("it needs servelet ABI {}, and this version of Moksha runs ABI {}", abi.unwrap_or(0), moksha_servelet_runtime::ABI));
    }
    if text("engine") != Some("wasm") {
        return Err(format!("this version of Moksha cannot run the {} engine", text("engine").unwrap_or("unnamed")));
    }
    if text("runtime") != Some("local") {
        return Err("servelet.json does not say runtime \"local\"".into());
    }
    let wasm = format!("{base}/servelet.wasm");
    let listed = hashes.get(wasm.as_str()).ok_or("the bundle has no servelet.wasm")?;
    let sha256 = text("sha256").ok_or("servelet.json has no sha256")?;
    if sha256 != *listed {
        return Err("servelet.wasm does not match servelet.json".into());
    }
    let path = directory.join(&wasm);
    if !path.is_file() {
        return Err("servelet.wasm is missing".into());
    }
    // The id names the shared database; the hash decides whether this applet may join it.
    let id = text("id").filter(|id| crate::imports::is_id(id)).ok_or("servelet.json has no valid id")?;
    if sha256.len() != 64 || !sha256.bytes().all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase()) {
        return Err("servelet.json has an invalid sha256".into());
    }
    Ok(LocalServelet { id: id.into(), wasm: path, sha256: sha256.into() })
}

fn write_revision(directory: &Path, bundle: &Bundle, files: VerifiedFiles) -> Result<(), String> {
    let _ = fs::remove_dir_all(directory);
    for (path, bytes) in files.0 {
        let target = directory.join(&path);
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent).map_err(|e| format!("Cannot create {path}: {e}"))?;
        }
        fs::write(&target, bytes).map_err(|e| format!("Cannot write {path}: {e}"))?;
    }
    let metadata = serde_json::to_vec(bundle).map_err(|e| e.to_string())?;
    write_atomic(&directory.join("bundle.json"), &metadata).map_err(|e| format!("Cannot write bundle.json: {e}"))
}

/// Replaces the file so that, after a power loss, it holds either the old or the new bytes.
pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = path.parent();
    if let Some(parent) = parent {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let temporary = path.with_extension("tmp");
    let mut file = fs::File::create(&temporary).map_err(|e| e.to_string())?;
    file.write_all(bytes).and_then(|()| file.sync_all()).map_err(|e| e.to_string())?;
    drop(file);
    fs::rename(&temporary, path).map_err(|e| e.to_string())?;
    // The rename itself is durable once the directory is synced. Some file systems refuse to
    // sync a directory; the file is written either way.
    if let Some(directory) = parent.and_then(|p| fs::File::open(p).ok()) {
        let _ = directory.sync_all();
    }
    Ok(())
}

/// The ASCII origin of a URL, such as `https://news.ycombinator.com`.
pub fn origin_of(url: &str) -> Option<String> {
    url::Url::parse(url).ok().map(|u| u.origin().ascii_serialization())
}
