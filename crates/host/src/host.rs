//! The host core: turns shell events into shell commands.
use crate::{
    applets::{self, Applets},
    contexts::{BackSlot, CallHandle, ContextView, Contexts, Resume, Session},
    debug_log,
    documents::Documents,
    flows::{Deletion, Flow, Updates, erasing_message},
    storage_worker,
};
use moksha_contracts::*;
use serde_json::{Value, json};
use std::{
    collections::{BTreeMap, HashMap, HashSet},
    path::{Path, PathBuf},
    sync::OnceLock,
    time::{Instant, SystemTime, UNIX_EPOCH},
};

/// An applet in the background longer than this is retired and recreated on resume, unless it
/// holds a page. A wake set when its window suspends retires it while it is away.
const SUSPEND_RETIRE_MS: u64 = 600_000;
/// The limit while a context is revealed: while the user is on a website, for sign-in codes,
/// file pickers and other apps they return from.
const REVEALED_RETIRE_MS: u64 = 600_000;
/// At most this many applets stay live. Starting another retires the one suspended longest.
const LIVE_APPLETS_MAX: usize = 3;
/// `ComponentCallbacks2` levels. Memory pressure frees in steps, as `trim_memory` says. Some phones
/// send `TRIM_MEMORY_BACKGROUND` (40) within a second of every app switch; discarding or retiring
/// then would cost every return, so that level only trims caches. Android 14 and later send apps
/// only `TRIM_MEMORY_UI_HIDDEN` (20) and `TRIM_MEMORY_BACKGROUND`, so there `SUSPEND_RETIRE_MS`
/// alone retires suspended applets.
const TRIM_MEMORY_RUNNING_LOW: u32 = 10;
const TRIM_MEMORY_RUNNING_CRITICAL: u32 = 15;
const TRIM_MEMORY_UI_HIDDEN: u32 = 20;
const TRIM_MEMORY_MODERATE: u32 = 60;
const TRIM_MEMORY_COMPLETE: u32 = 80;
/// At `TRIM_MEMORY_COMPLETE` the last used applet retires only once suspended this long. Some
/// phones send that level whenever the app goes idle in the background, a second after a leave;
/// retiring then would make every return a full start.
const TRIM_COMPLETE_RETIRE_MS: u64 = 60_000;

#[derive(Default)]
pub struct Host {
    pub web_feeds: HashMap<String, crate::web_feeds::Binding>,
    pub renderers: crate::endpoints::Registry,
    pub media: HashMap<u64, String>,
    pub transfers: HashMap<String, crate::transfers::Transfer>,
    pub outbound: HashMap<u64, crate::outbound::Flight>,
    pub files_dir: Option<PathBuf>,
    /// The app's cache directory, where shared debug logs go.
    pub cache_dir: Option<PathBuf>,
    pub limits: Limits,
    pub applets: Applets,
    pub documents: Documents,
    pub contexts: Contexts,
    pub out: Vec<ShellCommand>,
    /// Writes resume files off this thread.
    pub writer: crate::writer::Writer,
    /// A debuggable APK accepts development builds from `hacklet-import/`.
    pub debuggable: bool,
    /// The running add, review or update flow.
    pub flow: Option<Flow>,
    pub updates: Updates,
    /// Epoch seconds until which each provider's API calls are refused.
    pub rate_reset_s: HashMap<Provider, u64>,
    pub next_request: u64,
    /// Storage jobs erasing an applet's data, by job id, with the install or removal that waits for them.
    pub deletions: HashMap<u64, Deletion>,
    /// Every covered context stays awake: the debug switch that turns resting off.
    pub activity_off: bool,
    /// Covered websites load images: the debug switch that turns light pages off.
    pub light_off: bool,
    /// The host keeps no cached watch values: the debug switch that turns the store's cache off.
    pub store_off: bool,
    /// Compare website-first and foreground-first creation for fresh starts.
    pub website_first: bool,
    pub light_registry: bool,
    /// The app, WebView and phone the shell named at `Attach`, for debug logs.
    pub device: DeviceInfo,
    /// When the wake the activity controller last asked for is due; 0 before the first.
    pub activity_wake_ms: u64,
    /// No waiting context starts before this (`mono_ms`): a memory trim came less than
    /// `EAGER_TRIM_PAUSE_MS` ago.
    pub eager_paused_until_ms: u64,
    /// The level of the trim that set `eager_paused_until_ms`; 0 before the first.
    pub eager_pause_level: u32,
    /// Applets whose start the current pause put off, logged once each.
    pub eager_skips_logged: HashSet<String>,
    /// Watch streams (applet, context, stream) whose message the store missed, until a snapshot
    /// reaches it again.
    pub store_dirty: HashSet<(String, String, String)>,
}

/// Wall-clock milliseconds since the Unix epoch, for times that are saved, sent out of the host or
/// compared with a time from outside it.
pub fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

/// Milliseconds since the host first asked, from a clock that a change of the phone's time does
/// not move. For deadlines, timers and budgets compared only inside this process.
pub fn mono_ms() -> u64 {
    static START: OnceLock<Instant> = OnceLock::new();
    START.get_or_init(Instant::now).elapsed().as_millis() as u64
}

impl Host {
    pub fn dispatch(&mut self, event: ShellEvent) -> Result<Vec<ShellCommand>, String> {
        let now = mono_ms();
        match event {
            ShellEvent::MediaResult { save_id, received, total, reason } => {
                if let Some(owner) = self.media.get(&save_id).cloned() {
                    let mut data = json!({ "saveId": save_id });
                    if let Some(received) = received {
                        data["received"] = json!(received);
                        if let Some(total) = total { data["total"] = json!(total); }
                        self.foreground_event(&owner, "media.progress", data);
                    } else {
                        self.media.remove(&save_id);
                        if let Some(reason) = reason {
                            data["reason"] = json!(reason);
                            self.foreground_event(&owner, "media.failed", data);
                        } else {
                            self.foreground_event(&owner, "media.saved", data);
                        }
                    }
                }
            }
            ShellEvent::OutboundResult { request_id, data, status, reason } => self.outbound_result(request_id, data, status, reason),
            ShellEvent::Attach { files_dir, cache_dir, debuggable, activity_off, light_off, store_off, website_first, light_registry, device } => {
                self.end_flow();
                self.contexts = Contexts::default();
                self.documents = Documents::default();
                self.light_registry = light_registry;
                self.applets = Applets::load(Path::new(&files_dir), light_registry);
                debug_log::configure(Path::new(&files_dir), Path::new(&cache_dir), &device);
                self.device = device;
                self.files_dir = Some(files_dir.into());
                self.transfers.clear();
                let _ = std::fs::remove_dir_all(Path::new(&cache_dir).join("generated-files"));
                let _ = std::fs::remove_dir_all(Path::new(&cache_dir).join("shared-exports"));
                self.cache_dir = Some(cache_dir.into());
                self.debuggable = debuggable;
                self.activity_off = activity_off;
                self.light_off = light_off;
                self.store_off = store_off;
                self.website_first = website_first;
                self.activity_wake_ms = 0;
                self.load_updates();
            }
            ShellEvent::ManagerAttached => {
                // A new manager window has none of the old flow's screens.
                self.end_flow();
                self.show_launcher();
            }
            ShellEvent::Resumed { applet_id: Some(applet_id) } => self.window_resumed(&applet_id),
            ShellEvent::Resumed { applet_id: None } => {
                if self.flow.is_none() {
                    self.show_launcher();
                }
            }
            ShellEvent::Suspended { applet_id } => self.window_suspended(applet_id.as_deref()),
            ShellEvent::Back { applet_id } => self.back(applet_id, now),
            ShellEvent::WebsiteDone { applet_id } => {
                if let Some(id) = applet_id.filter(|id| self.is_live(id)) {
                    self.website_done(&id);
                }
            }
            ShellEvent::OpenApplet { applet_id } => self.start_window(&applet_id, None),
            ShellEvent::AppletWindowCreated { applet_id, restored, preconnect, activate_early } => {
                self.window_created(&applet_id, restored, preconnect, activate_early);
            }
            ShellEvent::AppletWindowClosed { applet_id, finished } => self.window_closed(&applet_id, finished),
            ShellEvent::OpenUrl { url, applet_id, external } => self.open_url(&url, applet_id, external),
            ShellEvent::Home => self.show_launcher(),
            ShellEvent::Menu { applet_id, action } => {
                if let Some(id) = applet_id.filter(|id| self.is_live(id)) {
                    self.menu(&id, action);
                }
            }
            ShellEvent::DocumentStarted { view, url } => self.document_started(view, url, now),
            ShellEvent::DocumentMessage { view, payload } => self.document_message(view, &payload, now),
            ShellEvent::ContextNavigated { view, url, index, size, can_go_back, can_go_forward, same_document, reload } => {
                let reported = ContextView { index, size, can_go_back, can_go_forward, ..ContextView::at(url) };
                self.context_navigated(view, reported, same_document, reload);
            }
            ShellEvent::RendererUnresponsive { view, reload_only } => {
                self.renderer_unresponsive(view, reload_only);
            }
            ShellEvent::RendererProbed { view, token, responsive, reload_only } => {
                self.renderer_probed(view, token, responsive, reload_only, now);
            }
            ShellEvent::RendererGone { view, reload_requested, shared_reload } => {
                if debug_log::on(&view.applet_id) {
                    debug_log::host(&view.applet_id, "renderer.gone", json!({ "view": view.role }));
                }
                self.renderer_gone(&view, reload_requested, shared_reload, now)
            }
            ShellEvent::HistoryUnmoved { view } => self.history_unmoved(&view),
            ShellEvent::InputDone { view, token, ok, message } => self.input_done(&view, token, ok, message),
            ShellEvent::WindowRequested { view, url } => self.window_requested(view, &url),
            ShellEvent::ImportFound { kind: ImportKind::Bundle, path, payload, release: _ } => self.import_dev(&path, &payload),
            ShellEvent::ImportFound { kind: ImportKind::Bundled, path, payload, release } => {
                self.import_bundled(&path, &payload, release.as_deref())
            }
            ShellEvent::ServiceResponse { request_id, status, body } => {
                self.log_service(request_id, json!({ "status": status }), now);
                self.finish_op(request_id, None, Ok(crate::services::result(status, body)));
            }
            ShellEvent::ServiceFailed { request_id, code, message } => {
                self.log_service(request_id, json!({ "code": code }), now);
                self.finish_op(request_id, None, Err(ErrorBody::new(code, message)));
            }
            ShellEvent::StorageCompleted { payload } => self.storage_completed(&payload)?,
            ShellEvent::StoreCached { applet_id, context, stream, serial, url, at, snapshot } => {
                self.store_cached(&applet_id, &context, &stream, serial, &url, at, snapshot)
            }
            ShellEvent::ProjectionReady { applet_id, context, stream, serial, generation, turn, epoch, seq, kind, payload } => {
                let key = (context.clone(), stream.clone());
                let valid = self.session(&applet_id).is_some_and(|s| {
                    s.subscriptions.get(&key).is_some_and(|sub| sub.ordered && sub.serial == serial && sub.epoch == epoch)
                    && s.contexts.get(&context).and_then(|c| c.last_view.as_ref()).is_some_and(|view|
                        view["generation"] == generation && view["n"] == turn)
                });
                if valid && let Some(foreground) = self.foreground_view(&applet_id)
                    && self.context_view(&applet_id, &context).and_then(|v| self.documents.current(&v)).is_some_and(|d| d.generation == generation)
                {
                    let send = self.session_mut(&applet_id).and_then(|session| {
                        let sub = session.subscriptions.get_mut(&key)?;
                        if session.suspended_at_ms.is_some() {
                            sub.delivery = Default::default();
                            return Some(payload);
                        }
                        sub.delivery.send(generation, turn, seq, kind, payload, now)
                    });
                    if let Some(payload) = send { self.post_emit(&foreground, &context, &stream, kind, payload); }
                }
            }
            ShellEvent::StoreResync { applet_id, context, stream } => self.store_resync(&applet_id, &context, &stream, now),
            ShellEvent::WebsiteDataRemoved { applet_id } => self.website_data_removed(applet_id.as_deref()),
            ShellEvent::Tick => self.tick(now),
            ShellEvent::TrimMemory { level } => self.trim_memory(level),
            event @ ShellEvent::FetchCompleted { .. } => self.fetch_completed(event),
            ShellEvent::AddFromRepository { input, credentials } => self.add_from_repository(&input, credentials),
            ShellEvent::ReviewFile { path, release } => self.review_file(&path, release.as_deref()),
            ShellEvent::ChooseCandidate { applet_id, version } => self.choose_candidate(&applet_id, version.as_deref()),
            ShellEvent::ReviewDecision { review_id, accept, replace } => self.review_decision(&review_id, accept, replace),
            ShellEvent::CheckUpdates { applet_id, manual, credentials } => self.check_updates(applet_id, manual, credentials),
            ShellEvent::CancelFlow => self.cancel_flow(),
            ShellEvent::RemoveApplet { applet_id } => {
                Self::forget_log(&applet_id);
                self.remove_applet(&applet_id)
            }
            ShellEvent::ClearData { applet_id } => {
                Self::forget_log(&applet_id);
                self.clear_data(&applet_id)
            }
            ShellEvent::KeepVersion { applet_id } => self.keep_version(&applet_id),
            ShellEvent::JsDialog { view, token } => self.js_dialog(&view, token, now),
            ShellEvent::JsDialogClosed { view, token } => self.js_dialog_closed(&view, token, now),
            ShellEvent::UserActionDone { token, ok, code, message, result } => self.user_action_done(token, ok, code, message, result),
            ShellEvent::FilesSent { token, ok, code, message } => self.files_sent(token, ok, code, message),
            ShellEvent::GrantEnded { view, grant, used } => self.grant_ended(&view, grant, used, now),
            ShellEvent::DebugLog { applet_id, on } => debug_log::set(&applet_id, on),
            ShellEvent::Log { applet_id, entry } => debug_log::shell(&applet_id, entry),
            // The log thread answers both; without it, an export is answered here.
            ShellEvent::ExportLog { applet_id } => {
                if !debug_log::export(&applet_id) {
                    self.out.push(ShellCommand::LogExported { applet_id, path: None });
                }
            }
            ShellEvent::DeleteLog { applet_id } => {
                debug_log::delete(&applet_id);
            }
            ShellEvent::LogExportDone { applet_id, path } => self.out.push(ShellCommand::LogExported { applet_id, path }),
            ShellEvent::LogDeleted { applet_id } => self.out.push(ShellCommand::LogDeleted { applet_id }),
        }
        self.start_due_contexts(now);
        self.refresh_activity(now);
        Ok(std::mem::take(&mut self.out))
    }

    /// Turns the applet's debug log off and deletes it, as erasing its data or removing it does.
    fn forget_log(applet_id: &str) {
        debug_log::set(applet_id, false);
        debug_log::delete(applet_id);
    }

    /// A service request ended: its duration and `outcome` (status or error code), when logged.
    fn log_service(&self, request_id: u64, outcome: Value, now: u64) {
        let Some(op) = self.documents.op(request_id) else { return };
        if debug_log::on(&op.view.applet_id) {
            let mut data = json!({ "ms": now.saturating_sub(op.started_ms) });
            if let (Some(data), Value::Object(outcome)) = (data.as_object_mut(), outcome) {
                data.extend(outcome);
            }
            debug_log::host(&op.view.applet_id, "service.result", data);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Messages to documents

    pub fn post(&mut self, view: &ViewRef, message: &HostMessage) {
        if let Ok(payload) = serde_json::to_string(message) {
            self.post_payload(view, payload);
        }
    }

    /// Sends an encoded message. Watch messages held for the foreground go first, so it gets
    /// everything in the order it was sent.
    pub fn post_payload(&mut self, view: &ViewRef, payload: String) {
        if view.role == Role::Foreground {
            self.flush_held(&view.applet_id);
        }
        self.out.push(ShellCommand::PostMessage { view: view.clone(), payload });
    }

    pub fn respond(&mut self, view: &ViewRef, document_id: &str, request_id: u64, outcome: Result<Value, ErrorBody>) {
        let (result, error) = match outcome {
            Ok(value) => (Some(value), None),
            Err(error) => (None, Some(error)),
        };
        let message = HostMessage::Response { document_id: document_id.into(), request_id, result, error };
        self.post(view, &message);
    }

    pub fn event(&mut self, view: &ViewRef, name: &str, data: Value) {
        let Some(document) = self.documents.current(view) else { return };
        let message = HostMessage::Event { document_id: document.id.clone(), name: name.into(), data };
        self.post(view, &message);
    }

    pub fn session(&self, applet_id: &str) -> Option<&Session> {
        self.contexts.sessions.get(applet_id)
    }

    pub fn session_mut(&mut self, applet_id: &str) -> Option<&mut Session> {
        self.contexts.sessions.get_mut(applet_id)
    }

    /// Whether the applet is live: its views exist.
    pub fn is_live(&self, applet_id: &str) -> bool {
        self.contexts.sessions.contains_key(applet_id)
    }

    pub fn foreground_view(&self, applet_id: &str) -> Option<ViewRef> {
        self.is_live(applet_id).then(|| ViewRef { applet_id: applet_id.into(), role: Role::Foreground })
    }

    /// The view of a context the live applet declares.
    pub fn context_view(&self, applet_id: &str, context_id: &str) -> Option<ViewRef> {
        let session = self.session(applet_id)?;
        session.contexts.contains_key(context_id).then(|| ViewRef {
            applet_id: applet_id.into(),
            role: Role::Context(context_id.into()),
        })
    }

    pub fn context_mut(&mut self, applet_id: &str, context_id: &str) -> Option<&mut ContextView> {
        self.session_mut(applet_id)?.contexts.get_mut(context_id)
    }

    pub fn foreground_event(&mut self, applet_id: &str, name: &str, data: Value) {
        if let Some(view) = self.foreground_view(applet_id) {
            self.event(&view, name, data);
        }
    }

    fn broadcast(&mut self, applet_id: &str, name: &str, data: Value) {
        let Some(session) = self.session(applet_id) else { return };
        let ids: Vec<String> = session.contexts.keys().cloned().collect();
        self.foreground_event(applet_id, name, data.clone());
        for id in ids {
            if let Some(view) = self.context_view(applet_id, &id) {
                self.event(&view, name, data.clone());
            }
        }
    }

    /// The live applet's revision and manifest.
    pub fn active_manifest(&self, applet_id: &str) -> Option<(u64, &Manifest)> {
        self.session(applet_id)?;
        self.applets.current(applet_id)
    }

    // -----------------------------------------------------------------------------------------
    // Applet lifecycle

    pub fn show_launcher(&mut self) {
        let updates_checked_at = self.updates_checked_at();
        self.out.push(ShellCommand::ShowLauncher { applets: self.launcher_entries(), updates_checked_at });
    }

    // -----------------------------------------------------------------------------------------
    // Applet windows

    /// Starts or brings forward an applet's window. The applet starts at creation or resume,
    /// with `opening`, a `(context, url)` link, loaded in place of where it was.
    fn start_window(&mut self, applet_id: &str, opening: Option<(String, String)>) {
        let url = opening.as_ref().map(|(_, url)| url.clone());
        let opens_link = opening.is_some();
        self.contexts.pending_open.insert(applet_id.into(), opening);
        self.out.push(ShellCommand::StartAppletWindow { applet_id: applet_id.into(), url });
        // A window already on screen does not resume again: a link, or a Reload after the
        // pages stopped, starts the applet now.
        let resumed = self.contexts.resumed_window.as_deref() == Some(applet_id);
        if resumed && (opens_link || !self.is_live(applet_id)) {
            self.window_resumed(applet_id);
        }
    }

    /// An applet's window resumed. A live applet continues where it was, however long it was
    /// away: retiring happens in the background, never as the user returns. Otherwise it starts,
    /// from where it was when it has a resume target. Other live applets are left as they are.
    fn window_resumed(&mut self, applet_id: &str) {
        self.contexts.resumed_window = Some(applet_id.into());
        let opening = self.contexts.pending_open.remove(applet_id).flatten();
        if let Some(session) = self.session_mut(applet_id) {
            let suspended = session.suspended_at_ms.take().is_some();
            if opening.is_none() {
                self.flush_held(applet_id);
                self.replay_reveal(applet_id);
                if suspended {
                    self.broadcast(applet_id, "resumed", json!({}));
                }
                return;
            }
            // A link starts the applet again with a fresh history, so its first Back leaves the
            // applet, and the shell's events reach a foreground that binds after the commands below.
            self.retire_for_resume(applet_id);
        }
        let resume = self.take_resume(applet_id);
        self.activate_window(applet_id, resume, opening);
    }

    fn activate_window(&mut self, applet_id: &str, resume: Option<Resume>, opening: Option<(String, String)>) {
        let open_context = opening.as_ref().map(|(context, _)| context.clone());
        self.activate(applet_id, resume, opening);
        if let Some(session) = self.session_mut(applet_id) {
            session.open_context = open_context;
        }
    }

    /// An applet's window suspends its live applet. Where it is gets saved, so its Recents card
    /// restores it if the process ends in the background.
    fn window_suspended(&mut self, applet_id: Option<&str>) {
        let Some(applet_id) = applet_id else { return };
        if self.contexts.resumed_window.as_deref() == Some(applet_id) {
            self.contexts.resumed_window = None;
        }
        let Some(session) = self.session_mut(applet_id) else { return };
        session.suspended_at_ms = Some(now_ms());
        let interrupted = session.take_calls(|call| call.receipt.is_some());
        session.pending_grants.clear();
        session.grants.clear();
        session.kept_logged = false;
        session.trim_retire = false;
        let limit = Self::retire_limit(session);
        let resume = Self::resume_of(session);
        for (_, handle) in interrupted {
            self.fail_call(applet_id, &handle, ErrorBody::new(ErrorCode::ContextReplaced, "Action interrupted by suspension"));
        }
        self.save_resume(applet_id, &resume);
        self.broadcast(applet_id, "suspended", json!({}));
        // The shell's clock stops while no window is in front; this wake retires the applet on time.
        self.out.push(ShellCommand::Wake { delay_ms: limit });
    }

    /// A window Android created anew (not from its Recents card) starts its applet fresh.
    /// The window gets the launcher entries its menu and info pages read, which a process
    /// started from a Recents card has not sent to any window yet.
    fn window_created(&mut self, applet_id: &str, restored: bool, preconnect: bool, activate_early: bool) {
        let updates_checked_at = self.updates_checked_at();
        self.out.push(ShellCommand::UpdateApplets { applets: self.launcher_entries(), updates_checked_at });
        if preconnect && !self.is_live(applet_id) && !self.erasing(applet_id) {
            self.preconnect(applet_id, restored);
        }
        if !restored {
            // A late creation event must not replace a session already started by resume.
            if activate_early && self.contexts.resumed_window.as_deref() == Some(applet_id) && self.is_live(applet_id) {
                return;
            }
            self.retire_session(applet_id);
            self.forget_resume(applet_id);
            if activate_early && !self.erasing(applet_id) && self.applets.current(applet_id).is_some() {
                let opening = self.contexts.pending_open.remove(applet_id).flatten();
                self.activate_window(applet_id, None, opening);
            }
        }
        self.replay_reveal(applet_id);
    }

    fn preconnect(&mut self, applet_id: &str, restored: bool) {
        let Some((_, manifest)) = self.applets.current(applet_id) else { return };
        let Some(first) = manifest.contexts.first() else { return };
        // Leave a restored target available for activation, including its saved UI state.
        if restored && !self.contexts.resumes.contains_key(applet_id)
            && let Some(resume) = self.read_resume(applet_id)
        {
            self.contexts.resumes.insert(applet_id.into(), resume);
        }
        let opening = self.contexts.pending_open.get(applet_id).and_then(Option::as_ref);
        let saved = self.contexts.resumes.get(applet_id).filter(|_| restored);
        let url = opening.map(|(_, url)| url).or_else(|| saved?.urls.get(&first.id)).unwrap_or(&first.start_url);
        if let Some(origin) = applets::origin_of(url)
            && origin.starts_with("https://")
            && manifest.origins.iter().any(|site| applets::origin_of(site).as_ref() == Some(&origin))
        {
            self.out.push(ShellCommand::Preconnect { applet_id: applet_id.into(), origin });
        }
    }

    /// Shows the live applet's revealed context again. The shell drops commands for an applet
    /// without a window, so a window created or resumed later may have missed the reveal. A
    /// window that already shows the context only updates its title.
    fn replay_reveal(&mut self, applet_id: &str) {
        let Some(context) = self.session(applet_id).and_then(|s| s.revealed.clone()) else { return };
        let Some(title) = self.active_manifest(applet_id).map(|(_, m)| m.name.clone()) else { return };
        let view = ViewRef { applet_id: applet_id.into(), role: Role::Context(context) };
        self.out.push(ShellCommand::RevealContext { view, title });
    }

    /// A destroyed window takes its applet's views with it. The applet keeps where it was
    /// unless the user closed the window.
    fn window_closed(&mut self, applet_id: &str, finished: bool) {
        if self.contexts.resumed_window.as_deref() == Some(applet_id) {
            self.contexts.resumed_window = None;
        }
        self.contexts.pending_open.remove(applet_id);
        self.retire_for_resume(applet_id);
        if finished {
            self.forget_resume(applet_id);
        }
    }

    fn resume_path(&self, applet_id: &str) -> Option<PathBuf> {
        Some(self.files_dir.as_ref()?.join("applets").join(applet_id).join("resume.json"))
    }

    pub(crate) fn resume_of(session: &Session) -> Resume {
        Resume {
            urls: session.contexts.iter().map(|(id, c)| (id.clone(), c.url.clone())).collect::<BTreeMap<_, _>>(),
            saved: session.saved.clone(),
        }
    }

    /// Saved on the writer thread: this runs while the user leaves or uses the applet.
    pub(crate) fn save_resume(&mut self, applet_id: &str, resume: &Resume) {
        let (Some(path), Ok(bytes)) = (self.resume_path(applet_id), serde_json::to_vec(resume)) else { return };
        self.writer.write(path, bytes);
    }

    /// Where the applet was: kept in memory, else saved before the process last ended.
    fn take_resume(&mut self, applet_id: &str) -> Option<Resume> {
        self.contexts.resumes.remove(applet_id).or_else(|| self.read_resume(applet_id))
    }

    fn read_resume(&self, applet_id: &str) -> Option<Resume> {
        let bytes = self.writer.read(&self.resume_path(applet_id)?)?;
        serde_json::from_slice(&bytes).ok()
    }

    pub fn forget_resume(&mut self, applet_id: &str) {
        self.contexts.resumes.remove(applet_id);
        if let Some(path) = self.resume_path(applet_id) {
            self.writer.delete(path);
        }
    }

    /// Opens a website link. Without a picked applet the user chooses first: one of the applets
    /// that declare its site, or a new applet. The picked applet's window opens and the applet
    /// starts again, its other contexts at their last URLs, with the link in the context that
    /// starts on its site (or the first), and its routes decide whether the link shows the
    /// applet's screen or the website.
    fn open_url(&mut self, url: &str, chosen: Option<String>, external: bool) {
        // A link from an applet's page explains itself there.
        let window = self.contexts.resumed_window.clone();
        let info = |message: String| ShellCommand::ShowInfo { applet_id: window.clone(), title: "Moksha".into(), message };
        let Some(parsed) = url::Url::parse(url.trim()).ok().filter(|u| matches!(u.scheme(), "http" | "https")) else {
            return self.out.push(info("Moksha opens only website links".into()));
        };
        // Moksha blocks cleartext traffic, so an http page could not load.
        if parsed.scheme() == "http" {
            return self.out.push(info("Moksha opens only secure https links".into()));
        }
        let origin = parsed.origin().ascii_serialization();
        let url = parsed.to_string();
        let candidates: Vec<String> =
            self.applets.for_origin(&origin).into_iter().filter(|id| !self.erasing(id)).collect();
        let applet_id = match chosen {
            Some(id) if candidates.contains(&id) => id,
            Some(_) => return self.out.push(info("That applet no longer uses this website".into())),
            None => {
                let applets = candidates.iter().filter_map(|id| self.applets.entry(id)).collect();
                return self.out.push(ShellCommand::ChooseApplet { url, applets, external });
            }
        };
        let Some((_, manifest)) = self.applets.current(&applet_id) else { return };
        let starts_here = manifest.contexts.iter().find(|c| applets::origin_of(&c.start_url).as_deref() == Some(&origin));
        let Some(context) = starts_here.or(manifest.contexts.first()).map(|c| c.id.clone()) else { return };
        self.start_window(&applet_id, Some((context, url)));
    }

    /// A context's window the shell did not open as a popup. A page on the applet's own sites
    /// loads in place, where its routes decide what shows; a site another applet uses opens in
    /// that applet; any other site shows in a website sheet over the applet.
    fn window_requested(&mut self, view: ViewRef, url: &str) {
        let Role::Context(_) = &view.role else { return };
        let Some((_, manifest)) = self.active_manifest(&view.applet_id).filter(|_| self.context_view_matches(&view)) else { return };
        // An http window is dropped: Moksha blocks cleartext traffic.
        let Some(origin) = url::Url::parse(url).ok().filter(|u| u.scheme() == "https").map(|u| u.origin().ascii_serialization()) else {
            return;
        };
        if manifest.origins.iter().any(|o| applets::origin_of(o).as_deref() == Some(&origin)) {
            self.begin_load(&view, mono_ms());
            return self.out.push(ShellCommand::LoadUrl { view, url: url.into(), mode: NavigateMode::Push, same_document: false, link_hint: None });
        }
        let others: Vec<String> = self
            .applets
            .for_origin(&origin)
            .into_iter()
            .filter(|id| *id != view.applet_id && !self.erasing(id))
            .collect();
        match others.as_slice() {
            [] => self.out.push(ShellCommand::ShowWindow { view, url: url.into() }),
            [only] => {
                let only = only.clone();
                self.open_url(url, Some(only), false)
            }
            _ => self.open_url(url, None, false),
        }
    }

    /// Whether `view` is a context of its live applet.
    fn context_view_matches(&self, view: &ViewRef) -> bool {
        let Role::Context(id) = &view.role else { return false };
        self.session(&view.applet_id).is_some_and(|s| s.contexts.contains_key(id))
    }

    /// A Back that leaves the applet moves its window behind the previous task, as an app's
    /// does. The applet stays where it was and suspends.
    pub fn leave_on_back(&mut self, applet_id: &str) {
        if self.is_live(applet_id) {
            self.out.push(ShellCommand::MoveTaskToBack { applet_id: Some(applet_id.into()) });
        }
    }

    /// Starts an applet in its window, or recreates it from `resume` at its contexts' last
    /// committed URLs. `opening` loads one context at a shared link instead. An applet that
    /// cannot start explains why in its window, which closes after.
    pub fn activate(&mut self, applet_id: &str, resume: Option<Resume>, opening: Option<(String, String)>) {
        let window = Some(applet_id.to_string());
        if self.erasing(applet_id) {
            return self.out.push(ShellCommand::ShowError { applet_id: window, message: erasing_message(applet_id) });
        }
        let Some((revision, manifest)) = self.applets.current(applet_id).map(|(r, m)| (r, m.clone())) else {
            return match self.applets.entry(applet_id) {
                Some(entry) => self.out.push(ShellCommand::ShowStatus {
                    applet_id: window,
                    kind: StatusKind::Incompatible,
                    details: incompatible_details(&entry),
                    applet: Some(Box::new(entry)),
                }),
                None => self.out.push(ShellCommand::ShowError { applet_id: window, message: format!("Applet {applet_id} is not installed") }),
            };
        };
        let page_script = match self.applets.page_script(applet_id, revision) {
            Ok(script) => script,
            Err(message) => return self.out.push(ShellCommand::ShowError { applet_id: window, message }),
        };
        self.make_room(applet_id);
        let mut session = Session::new(applet_id.into(), revision, resume.is_some());
        session.page_script = page_script;
        let (mut urls, saved) = resume.map(|r| (r.urls, r.saved)).unwrap_or_default();
        let opening_context = opening.as_ref().map(|(id, _)| id.clone()).filter(|id| manifest.contexts.iter().any(|c| &c.id == id));
        urls.extend(opening);
        session.saved = saved;
        self.out.push(ShellCommand::ShowApplet {
            applet_id: applet_id.into(),
            name: manifest.name.clone(),
            accent: manifest.shell.as_ref().and_then(|s| s.accent.clone()),
            icon: self.applets.icon(applet_id),
        });
        let website_first = self.website_first && !session.restored;
        let foreground = ShellCommand::CreateView {
            view: ViewRef { applet_id: applet_id.into(), role: Role::Foreground },
            url: self.applets.foreground_url(applet_id, revision, &manifest.foreground.entry),
            origins: vec![foreground_origin(applet_id)],
            start_script: None,
        };
        let foreground_index = self.out.len();
        // Every context exists from the start, at the URL its view will load once it starts.
        for context in &manifest.contexts {
            let url = urls.get(&context.id).cloned().unwrap_or_else(|| context.start_url.clone());
            session.contexts.insert(context.id.clone(), ContextView { lazy: context.lazy(), ..ContextView::at(url) });
        }
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "applet.open", json!({ "revision": revision, "restored": session.restored }));
        }
        self.contexts.sessions.insert(applet_id.into(), session);
        // The context a link opens, or the first one, starts now; the others follow one by one.
        let first = opening_context.or_else(|| manifest.contexts.first().map(|c| c.id.clone()));
        let now = mono_ms();
        for context in &manifest.contexts {
            if self.activity_off || Some(&context.id) == first.as_ref() {
                self.start_context(applet_id, &context.id, now);
            }
        }
        // Keep the website's setup commands together with its CreateView.
        if website_first {
            self.out.push(foreground);
        } else {
            self.out.insert(foreground_index, foreground);
        }
    }

    /// Keeps the live applets under `LIVE_APPLETS_MAX` before `applet_id` starts: the applet
    /// suspended longest retires for resume. A resumed applet is never retired for room.
    fn make_room(&mut self, applet_id: &str) {
        let others = self.contexts.sessions.keys().filter(|id| *id != applet_id).count();
        if others < LIVE_APPLETS_MAX {
            return;
        }
        let oldest = self
            .contexts
            .sessions
            .values()
            .filter(|s| s.applet_id != applet_id)
            .filter_map(|s| s.suspended_at_ms.map(|at| (at, s.applet_id.clone())))
            .min();
        if let Some((_, id)) = oldest {
            self.retire_for_resume(&id);
        }
    }

    fn stop_media(&mut self, applet: &str) {
        self.media.retain(|&id, owner| {
            if owner != applet { return true; }
            self.out.push(ShellCommand::CancelMedia { save_id: id });
            false
        });
    }

    /// Destroys the applet's views. Documents receive `retired` first. Its queued servelet
    /// requests are skipped, and a servelet no other open applet uses stops.
    pub fn retire_session(&mut self, applet_id: &str) {
        self.web_feeds.retain(|_, b| b.applet != applet_id);
        self.renderers.retire_applet(applet_id);
        self.stop_media(applet_id);
        self.transfers.remove(applet_id);
        self.cancel_outbound(applet_id, None);
        let Some(session) = self.contexts.sessions.remove(applet_id) else { return };
        crate::servelets::drop_applet(applet_id);
        self.forget_dirty(applet_id, None);
        if debug_log::on(applet_id) {
            debug_log::host(applet_id, "applet.close", json!({}));
        }
        let views = self.documents.retire_applet(&session.applet_id);
        for (view, document_id) in &views {
            let message = HostMessage::Event { document_id: document_id.clone(), name: "retired".into(), data: json!({}) };
            self.post(view, &message);
        }
        if session.revealed.is_some() {
            self.out.push(ShellCommand::CoverContext { applet_id: Some(session.applet_id.clone()) });
        }
        let mut roles = vec![Role::Foreground];
        roles.extend(session.contexts.keys().map(|id| Role::Context(id.clone())));
        for role in roles {
            self.out.push(ShellCommand::DestroyView { view: ViewRef { applet_id: session.applet_id.clone(), role } });
        }
    }

    /// Retires the live applet and keeps what recreating it needs, in memory and on disk. Its
    /// window recreates it when it resumes.
    fn retire_for_resume(&mut self, applet_id: &str) {
        let Some(session) = self.session(applet_id) else { return };
        let resume = Self::resume_of(session);
        self.save_resume(applet_id, &resume);
        self.contexts.resumes.insert(applet_id.into(), resume);
        self.retire_session(applet_id);
    }

    /// Measured on the wall clock, which keeps counting while the phone sleeps; the monotonic
    /// clock stops then. A clock set back counts as no time passed.
    ///
    /// An applet that holds a page stays, however long it is suspended: the page does work of its
    /// own, such as playing music, which recreating it would stop. It keeps its WebViews and
    /// servelets until the applet releases the hold, the system asks for memory (`trim_memory`)
    /// or a fourth applet starts (`LIVE_APPLETS_MAX`). The debug log says so once per suspension,
    /// with `applet.kept`.
    ///
    /// One the system asked to retire at `TRIM_MEMORY_COMPLETE` retires after
    /// `TRIM_COMPLETE_RETIRE_MS` suspended, as `trim_memory` says, hold or not.
    fn retire_if_long_suspended(&mut self, applet_id: &str) {
        let Some(session) = self.session_mut(applet_id) else { return };
        let suspended_for = session.suspended_at_ms.map(|at| now_ms().saturating_sub(at));
        if session.trim_retire && suspended_for.is_some_and(|ms| ms >= TRIM_COMPLETE_RETIRE_MS) {
            self.retire_for_resume(applet_id);
            return;
        }
        let limit = Self::retire_limit(session);
        let Some(suspended_ms) = session.suspended_at_ms.map(|at| now_ms().saturating_sub(at)).filter(|ms| *ms >= limit) else {
            return;
        };
        let Some(holding) = session.contexts.iter().find(|(_, context)| context.hold.is_some()).map(|(id, _)| id.clone()) else {
            self.retire_for_resume(applet_id);
            return;
        };
        if !session.kept_logged && debug_log::on(applet_id) {
            session.kept_logged = true;
            debug_log::host(applet_id, "applet.kept", json!({ "context": holding, "suspendedMs": suspended_ms }));
        }
    }

    /// How long the applet may stay suspended. `revealed` does not change while suspended, so
    /// this is the state the user left in.
    fn retire_limit(session: &Session) -> u64 {
        if session.revealed.is_some() { REVEALED_RETIRE_MS } else { SUSPEND_RETIRE_MS }
    }

    /// Frees memory in steps, each from a level up: (1) the shell drops its caches at every level
    /// from `RUNNING_LOW` but `UI_HIDDEN`; (2) at `RUNNING_CRITICAL` the idle covered pages the user
    /// never saw are discarded, or when there is none the one seen longest ago (`discard_first`),
    /// and from `MODERATE` every idle covered page is, in that order (`discard_idle`); the page of
    /// the tab the user left last stays while its applet is in front; (3) from `MODERATE`, every suspended applet but the last used
    /// retires to its resume target; (4) at `COMPLETE` the last used one does too, if it is
    /// suspended, once it has been suspended for `TRIM_COMPLETE_RETIRE_MS`: before that a wake
    /// retires it then, if it is still suspended. The last used applet is the resumed one, else the
    /// one suspended last. A resumed applet never retires. At `RUNNING_LOW` and `RUNNING_CRITICAL`,
    /// which come while the app runs, no waiting context starts for `EAGER_TRIM_PAUSE_MS`; the
    /// higher levels come in the background and pause nothing, so a return starts on time.
    pub(crate) fn trim_memory(&mut self, level: u32) {
        if level < TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_UI_HIDDEN {
            return;
        }
        let live: Vec<String> = self.contexts.sessions.keys().cloned().collect();
        // A page started now would add to the pressure; the ones due start once it has passed.
        if matches!(level, TRIM_MEMORY_RUNNING_LOW | TRIM_MEMORY_RUNNING_CRITICAL) {
            let pause_ms = crate::activity::EAGER_TRIM_PAUSE_MS;
            self.eager_paused_until_ms = mono_ms() + pause_ms;
            self.eager_pause_level = level;
            self.eager_skips_logged.clear();
            for applet_id in live.iter().filter(|id| debug_log::on(id)) {
                debug_log::host(applet_id, "context.startsPaused", json!({ "level": level, "ms": pause_ms, "until": now_ms() + pause_ms }));
            }
        }
        self.out.push(ShellCommand::TrimCaches);
        let discarded = match level {
            TRIM_MEMORY_RUNNING_CRITICAL => self.discard_first(mono_ms()),
            level if level >= TRIM_MEMORY_MODERATE => self.discard_idle(mono_ms()),
            _ => 0,
        };
        let mut retired = 0;
        if level >= TRIM_MEMORY_MODERATE {
            let sessions = &self.contexts.sessions;
            let resumed = self.contexts.resumed_window.clone().filter(|id| sessions.get(id).is_some_and(|s| s.suspended_at_ms.is_none()));
            let suspended = || sessions.values().filter(|s| s.suspended_at_ms.is_some());
            let last_used = resumed.or_else(|| suspended().max_by_key(|s| s.suspended_at_ms).map(|s| s.applet_id.clone()));
            let now = now_ms();
            let mut later = None;
            let mut retiring = Vec::new();
            for session in suspended() {
                let suspended_for = session.suspended_at_ms.map_or(0, |at| now.saturating_sub(at));
                let last = last_used.as_deref() == Some(session.applet_id.as_str());
                if !last || level >= TRIM_MEMORY_COMPLETE && suspended_for >= TRIM_COMPLETE_RETIRE_MS {
                    retiring.push(session.applet_id.clone());
                } else if level >= TRIM_MEMORY_COMPLETE {
                    later = Some((session.applet_id.clone(), TRIM_COMPLETE_RETIRE_MS - suspended_for));
                }
            }
            for applet_id in retiring {
                self.retire_for_resume(&applet_id);
                retired += 1;
            }
            if let Some((applet_id, delay_ms)) = later
                && let Some(session) = self.session_mut(&applet_id)
            {
                session.trim_retire = true;
                // The shell's clock stops while no window is in front; this wake retires the applet on time.
                self.out.push(ShellCommand::Wake { delay_ms });
            }
        }
        for applet_id in live.iter().filter(|id| debug_log::on(id)) {
            debug_log::host(applet_id, "memory.trim", json!({ "level": level, "discarded": discarded, "retired": retired }));
        }
    }

    fn menu(&mut self, applet_id: &str, action: MenuAction) {
        let Some(session) = self.session(applet_id) else { return };
        let (revision, revealed) = (session.revision, session.revealed.clone());
        match action {
            // "Open Moksha" leaves the applet as it is.
            MenuAction::Home => self.out.push(ShellCommand::OpenManager),
            // An applet whose window is in the background (separate sign-in turned on from the
            // manager) starts fresh when its window resumes, so it never runs unsuspended unseen.
            MenuAction::Reload => {
                self.retire_session(applet_id);
                self.forget_resume(applet_id);
                if self.contexts.resumed_window.as_deref() == Some(applet_id) {
                    self.activate(applet_id, None, None);
                }
            }
            // The foreground pins its active context when `id` is null.
            MenuAction::ViewWebsite => self.foreground_event(applet_id, "user.viewWebsite", json!({ "id": revealed })),
            MenuAction::Info => {
                let Some((_, manifest)) = self.active_manifest(applet_id) else { return };
                let message = format!("{applet_id}, revision {revision}\nWebsites: {}", manifest.origins.join(", "));
                let title = manifest.name.clone();
                self.out.push(ShellCommand::ShowInfo { applet_id: Some(applet_id.into()), title, message });
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Reveal and Back

    /// The page loads its images again before the shell shows it; the context it replaces is
    /// covered and light again.
    pub fn reveal(&mut self, context_id: &str, view: ViewRef, title: &str) {
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else { return };
        if session.revealed.as_deref() == Some(context_id) {
            return;
        }
        let applet_id = session.applet_id.clone();
        let previous = session.revealed.replace(context_id.into());
        let now = mono_ms();
        session.mark_shown(context_id, now);
        if let Some(previous) = &previous {
            session.mark_shown(previous, now);
        }
        if previous.is_some() {
            self.out.push(ShellCommand::CoverContext { applet_id: Some(applet_id.clone()) });
        }
        self.set_light(&applet_id, context_id, false);
        self.out.push(ShellCommand::RevealContext { view, title: title.into() });
        if let Some(previous) = previous {
            self.set_light(&applet_id, &previous, true);
        }
    }

    pub fn cover(&mut self, applet_id: &str) {
        let Some(session) = self.session_mut(applet_id) else { return };
        if let Some(previous) = session.revealed.take() {
            session.mark_shown(&previous, mono_ms());
            let applet_id = session.applet_id.clone();
            self.out.push(ShellCommand::CoverContext { applet_id: Some(applet_id.clone()) });
            self.set_light(&applet_id, &previous, true);
        }
    }

    /// Done on the website bar. The foreground decides the presentation; without one, cover.
    fn website_done(&mut self, applet_id: &str) {
        let Some(view) = self.foreground_view(applet_id) else { return };
        if self.documents.current(&view).is_none() {
            return self.cover(applet_id);
        }
        let revealed = self.session(applet_id).and_then(|s| s.revealed.clone());
        self.foreground_event(applet_id, "user.done", json!({ "id": revealed }));
    }

    /// Back in a window. The manager's, and an applet window's without its live applet, moves
    /// the window's task back.
    fn back(&mut self, applet_id: Option<String>, now: u64) {
        let applet_id = match applet_id {
            Some(id) if self.is_live(&id) => id,
            window => return self.out.push(ShellCommand::MoveTaskToBack { applet_id: window }),
        };
        if self.session(&applet_id).is_some_and(|s| s.back.is_some()) {
            return; // A second Back while the foreground decides is ignored.
        }
        let Some(view) = self.foreground_view(&applet_id) else { return };
        let Some(document_id) = self.documents.current(&view).map(|d| d.id.clone()) else {
            return self.back_fallback(&applet_id, true);
        };
        let delay_ms = self.limits.back_answer_ms;
        if let Some(session) = self.session_mut(&applet_id) {
            session.back = Some(BackSlot { document_id, deadline_ms: now + delay_ms });
        }
        self.event(&view, "back", json!({}));
        self.out.push(ShellCommand::Wake { delay_ms });
    }

    pub fn back_answered(&mut self, applet_id: &str, document_id: &str, handled: bool) {
        let Some(session) = self.session_mut(applet_id) else { return };
        if session.back.as_ref().is_some_and(|slot| slot.document_id == document_id) {
            session.back = None;
            if !handled {
                self.back_fallback(applet_id, false);
            }
        }
    }

    /// Back the foreground did not take: a step back in the revealed context's history, else Home.
    /// A Back the foreground could not answer (`unanswered`) steps back in the first context, in
    /// manifest order, that has history when none is revealed, so a stalled screen does not leave
    /// the applet. The shell reports `HistoryUnmoved` when the step does nothing, and Home follows.
    fn back_fallback(&mut self, applet_id: &str, unanswered: bool) {
        let Some(session) = self.session(applet_id) else { return };
        let candidates: Vec<String> = match (&session.revealed, unanswered) {
            (Some(id), _) => vec![id.clone()],
            (None, true) => self.active_manifest(applet_id).map(|(_, m)| m.contexts.iter().map(|c| c.id.clone()).collect()).unwrap_or_default(),
            (None, false) => Vec::new(),
        };
        // A discarded page keeps its history but has no view to step back in.
        let target = candidates.into_iter().find(|id| session.contexts.get(id).is_some_and(|c| c.started() && c.can_go_back));
        let Some((id, view)) = target.and_then(|id| self.context_view(applet_id, &id).map(|view| (id, view))) else {
            return self.leave_on_back(applet_id);
        };
        if let Some(session) = self.session_mut(applet_id) {
            session.back_history = Some(id);
        }
        self.begin_load(&view, mono_ms());
        self.out.push(ShellCommand::HistoryGo { view, delta: -1 });
    }

    /// A history step did not move the context. A Back that fell through to it leaves the applet.
    fn history_unmoved(&mut self, view: &ViewRef) {
        let Role::Context(id) = &view.role else { return };
        self.end_load(view);
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else { return };
        if session.back_history.as_ref() == Some(id) {
            session.back_history = None;
            self.leave_on_back(&view.applet_id);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Context documents

    /// A new document committed in a context. Its hello may already have arrived: a bound
    /// document not started yet is this one when it is on the same origin, since its URL may have
    /// changed through the history API before the hello. Otherwise the document waits for its hello
    /// under a reserved generation.
    fn document_started(&mut self, view: ViewRef, url: String, now: u64) {
        let Role::Context(id) = &view.role else { return };
        if !self.is_live(&view.applet_id) {
            return;
        }
        // The old page's dialog went with it.
        self.end_dialog(&view.applet_id, id, None, now);
        let origin = |u: &str| url::Url::parse(u).map(|u| u.origin().ascii_serialization()).ok();
        match self.documents.current_mut(&view) {
            Some(document) if !document.started && origin(&document.url).is_some_and(|o| Some(o) == origin(&url)) => {
                document.started = true;
            }
            _ => {
                self.documents.reserve_generation(&view);
                if let Some(context) = self.context_mut(&view.applet_id, id) {
                    context.navigating_since = Some(now);
                    context.has_data = false;
                }
            }
        }
        self.foreground_event(&view.applet_id, "context.started", json!({ "id": id, "url": url }));
        self.context_committed(&view.applet_id, id, now);
    }

    /// A committed navigation. A cross-document one that has not bound yet retires the previous
    /// document and is stamped with the generation reserved for its document.
    fn context_navigated(&mut self, view: ViewRef, reported: ContextView, same_document: bool, reload: bool) {
        let Role::Context(id) = &view.role else { return };
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else { return };
        if session.back_history.as_ref() == Some(id) {
            session.back_history = None; // The Back step moved.
        }
        let Some(context) = self.context_mut(&view.applet_id, id) else { return };
        let waiting = context.navigating_since.is_some();
        let moved = crate::store::without_fragment(&context.url) != crate::store::without_fragment(&reported.url);
        context.url = reported.url.clone();
        context.index = reported.index;
        context.size = reported.size;
        context.can_go_back = reported.can_go_back;
        context.can_go_forward = reported.can_go_forward;
        if moved {
            self.ask_store_again(&view.applet_id, id);
        }
        if waiting && !same_document {
            self.retire_document(&view);
        }
        if same_document {
            self.end_load(&view); // The page moved inside its document: nothing more loads.
        }
        let generation = match self.documents.current(&view) {
            Some(document) if !waiting => document.generation,
            _ => self.documents.next_generation(&view),
        };
        if debug_log::on(&view.applet_id) {
            let (origin, path) = debug_log::origin_and_path(&view.applet_id, &reported.url);
            let data = json!({ "id": id, "origin": origin, "path": path, "sameDocument": same_document, "reload": reload });
            debug_log::host(&view.applet_id, "context.navigated", data);
        }
        self.foreground_event(
            &view.applet_id,
            "context.navigated",
            json!({
                "id": id, "url": reported.url, "generation": generation,
                "index": reported.index, "size": reported.size,
                "canGoBack": reported.can_go_back, "canGoForward": reported.can_go_forward,
                "sameDocument": same_document, "reload": reload,
            }),
        );
    }

    fn can_restore_renderer(&self, app: &str, id: &str, user_reload: bool) -> bool {
        let Some(session) = self.session(app).filter(|s| s.discard) else { return false };
        let Some(context) = session.contexts.get(id) else { return false };
        // A user reload can replace a shared renderer. Reopen its web pages without
        // extending the bridge origins. Automatic recovery still requires a declared origin.
        if user_reload {
            return url::Url::parse(&context.url).is_ok_and(|u| matches!(u.scheme(), "http" | "https"));
        }
        let origin = applets::origin_of(&context.url);
        origin.is_some_and(|origin| self.applets.current(app).is_some_and(|(_, m)|
            m.origins.iter().any(|url| applets::origin_of(url).as_ref() == Some(&origin))))
    }

    /// Only the shell can establish a hang. Never interrupt a visible website.
    fn renderer_unresponsive(&mut self, view: ViewRef, reload_only: bool) -> bool {
        let Role::Context(id) = &view.role else { return false };
        let Some(session) = self.session(&view.applet_id) else { return false };
        if !session.contexts.get(id).is_some_and(ContextView::started)
            || session.suspended_at_ms.is_some() || session.dialogs.contains_key(id) {
            return false;
        }
        if debug_log::on(&view.applet_id) {
            debug_log::host(&view.applet_id, "renderer.unresponsive", json!({ "view": view.role }));
        }
        if reload_only || !session.discard || session.revealed.as_ref() == Some(id) {
            let recoverable = self.can_restore_renderer(&view.applet_id, id, true);
            self.out.push(ShellCommand::ShowRendererReload { view, recoverable });
            return false;
        }
        self.out.push(ShellCommand::TerminateRenderer { view });
        true
    }

    fn renderer_probed(&mut self, view: ViewRef, token: u64, responsive: Option<bool>, reload_only: bool, now: u64) {
        let Role::Context(id) = &view.role else { return };
        let Some(context) = self.context_mut(&view.applet_id, id) else { return };
        if context.restart_probe != Some(token) { return; }
        context.restart_probe = None;
        // A cancelled probe never requested a reload or renderer recovery.
        if responsive.is_none() { context.restart_after_ms = 0; }
        if !self.documents.has_op(token) { return; }
        let active = self.session(&view.applet_id).is_some_and(|s|
            s.suspended_at_ms.is_none() && !s.dialogs.contains_key(id) && s.contexts.get(id).is_some_and(ContextView::started));
        let answer = match responsive.filter(|_| active) {
            Some(true) => {
                self.begin_load(&view, now);
                self.out.push(ShellCommand::Reload { view: view.clone() });
                json!({ "ok": true, "restarted": false })
            }
            Some(false) if self.renderer_unresponsive(view.clone(), reload_only) => {
                json!({ "ok": true, "restarted": true })
            }
            _ => json!({ "ok": false, "reason": "unavailable" }),
        };
        self.finish_op(token, Some(&view.applet_id), Ok(answer));
    }

    /// A confirmed reload can also replace a revealed sibling in a suspended window.
    fn renderer_gone(&mut self, view: &ViewRef, reload_requested: bool, shared_reload: bool, now: u64) {
        if !self.is_live(&view.applet_id) {
            return;
        }
        if let Role::Context(id) = &view.role {
            let app = &view.applet_id;
            if self.can_restore_renderer(app, id, reload_requested || shared_reload) && let Some(s) = self.session_mut(app)
                && (reload_requested || s.revealed.as_ref() != Some(id)
                    || (shared_reload && s.suspended_at_ms.is_some())) {
                s.renderer_losses.retain(|at| now.saturating_sub(*at) < 60_000);
                // A shared renderer reports one loss per WebView.
                if s.renderer_losses.last().is_none_or(|at| now.saturating_sub(*at) >= 1_000) {
                    s.renderer_losses.push(now);
                }
                if s.renderer_losses.len() < 3 {
                    let revealed = s.revealed.as_ref() == Some(id);
                    let needed = revealed || s.active.as_ref() == Some(id) || s.subscriptions.keys().any(|(c, _)| c == id);
                    s.held.retain(|(c, _), _| c != id);
                    for ((context, _), watch) in &mut s.subscriptions {
                        if context == id {
                            watch.epoch += 1;
                            watch.window = watch.window.as_ref().map(|_| Default::default());
                            watch.cursor.invalidate();
                            watch.delivery = Default::default();
                        }
                    }
                    self.discard_context(app, id);
                    if let Some(c) = self.context_mut(app, id) {
                        if reload_requested { c.restart_after_ms = now + ContextView::RESTART_INTERVAL_MS; }
                        c.last_view = None;
                        c.navigating_since = None;
                        c.can_go_back = false;
                        c.can_go_forward = false;
                        c.index = 0;
                        c.size = 1;
                    }
                    if needed { self.start_context(app, id, now); }
                    if revealed { self.replay_reveal(app); }
                    return;
                }
            }
        }
        let entry = self.applets.entry(&view.applet_id);
        self.retire_for_resume(&view.applet_id);
        self.out.push(ShellCommand::ShowStatus {
            applet_id: Some(view.applet_id.clone()),
            kind: StatusKind::RendererLost,
            applet: entry.map(Box::new),
            details: "The pages stopped. Reload opens the applet again where it was.".into(),
        });
    }

    /// Retires a context's or the foreground's document: it receives `retired`, and its page calls
    /// are dropped. Each open call of a retired context document fails with `CONTEXT_REPLACED` and
    /// how far it got. Calls a retired foreground document asked for are only forgotten.
    pub fn retire_document(&mut self, view: &ViewRef) {
        if view.role == Role::Foreground { self.stop_media(&view.applet_id); }
        if view.role == Role::Foreground { self.transfers.remove(&view.applet_id); }
        if view.role == Role::Foreground { self.cancel_outbound(&view.applet_id, None); }
        if let Some(document) = self.documents.current(view) {
            self.web_lost(view, document.generation);
        }
        let Some(document_id) = self.documents.retire(view) else { return };
        if view.role == Role::Foreground { self.drop_feeds(&document_id); }
        self.renderers.retire(&crate::endpoints::Endpoint::Document(document_id.clone()));
        let message = HostMessage::Event { document_id: document_id.clone(), name: "retired".into(), data: json!({}) };
        self.post(view, &message);
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else { return };
        session.take_calls(|c| c.foreground_document == document_id);
        let calls = session.take_calls(|c| c.context_document == document_id);
        for (_, handle) in calls {
            self.fail_call(&view.applet_id, &handle, ErrorBody::new(ErrorCode::ContextReplaced, "The page changed before the call finished"));
        }
    }

    /// Answers the foreground request behind a page call, if the document that asked is still current.
    pub fn answer_call(&mut self, applet_id: &str, handle: &CallHandle, outcome: Result<Value, ErrorBody>) {
        if debug_log::on(applet_id) {
            let mut data = json!({ "context": handle.context_id, "op": handle.op, "ms": mono_ms().saturating_sub(handle.started_ms) });
            if let Err(error) = &outcome {
                data["code"] = json!(error.code);
            }
            debug_log::host(applet_id, "page.result", data);
        }
        if let Some(watch) = &handle.watch {
            return self.watch_call_done(applet_id, handle, watch, outcome);
        }
        let Some(view) = self.foreground_view(applet_id) else { return };
        if self.documents.is_current(&view, &handle.foreground_document) {
            self.respond(&view, &handle.foreground_document, handle.request_id, outcome);
        }
    }

    /// Ends a page call the context did not answer, with how far it got as the error's `details`.
    pub fn fail_call(&mut self, applet_id: &str, handle: &CallHandle, error: ErrorBody) {
        let error = error.with_details(handle.details());
        self.answer_call(applet_id, handle, Err(error));
    }

    // -----------------------------------------------------------------------------------------
    // Pending operations and deadlines

    pub fn finish_op(&mut self, op_id: u64, applet_id: Option<&str>, outcome: Result<Value, ErrorBody>) {
        if let Some(op) = self.documents.finish_op(op_id, applet_id) {
            self.respond(&op.view, &op.document_id, op.request_id, outcome);
        }
    }

    pub fn submit_storage(&mut self, op_id: u64, applet_id: &str, operation: StorageOperation) {
        let job = StorageJob { job_id: op_id, applet_id: applet_id.into(), operation };
        if !storage_worker::submit(job) {
            self.finish_op(op_id, None, Err(ErrorBody::new(ErrorCode::StorageFailure, "Storage is busy or unavailable")));
        }
    }

    fn storage_completed(&mut self, payload: &str) -> Result<(), String> {
        let completion: StorageCompletion = serde_json::from_str(payload).map_err(|e| e.to_string())?;
        let outcome = match (completion.result, completion.error) {
            (Some(result), None) => Ok(result),
            (_, error) => Err(error.unwrap_or_else(|| ErrorBody::new(ErrorCode::StorageFailure, "Empty storage result"))),
        };
        if let Some(deletion) = self.deletions.remove(&completion.job_id) {
            self.deletion_completed(deletion, outcome.map(|_| ()).map_err(|e| e.message));
            return Ok(());
        }
        if let Some(session) = self.contexts.sessions.get_mut(&completion.applet_id)
            && let Some(id) = session.pending_grants.remove(&completion.job_id)
            && outcome.as_ref().is_ok_and(|result| result["execute"] == true)
            && let Some(op) = self.documents.op(completion.job_id)
            && op.view.applet_id == completion.applet_id
            && self.documents.is_current(&op.view, &op.document_id)
        {
            session.grants.insert(id, op.document_id.clone());
        }
        let namespace_revision = outcome.as_ref().ok().and_then(|r| r.get("namespaceRevision").cloned());
        self.finish_op(completion.job_id, Some(&completion.applet_id), outcome);
        if self.is_live(&completion.applet_id) && !completion.changed.is_empty() {
            self.foreground_event(&completion.applet_id, "storage.changed", json!({ "changes": completion.changed, "namespaceRevision": namespace_revision }));
        }
        Ok(())
    }

    fn tick(&mut self, now: u64) {
        self.web_tick(now);
        self.transfers.retain(|_, file| file.token.is_some() || file.expires > now);
        for op in self.documents.expired_ops(now) {
            if debug_log::on(&op.view.applet_id) {
                debug_log::host(&op.view.applet_id, "request.deadline", json!({ "view": op.view.role, "ms": now.saturating_sub(op.started_ms) }));
            }
            let error = ErrorBody::new(ErrorCode::Deadline, "The request took too long");
            self.respond(&op.view, &op.document_id, op.request_id, Err(error));
        }
        let live: Vec<String> = self.contexts.sessions.keys().cloned().collect();
        for applet_id in live {
            self.tick_session(&applet_id, now);
        }
    }

    /// One live applet's deadlines: its page calls, its Back slot, its
    /// unbound documents and its suspension. A call whose context has a dialog open waits.
    fn tick_session(&mut self, applet_id: &str, now: u64) {
        let Some(session) = self.session_mut(applet_id) else { return };
        if session.suspended_at_ms.is_none() {
            let overdue: Vec<_> = session.subscriptions.iter_mut().filter_map(|(key, sub)| {
                let recovery = sub.delivery.expire(now)?;
                sub.cursor.invalidate();
                sub.epoch += 1;
                sub.window = sub.window.as_ref().map(|_| Default::default());
                Some((key.clone(), recovery))
            }).collect();
            for ((context, stream), recovery) in overdue {
                match recovery {
                    crate::projection::Recovery::Refresh => self.store_resync(applet_id, &context, &stream, now),
                    crate::projection::Recovery::Stale => {
                        let error = ErrorBody::new(ErrorCode::Deadline, "Updates stopped. Refresh to try again.");
                        self.host_emit(applet_id, &context, &stream, EmitKind::Status,
                            json!({ "status": "error", "error": error }), json!({ "deliveryFailed": true }));
                    }
                }
            }
        }
        let Some(session) = self.session_mut(applet_id) else { return };
        let waiting: Vec<String> = session.dialogs.keys().cloned().collect();
        let expired = session.take_calls(|c| c.deadline_ms <= now && !waiting.contains(&c.context_id));
        for (_, handle) in expired {
            self.fail_call(applet_id, &handle, ErrorBody::new(ErrorCode::Deadline, "The page did not answer the call in time"));
        }
        let Some(session) = self.session_mut(applet_id) else { return };
        if session.back.as_ref().is_some_and(|slot| slot.deadline_ms <= now) {
            session.back = None;
            return self.back_fallback(applet_id, true);
        }
        self.expire_unbound_documents(applet_id, now);
        self.retire_if_long_suspended(applet_id);
    }

    /// A context page on a declared origin that committed and never said hello within
    /// `documentReadyMs` is reported gone. Undeclared origins never bind, and are left alone.
    fn expire_unbound_documents(&mut self, applet_id: &str, now: u64) {
        let ready_ms = self.limits.document_ready_ms;
        let Some(origins) = self.active_manifest(applet_id).map(|(_, m)| m.origins.clone()) else { return };
        let Some(session) = self.session_mut(applet_id) else { return };
        let mut gone = Vec::new();
        for (id, context) in session.contexts.iter_mut() {
            let late = context.navigating_since.is_some_and(|since| now.saturating_sub(since) >= ready_ms);
            if late {
                context.navigating_since = None;
                let declared = url::Url::parse(&context.url).is_ok_and(|u| origins.contains(&u.origin().ascii_serialization()));
                if declared {
                    gone.push(id.clone());
                }
            }
        }
        for id in gone {
            if debug_log::on(applet_id) {
                debug_log::host(applet_id, "context.gone", json!({ "id": id, "code": ErrorCode::NotReady }));
            }
            self.foreground_event(applet_id, "context.gone", json!({ "id": id, "code": ErrorCode::NotReady, "message": "The page did not load in time" }));
        }
    }

    // -----------------------------------------------------------------------------------------
    // Imports

    /// After an install: a live applet restarts on the new revision, now when its window is
    /// on screen and otherwise when it resumes; the previous revision's files go, and an
    /// incompatible import explains itself once, in the applet's window when it is on screen.
    /// `restart` restarts the applet even though it was retired first.
    pub fn after_install(&mut self, applet_id: &str, previous: Option<u64>, restart: bool) {
        let incompatible = self.applets.entry(applet_id).filter(|e| e.status == AppletStatus::Incompatible);
        let on_screen = self.contexts.resumed_window.as_deref() == Some(applet_id);
        if restart || self.is_live(applet_id) {
            self.retire_session(applet_id);
            self.forget_resume(applet_id);
            // An incompatible import cannot start; the notice below explains it, once.
            if incompatible.is_none() && on_screen {
                self.activate(applet_id, None, None);
            }
        }
        self.show_launcher();
        if let Some(previous) = previous {
            self.applets.remove_revision(applet_id, previous);
        }
        if let Some(entry) = incompatible {
            let details = match entry.direction {
                Some(Direction::Newer) => "Needs a newer version of Moksha",
                _ => "Needs update",
            };
            let window = on_screen.then(|| applet_id.to_string());
            self.out.push(ShellCommand::ShowStatus { applet_id: window, kind: StatusKind::ImportReceived, details: details.into(), applet: Some(Box::new(entry)) });
        }
    }
}

/// The status sheet's text for an applet that cannot start: each mismatch, then what to do.
fn incompatible_details(entry: &LauncherEntry) -> String {
    let lines: Vec<String> = entry.mismatches.iter().map(|m| format!("{}: applet {}, Moksha {}", m.field, m.applet, m.host)).collect();
    let advice = match entry.direction {
        Some(Direction::Newer) => "Update Moksha to open this applet.",
        _ => "Update the applet to the current SDK, then run: node node_modules/@moksha/cli/bin/moksha.mjs applet build <dir> && node node_modules/@moksha/cli/bin/moksha.mjs applet dev install <dir> --device <serial> --application computer.nirvana.moksha.dev",
    };
    format!("{}\n{advice}", lines.join("\n"))
}
