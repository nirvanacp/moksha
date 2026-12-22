//! Document messages: handshake, role authorization and method dispatch.
use crate::{
    contexts::{CallHandle, ContextView, InputBudget, TurnValue, CALL_INPUTS_MAX, PACED_OPS},
    debug_log,
    documents::PendingOp,
    host::Host,
    servelets,
    services::{self, Route, ServiceCall},
};
use moksha_contracts::*;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json, value::RawValue};
use std::collections::BTreeMap;

const FOREGROUND_METHODS: [&str; 35] = [
    "runtime.request",
    "ui.ready",
    "storage.get",
    "storage.list",
    "storage.commit",
    "action.record",
    "services.request",
    "notifications.post",
    "context.navigate",
    "context.back",
    "context.forward",
    "context.reload",
    "context.reveal",
    "context.cover",
    "session.save",
    "back.handled",
    "back.leave",
    "page.call",
    "page.cancel",
    "watch.range",
    "watch.ack",
    "watch.subscribe",
    "watch.unsubscribe",
    "store.forget",
    "context.grant",
    "context.idle",
    "context.hold",
    "context.active",
    "files.pick",
    "files.release",
    "downloads.save",
    "share.open",
    "links.openExternal",
    "notifications.enable",
    "debug.log",
];
const CONTEXT_METHODS: [&str; 7] = ["page.result", "page.progress", "page.emit", "page.input", "page.files", "page.share", "debug.log"];
/// Events in one `page.input`.
const INPUT_EVENTS_MAX: usize = 64;
/// Characters of `text` in one `page.input`, all its text events together. The shell types each
/// character as key events on the UI thread, so a long text would freeze it. Mirrors
/// `Input.TEXT_MAX` in the shell.
const INPUT_TEXT_MAX: usize = 2000;
const LIST_LIMIT: usize = 100;

/// What a call produced: an answer now, or one sent later (or already sent) by the call itself.
enum Outcome {
    Now(Result<Value, ErrorBody>),
    Later,
}

fn error(code: ErrorCode, message: impl Into<String>) -> Outcome {
    Outcome::Now(Err(ErrorBody::new(code, message)))
}

fn ok() -> Outcome {
    Outcome::Now(Ok(json!({})))
}

/// A context's `page.emit` request, read with its `data` left as the page wrote it: the host
/// measures and forwards those bytes without building a value from them.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct EmitRequest<'a> {
    #[serde(rename = "type")]
    kind: String,
    #[serde(default)]
    document_id: Option<String>,
    request_id: u64,
    method: String,
    #[serde(borrow)]
    params: EmitParams<'a>,
}

/// The parameters of `Call::PageEmit`, with `data` raw.
#[derive(Deserialize)]
struct EmitParams<'a> {
    incarnation: Option<u64>,
    stream: String,
    kind: EmitKind,
    seq: u64,
    view: Value,
    url: String,
    #[serde(borrow)]
    data: &'a RawValue,
}

/// The `page.emit` event to the foreground, with the fields in the order a `Value` writes them.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct EmitEvent<'a> {
    #[serde(rename = "type")]
    kind: &'static str,
    document_id: &'a str,
    name: &'static str,
    data: EmitEventData<'a>,
}

#[derive(Serialize)]
struct EmitEventData<'a> {
    #[serde(skip_serializing_if = "Option::is_none")]
    incarnation: Option<u64>,
    context: &'a str,
    data: &'a RawValue,
    generation: u64,
    kind: EmitKind,
    seq: u64,
    stream: &'a str,
    url: &'a str,
    view: &'a Value,
}

/// The top-level fields of a JSON object, each left raw, or None for anything else.
fn fields(raw: &RawValue) -> Option<BTreeMap<String, &RawValue>> {
    serde_json::from_str(raw.get()).ok()
}

/// The length of a raw JSON array, or None for anything else.
fn array_len(raw: &RawValue) -> Option<usize> {
    serde_json::from_str::<Vec<&RawValue>>(raw.get()).ok().map(|items| items.len())
}

/// A snapshot that is ready and read nothing: a list without items, or a null value.
fn read_nothing(data: &BTreeMap<String, &RawValue>) -> bool {
    let ready = data.get("status").and_then(|s| serde_json::from_str::<String>(s.get()).ok()).is_some_and(|s| s == "ready");
    let empty = match data.get("order") {
        Some(order) => array_len(order) == Some(0),
        None => data.get("value").is_none_or(|v| v.get() == "null"),
    };
    ready && empty
}

/// What a snapshot says about the first page's eager turn: an `order` with rows or without, or
/// a single value, which counts only when it is neither null nor false.
fn snapshot_turn(data: &BTreeMap<String, &RawValue>) -> TurnValue {
    match data.get("order") {
        Some(order) if array_len(order).is_some_and(|n| n > 0) => TurnValue::Rows,
        Some(_) => TurnValue::NoRows,
        None if data.get("value").is_some_and(|v| !matches!(v.get(), "null" | "false")) => TurnValue::Value,
        None => TurnValue::Nothing,
    }
}

/// Records in a patch's `upsert`, an object or an array.
fn upsert_records(data: &BTreeMap<String, &RawValue>) -> usize {
    let Some(upsert) = data.get("upsert") else { return 0 };
    fields(upsert).map(|f| f.len()).or_else(|| array_len(upsert)).unwrap_or(0)
}

impl Host {
    pub fn document_message(&mut self, view: ViewRef, payload: &str, now: u64) {
        if !self.is_live(&view.applet_id) {
            return;
        }
        if payload.len() > self.limits.message_max_bytes {
            return self.refuse_too_large(&view, payload);
        }
        if matches!(view.role, Role::Context(_))
            && payload.contains("\"page.emit\"")
            && let Ok(request) = serde_json::from_str::<EmitRequest>(payload)
            && request.kind == "request"
            && request.method == "page.emit"
        {
            return self.emit_request(&view, request);
        }
        let Ok(message) = serde_json::from_str::<DocumentMessage>(payload) else { return };
        match message {
            DocumentMessage::Hello { protocol, url, client } => self.hello(view, protocol, url, client.discard),
            DocumentMessage::Request { document_id, request_id, method, params } => {
                let Some(current) = self.documents.current(&view).map(|d| d.id.clone()) else { return };
                // Every request of a bound document names it; one that does not is from a
                // retired document, or from a page script posting on its own.
                if document_id.is_none_or(|id| id != current) {
                    return;
                }
                if let Outcome::Now(result) = self.call(&view, &current, request_id, &method, params, now) {
                    self.respond(&view, &current, request_id, result);
                }
            }
        }
    }

    /// A `page.emit` read raw, checked as `call` checks any request.
    fn emit_request(&mut self, view: &ViewRef, request: EmitRequest) {
        let Some(current) = self.documents.current(view).map(|d| d.id.clone()) else { return };
        if request.document_id.is_none_or(|id| id != current) {
            return;
        }
        let outcome = match self.active_manifest(&view.applet_id) {
            Some(_) => self.page_emit(view, request.params, request.request_id, &current),
            None => error(ErrorCode::Retired, "The applet is not active"),
        };
        if let Outcome::Now(result) = outcome {
            self.respond(view, &current, request.request_id, result);
        }
    }

    /// Answers a request over the size limit with `MESSAGE_TOO_LARGE`, reading only its type and
    /// ids so the large parameters are never built. Anything else that large is dropped.
    fn refuse_too_large(&mut self, view: &ViewRef, payload: &str) {
        #[derive(serde::Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Envelope {
            #[serde(rename = "type")]
            kind: String,
            document_id: Option<String>,
            request_id: Option<u64>,
        }
        let Ok(Envelope { kind, document_id, request_id: Some(request_id) }) = serde_json::from_str::<Envelope>(payload) else { return };
        let Some(current) = self.documents.current(view).map(|d| d.id.clone()) else { return };
        if kind != "request" || document_id.is_none_or(|id| id != current) {
            return;
        }
        self.respond(view, &current, request_id, Err(ErrorBody::new(ErrorCode::MessageTooLarge, "The message is too large")));
    }

    /// Binds a new document. A context document takes the context's next generation and
    /// replaces the context's previous document.
    fn hello(&mut self, view: ViewRef, protocol: u32, url: String, discard: bool) {
        let Some((revision, manifest)) = self.active_manifest(&view.applet_id).map(|(r, m)| (r, m.clone())) else { return };
        let context_id = match &view.role {
            Role::Context(id) if manifest.contexts.iter().any(|c| &c.id == id) => Some(id.clone()),
            Role::Context(_) => return,
            Role::Foreground => None,
        };
        if protocol != compat::PROTOCOL {
            let message = format!("The page speaks protocol {protocol}; this version of Moksha speaks {}", compat::PROTOCOL);
            self.post(&view, &HostMessage::Refused { error: ErrorBody::new(ErrorCode::ProtocolMismatch, &message) });
            if let Some(id) = context_id {
                // Reported gone now, so the unbound-document deadline must not report it again.
                if let Some(context) = self.context_mut(&view.applet_id, &id) {
                    context.navigating_since = None;
                }
                self.foreground_event(&view.applet_id, "context.gone", json!({ "id": id, "code": ErrorCode::ProtocolMismatch, "message": message }));
            }
            return;
        }
        self.retire_document(&view);
        // When the document's DocumentStarted came first, it is waiting for this hello.
        let started = match &context_id {
            Some(id) => self.context_mut(&view.applet_id, id).and_then(|c| c.navigating_since.take()).is_some(),
            None => true,
        };
        self.end_load(&view);
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else { return };
        let saved = match (&context_id, session.restored) {
            (None, true) => {
                session.restored = false;
                session.saved.clone()
            }
            _ => None,
        };
        let document = self.documents.bind(&view, &url, context_id.is_some(), started);
        let document_generation = document.generation;
        let bound = HostMessage::Bound {
            clock_ms: crate::host::mono_ms(),
            features: HostFeatures { idle_rest: self.limits.activity, watch_ranges: crate::store::initialized() && !self.store_off, action_journal: crate::storage_worker::initialized(), ordered_watches: crate::store::initialized() && !self.store_off },
            protocol: compat::PROTOCOL,
            compat: HostCompat::default(),
            document_id: document.id.clone(),
            applet_id: view.applet_id.clone(),
            revision,
            role: if context_id.is_some() { DocumentRole::Context } else { DocumentRole::Foreground },
            context_id,
            generation: document.generation,
            manifest: Box::new(manifest),
            limits: Limits {
                debug_log: debug_log::on(&view.applet_id),
                context_restart: self.limits.context_restart && view.role == Role::Foreground && discard,
                ..self.limits.clone()
            },
            session: saved,
        };
        self.post(&view, &bound);
        match &view.role {
            // The client learns that the context's page agent now accepts calls.
            Role::Context(id) => {
                let data = json!({ "id": id, "generation": document_generation, "url": url });
                self.foreground_event(&view.applet_id, "context.bound", data);
                let now = crate::host::mono_ms();
                self.open_watches(&view.applet_id, id, now);
            }
            // A new foreground knows none of the old one's watches and calls; the pages drop them.
            Role::Foreground => {
                if let Some(session) = self.session_mut(&view.applet_id) {
                    session.subscriptions.clear();
                    session.held.clear();
                    session.active = None;
                    session.discard = discard;
                }
                self.forget_dirty(&view.applet_id, None);
                self.release_holds(&view.applet_id);
                self.reset_contexts(&view.applet_id);
            }
        }
        // An opened link started the applet; the foreground shows that context once bound, and
        // its routes decide between the applet's screen and the website.
        if view.role == Role::Foreground
            && let Some(id) = self.session_mut(&view.applet_id).and_then(|s| s.open_context.take())
        {
            self.foreground_event(&view.applet_id, "user.showContext", json!({ "id": id }));
        }
    }

    fn call(&mut self, view: &ViewRef, document_id: &str, request_id: u64, method: &str, params: Value, now: u64) -> Outcome {
        // Device checks can exercise optional methods before the host advertises them.
        let foreground = match method {
            "secrets.set" | "secrets.has" | "secrets.delete" => self.debuggable || self.limits.secrets,
            "outbound.confirmOrigin" | "outbound.request" | "outbound.cancel" => self.debuggable || self.limits.outbound,
            "browser.open" => self.debuggable || self.limits.browser,
            "files.begin" | "files.chunk" | "files.cancel" | "files.save" | "files.share" => self.debuggable || self.limits.file_transfer,
            "media.save" | "media.cancel" => self.debuggable || self.limits.media_save,
            "haptics.tick" => self.debuggable || self.limits.haptics,
            "context.restart" => self.limits.context_restart,
            "shell.setBars" => self.debuggable || self.limits.bars,
            _ => FOREGROUND_METHODS.contains(&method),
        };
        let context = CONTEXT_METHODS.contains(&method);
        if !foreground && !context {
            return error(ErrorCode::UnknownMethod, format!("Unknown method {method}"));
        }
        if matches!(method, "watch.subscribe" | "watch.unsubscribe" | "watch.range" | "watch.ack")
            && params["id"].as_str().is_some_and(|name| name.starts_with(crate::web_feeds::PREFIX)) {
            return error(ErrorCode::InvalidArgument, "Reserved watch name");
        }
        let allowed = if view.role == Role::Foreground { foreground } else { context };
        if !allowed {
            return error(ErrorCode::InvalidArgument, format!("{method} is not available to this document"));
        }
        if method == "runtime.request" {
            use crate::endpoints::{Endpoint, Policy};
            let (Some(raw), Some(started)) = (params["frame"].as_str(), params["startedAt"].as_u64()) else {
                return error(ErrorCode::InvalidArgument, "Expected a serialized renderer request");
            };
            let Some((_, manifest)) = self.active_manifest(&view.applet_id) else {
                return error(ErrorCode::Retired, "Applet retired");
            };
            let policy = Policy {
                applet: view.applet_id.clone(),
                contexts: manifest.contexts.iter().map(|c| c.id.clone()).collect(),
                starts: manifest.contexts.iter().map(|c| (c.id.clone(), c.start_url.clone())).collect(),
                origins: manifest.origins.clone(), rules: manifest.website_routes.clone(), feeds: manifest.feeds.clone(),
                routes: manifest.screens.clone().unwrap_or_else(|| vec!["home".into()]),
                capabilities: vec!["diagnostics".into()],
            };
            let key = Endpoint::Document(document_id.into());
            let response = self.renderers.bind(key.clone(), policy)
                .and_then(|()| self.web_request(&view.applet_id, document_id, raw, now.min(started)));
            return Outcome::Now(Ok(match response {
                Ok(frame) => Value::String(frame),
                Err(code) => Value::String(json!({"transportError":code}).to_string()),
            }));
        }
        let params = if params.is_null() { json!({}) } else { params };
        let call = match serde_json::from_value::<Call>(json!({ "method": method, "params": params })) {
            Ok(call) => call,
            Err(e) => return error(ErrorCode::InvalidArgument, format!("Invalid {method} parameters: {e}")),
        };
        let applet_id = view.applet_id.as_str();
        let Some(manifest) = self.active_manifest(applet_id).map(|(_, m)| m.clone()) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        let pending = |host: &Host| host.documents.pending_count(document_id) >= host.limits.pending_requests_max;
        let begin = |host: &mut Host| {
            let op = PendingOp {
                view: view.clone(),
                document_id: document_id.into(),
                request_id,
                deadline_ms: now + host.limits.rpc_deadline_ms,
                started_ms: now,
            };
            host.documents.begin_op(op)
        };
        match call {
            Call::SecretsSet { name, account, outbound, origin } => {
                let Some(p) = manifest.capabilities.outbound.iter().flatten().find(|p| p.id == outbound) else {
                    return error(ErrorCode::ConfigurationRequired, "Unknown provider");
                };
                let target = match (&p.origin, origin) {
                    (Some(fixed), None) => fixed.clone(),
                    (None, Some(s)) if crate::outbound::destination(&s, &manifest.origins) => s,
                    _ => return error(ErrorCode::InvalidArgument, "Invalid destination"),
                };
                if !crate::outbound::account(&account) || !p.headers.values().any(|v| v.contains(&format!("{{secret:{name}}}")))
                    || !manifest.capabilities.secrets.as_ref().is_some_and(|s| s.names.contains(&name))
                {
                    return error(ErrorCode::InvalidArgument, "Invalid secret binding");
                }
                self.user_action(view, document_id, request_id, None, UserAction::SetSecret {
                    applet: manifest.name, label: p.label.clone(), account, outbound, origin: target, name: Some(name),
                }, now)
            }
            Call::SecretsHas { name, account, outbound } | Call::SecretsDelete { name, account, outbound } => {
                let Some(p) = manifest.capabilities.outbound.iter().flatten().find(|p| p.id == outbound) else {
                    return error(ErrorCode::ConfigurationRequired, "Unknown provider");
                };
                if !crate::outbound::account(&account) || !manifest.capabilities.secrets.as_ref().is_some_and(|s| s.names.contains(&name)) {
                    return error(ErrorCode::InvalidArgument, "Invalid secret binding");
                }
                if pending(self) { return error(ErrorCode::QuotaExceeded, "Too many pending requests"); }
                let token = begin(self);
                self.out.push(ShellCommand::SecretInfo { applet_id: applet_id.into(), token, account, outbound, name,
                    origin: p.origin.clone(), delete: method == "secrets.delete" });
                Outcome::Later
            }
            Call::ConfirmOrigin { id, account, origin } => {
                let Some(p) = manifest.capabilities.outbound.iter().flatten().find(|p| p.id == id && p.user_origin == Some(true)) else {
                    return error(ErrorCode::ConfigurationRequired, "Unknown custom provider");
                };
                if !crate::outbound::account(&account) || !crate::outbound::destination(&origin, &manifest.origins) {
                    return error(ErrorCode::InvalidArgument, "Invalid destination");
                }
                self.user_action(view, document_id, request_id, None, UserAction::SetSecret {
                    applet: manifest.name, label: p.label.clone(), account, outbound: id, origin, name: None,
                }, now)
            }
            Call::OutboundRequest(request) => Outcome::Now(self.start_outbound(&manifest, request)),
            Call::OutboundCancel { request_id } => {
                if self.outbound.get(&request_id).is_some_and(|f| f.applet == applet_id) { self.cancel_request(request_id); }
                ok()
            }
            Call::BrowserOpen { url } => {
                let Ok(target) = url::Url::parse(&url) else { return error(ErrorCode::InvalidArgument, "Invalid browser URL") };
                let origin = target.origin().ascii_serialization();
                if manifest.origins.contains(&origin) || target.host_str().is_some_and(|s| s.ends_with('.')) {
                    return error(ErrorCode::InvalidArgument, "Expected an outside origin");
                }
                self.user_action(view, document_id, request_id, None, UserAction::BrowserOpen { url: target.into() }, now)
            }
            Call::FilesBegin { name, mime, size } => Outcome::Now(self.begin_transfer(applet_id, name, mime, size, now)),
            Call::FilesChunk { transfer_id, seq, data } => Outcome::Now(self.append_transfer(applet_id, transfer_id, seq, &data, now)),
            Call::FilesCancel { transfer_id } => {
                if self.transfers.get(applet_id).is_some_and(|file| file.id == transfer_id) { self.transfers.remove(applet_id); }
                ok()
            }
            Call::FilesSave { transfer_id } | Call::FilesShare { transfer_id } => {
                let Some(file) = self.transfers.get(applet_id).filter(|f| f.ready(transfer_id, now)) else {
                    return error(ErrorCode::FileUnavailable, "File incomplete or expired");
                };
                let action = UserAction::DeliverFile { path: file.path.to_string_lossy().into_owned(), mime: file.mime.clone(),
                    share: method == "files.share", remaining_ms: USER_ACTION_DEADLINE_MS };
                self.user_action(view, document_id, request_id, None, action, now)
            }
            Call::MediaSave { url, kind, name } => {
                let Ok(target) = url::Url::parse(&url) else { return error(ErrorCode::InvalidArgument, "Invalid media URL") };
                if !matches!(kind.as_str(), "image" | "video") || !target.username().is_empty() || target.password().is_some()
                    || target.scheme() != "https" || target.fragment().is_some() || name.len() > 512 {
                    return error(ErrorCode::InvalidArgument, "Invalid media parameters");
                }
                if !manifest.capabilities.media_save.as_ref().is_some_and(|m| m.origins.contains(&target.origin().ascii_serialization())) {
                    return error(ErrorCode::OriginNotDeclared, "Media origin not declared");
                }
                self.user_action(view, document_id, request_id, None, UserAction::SaveMedia { url: target.into(), media_kind: kind, name }, now)
            }
            Call::MediaCancel { save_id } => {
                if self.media.get(&save_id).is_some_and(|owner| owner == applet_id) {
                    self.out.push(ShellCommand::CancelMedia { save_id });
                }
                ok()
            }
            Call::HapticsTick { kind } => {
                if !matches!(kind.as_str(), "light" | "medium" | "selection") {
                    return error(ErrorCode::InvalidArgument, "Unknown feedback kind");
                }
                self.out.push(ShellCommand::HapticsTick { applet_id: applet_id.into(), kind });
                ok()
            }
            Call::SetBars { status, navigation, dark_icons } => {
                let color = |s: &str| s.len() == 7 && s.starts_with('#') && s.bytes().skip(1).all(|b| b.is_ascii_hexdigit());
                if !color(&status) || !color(&navigation) { return error(ErrorCode::InvalidArgument, "Expected #rrggbb colors"); }
                self.out.push(ShellCommand::SetBars { applet_id: applet_id.into(), status, navigation, dark_icons });
                ok()
            }
            Call::UiReady {} => {
                if let Some(session) = self.session_mut(applet_id).filter(|s| !s.foreground_shown) {
                    session.foreground_shown = true;
                    self.out.push(ShellCommand::RevealForeground { applet_id: Some(applet_id.into()) });
                }
                ok()
            }
            Call::ActionRecord(_) | Call::StorageGet { .. } | Call::StorageList { .. } | Call::StorageCommit(_) => {
                if manifest.capabilities.storage != Some(true) {
                    return error(ErrorCode::ConfigurationRequired, "Storage is not declared in applet.json");
                }
                if pending(self) {
                    return error(ErrorCode::QuotaExceeded, "Too many pending requests");
                }
                let operation = match call {
                    Call::ActionRecord(record) => StorageOperation::Action { lease: document_id.to_owned(), record },
                    Call::StorageGet { collection, key } => StorageOperation::Get(StorageKey { collection, key }),
                    Call::StorageList { collection, after_key, limit } => StorageOperation::List(StorageList {
                        collection,
                        after_key,
                        limit: limit.unwrap_or(LIST_LIMIT),
                    }),
                    Call::StorageCommit(batch) => StorageOperation::Commit(batch),
                    _ => unreachable!(),
                };
                let op_id = begin(self);
                if let StorageOperation::Action { record, .. } = &operation
                    && let Some(session) = self.contexts.sessions.get_mut(applet_id)
                {
                    use moksha_contracts::ActionTransition::*;
                    session.pending_grants.retain(|id, _| self.documents.has_op(*id));
                    session.grants.retain(|_, lease| lease == document_id);
                    match record.transition {
                        Begin if session.grants.len() + session.pending_grants.len() < 64 => {
                            session.pending_grants.insert(op_id, record.submission.clone());
                        }
                        Begin | Lookup => {}
                        _ => {
                            session.grants.remove(&record.submission);
                            session.pending_grants.retain(|_, id| id != &record.submission);
                        }
                    }
                }
                self.submit_storage(op_id, &manifest.id, operation);
                Outcome::Later
            }
            Call::ServicesRequest { service_id, path, method, body } => {
                if pending(self) {
                    return error(ErrorCode::QuotaExceeded, "Too many pending requests");
                }
                let op_id = begin(self);
                let local = self.applets.local_servelet(applet_id, &service_id);
                let applets = &self.applets;
                let installed = |servelet: &servelets::LocalServelet| applets.installed_copies(&servelet.id);
                match services::route(&manifest, local, op_id, ServiceCall { service_id, path, method, body }, installed) {
                    Ok(Route::Remote(command)) => {
                        self.out.push(*command);
                        Outcome::Later
                    }
                    Ok(Route::Local(job)) => {
                        if servelets::submit(*job) {
                            return Outcome::Later;
                        }
                        self.documents.finish_op(op_id, None);
                        error(ErrorCode::QuotaExceeded, "Too many pending servelet requests")
                    }
                    Err(failure) => {
                        self.documents.finish_op(op_id, None);
                        Outcome::Now(Err(failure))
                    }
                }
            }
            Call::NotificationsPost { id, title, body, url } => {
                if manifest.capabilities.notifications.is_none() {
                    return error(ErrorCode::ConfigurationRequired, "Notifications are not declared in applet.json");
                }
                if let Err(message) = notification_problem(&manifest, &id, &title, body.as_deref(), url.as_deref()) {
                    return error(ErrorCode::InvalidArgument, message);
                }
                // `posted` means accepted: only the shell knows whether the user turned them on.
                let applet_id = manifest.id.clone();
                self.out.push(ShellCommand::PostNotification { applet_id, id, title, body, url });
                Outcome::Now(Ok(json!({ "posted": true })))
            }
            Call::ContextNavigate { id, url, mode, same_document, link_hint } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                // Any http or https origin: an undeclared one presents as website.
                let Some(url) = web_url(&url) else {
                    return error(ErrorCode::InvalidArgument, "context.navigate needs an http or https URL");
                };
                // A context that has not started yet starts at the URL instead of its own. A discarded
                // one is restored first, so its history stays, and then loads the URL.
                if let Some(context) = self.context_mut(applet_id, &id).filter(|c| c.waiting()) {
                    context.url = url;
                    self.start_context(applet_id, &id, now);
                    return ok();
                }
                self.start_context(applet_id, &id, now);
                // The page routes only on its own origin, and only while its document is bound.
                let origin = |u: &str| url::Url::parse(u).map(|u| u.origin().ascii_serialization()).ok();
                let context = self.session(applet_id).and_then(|s| s.contexts.get(&id));
                let current = context.filter(|c| c.navigating_since.is_none()).and_then(|c| origin(&c.url));
                let bound = self.documents.current(&target).is_some();
                let same_document = same_document && bound && current.is_some() && current == origin(&url);
                // A page routed to the URL it is on does nothing and reports no commit, so it does
                // not count as loading; without `sameDocument` the same call reloads it.
                let parsed = |u: &str| url::Url::parse(u).ok();
                let here = same_document && context.is_some_and(|c| parsed(&c.url).is_some() && parsed(&c.url) == parsed(&url));
                if !here {
                    self.begin_load(&target, now);
                }
                self.out.push(ShellCommand::LoadUrl { view: target, url, mode, same_document, link_hint });
                ok()
            }
            Call::ContextBack { id, steps } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                let steps = steps.unwrap_or(1).clamp(1, i32::MAX as u32) as i32;
                // A page that starts now has no history to move through; a restored one keeps its own.
                let discarded = self.discarded(applet_id, &id);
                if self.start_context(applet_id, &id, now) && !discarded {
                    return ok();
                }
                self.begin_load(&target, now);
                self.out.push(ShellCommand::HistoryGo { view: target, delta: -steps });
                ok()
            }
            Call::ContextForward { id } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                let discarded = self.discarded(applet_id, &id);
                if self.start_context(applet_id, &id, now) && !discarded {
                    return ok();
                }
                self.begin_load(&target, now);
                self.out.push(ShellCommand::HistoryGo { view: target, delta: 1 });
                ok()
            }
            Call::ContextRestart { context: id } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                let session = &self.contexts.sessions[applet_id];
                if now < session.contexts[&id].restart_after_ms {
                    return Outcome::Now(Ok(json!({ "ok": false, "reason": "rate-limited" })));
                }
                if session.suspended_at_ms.is_some() || session.dialogs.contains_key(&id) || !session.discard {
                    return Outcome::Now(Ok(json!({ "ok": false, "reason": "unavailable" })));
                }
                if pending(self) { return error(ErrorCode::QuotaExceeded, "Too many pending requests"); }
                let context = self.context_mut(applet_id, &id).unwrap();
                context.restart_after_ms = now + ContextView::RESTART_INTERVAL_MS;
                if !context.started() {
                    self.start_context(applet_id, &id, now);
                    return Outcome::Now(Ok(json!({ "ok": true, "restarted": false })));
                }
                // Raise a resting page before the shell evaluates script.
                context.awake_until_ms = context.awake_until_ms.max(now + 4_000);
                let token = begin(self);
                self.context_mut(applet_id, &id).unwrap().restart_probe = Some(token);
                self.out.push(ShellCommand::ProbeRenderer { view: target, token });
                Outcome::Later
            }
            Call::ContextReload { id } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                if self.start_context(applet_id, &id, now) {
                    return ok(); // Starting the page is its load.
                }
                self.begin_load(&target, now);
                self.out.push(ShellCommand::Reload { view: target });
                ok()
            }
            Call::ContextReveal { id } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                self.start_context(applet_id, &id, now);
                self.reveal(&id, target, &manifest.name);
                ok()
            }
            Call::ContextCover {} => {
                self.cover(applet_id);
                ok()
            }
            Call::SessionSave { version, state } => {
                if version != compat::SESSION_STATE {
                    return error(ErrorCode::InvalidArgument, format!("session.save version must be {}", compat::SESSION_STATE));
                }
                let Some(session) = self.session_mut(applet_id) else { return ok() };
                session.saved = Some(json!({ "version": version, "state": state }));
                // A suspended applet flushes its last saves after `suspended`, so its Recents card
                // restores them if the process ends in the background.
                if session.suspended_at_ms.is_some() {
                    let resume = Self::resume_of(session);
                    self.save_resume(applet_id, &resume);
                }
                ok()
            }
            Call::BackHandled { handled } => {
                self.back_answered(applet_id, document_id, handled);
                ok()
            }
            Call::BackLeave {} => {
                self.respond(view, document_id, request_id, Ok(json!({})));
                self.leave_on_back(applet_id);
                Outcome::Later
            }
            Call::PageCall { context, generation, op, args, timeout_ms } => {
                self.page_call(applet_id, document_id, request_id, context, generation, op, args, timeout_ms, now)
            }
            Call::PageCancel { context, call_id } => self.page_cancel(applet_id, document_id, context, call_id),
            Call::WatchRange { context, id, incarnation, generation, turn, seq, start, end, offset } => {
                let range = self.session(applet_id).and_then(|session| {
                    let view = session.contexts.get(&context)?.last_view.as_ref()?;
                    if session.suspended_at_ms.is_some() || view["generation"] != generation || view["n"] != turn { return None; }
                    let sub = session.subscriptions.get(&(context, id))?;
                    if sub.serial != incarnation { return None; }
                    sub.window.as_ref()?.read((generation, turn, seq), start, end, offset)
                });
                Outcome::Now(Ok(range.unwrap_or(Value::Null)))
            }
            Call::WatchAck { context, id, incarnation, generation, turn, seq } => {
                use crate::projection::Ack;
                let mut credit = None;
                let ack = self.session_mut(applet_id).and_then(|session| {
                    let view = session.contexts.get(&context)?.last_view.as_ref()?;
                    if view["generation"] != generation || view["n"] != turn { return None; }
                    let sub = session.subscriptions.get_mut(&(context.clone(), id.clone()))?;
                    if sub.serial != incarnation { return None; }
                    if let Some((doc, page, number, op)) = sub.credit
                        && (doc, page, number) == (generation, turn, seq)
                        && sub.delivery.pending(generation, turn, seq)
                    {
                        sub.credit = None;
                        credit = Some(op);
                    }
                    Some(sub.delivery.acknowledge(generation, turn, seq, now))
                });
                if let Some(op) = credit {
                    self.finish_op(op, Some(applet_id), Ok(json!({"applied":true})));
                }
                match ack {
                    Some(Ack::Forward(kind, payload)) => {
                        if let Some(foreground) = self.foreground_view(applet_id)
                            && self.context_view(applet_id, &context).and_then(|v| self.documents.current(&v)).is_some_and(|d| d.generation == generation)
                        {
                            self.post_emit(&foreground, &context, &id, kind, payload);
                        }
                    }
                    Some(Ack::Refresh) => self.store_resync(applet_id, &context, &id, now),
                    _ => {}
                }
                ok()
            }
            Call::WatchSubscribe { context, id, spec, when, persist, ordered, windowed } => {
                Outcome::Now(self.watch_subscribe(applet_id, context, id, spec, when, crate::watches::WatchOptions { persist, ordered, windowed }, now))
            }
            Call::StoreForget { context } => {
                self.cancel_outbound(applet_id, None);
                Outcome::Now(self.store_forget(applet_id, context))
            }
            Call::WatchUnsubscribe { context, id } => Outcome::Now(self.watch_unsubscribe(applet_id, context, id, now)),
            Call::PageResult { call_id, ok, value, error } => self.page_result(applet_id, document_id, call_id, ok, value, error),
            Call::PageProgress { call_id, state, completed_steps } => self.page_progress(applet_id, document_id, call_id, state, completed_steps),
            // Only when the raw read in `document_message` failed, for an error that names the field.
            Call::PageEmit { incarnation, stream, kind, seq, view: page_view, url, data } => match serde_json::value::to_raw_value(&data) {
                Ok(data) => self.page_emit(view, EmitParams { incarnation, stream, kind, seq, view: page_view, url, data: &data }, request_id, document_id),
                Err(e) => error(ErrorCode::InvalidArgument, format!("Invalid {method} parameters: {e}")),
            },
            Call::PageInput { call_id, events } => self.page_input(view, document_id, request_id, call_id, events),
            Call::FilesPick { accept, multiple } => {
                let accept = accept.into_iter().map(|a| a.trim().to_ascii_lowercase()).collect();
                self.user_action(view, document_id, request_id, None, UserAction::PickFiles { accept, multiple }, now)
            }
            Call::FilesRelease { ids } => {
                self.release_files(applet_id, ids);
                ok()
            }
            Call::DownloadsSave { context, url, filename } => {
                let Some(target) = self.context_view(applet_id, &context) else { return unknown_context(&context) };
                self.user_action(view, document_id, request_id, Some(target), UserAction::Save { url, filename }, now)
            }
            Call::ShareOpen { title, text, url } => self.user_action(view, document_id, request_id, None, UserAction::Share { title, text, url }, now),
            Call::LinksOpenExternal { url } => self.user_action(view, document_id, request_id, None, UserAction::OpenExternal { url }, now),
            Call::NotificationsEnable {} => {
                if manifest.capabilities.notifications.is_none() {
                    return error(ErrorCode::ConfigurationRequired, "Notifications are not declared in applet.json");
                }
                self.user_action(view, document_id, request_id, None, UserAction::EnableNotifications, now)
            }
            Call::ContextGrant { id, grant } => {
                let Some(target) = self.context_view(applet_id, &id) else { return unknown_context(&id) };
                if !self.limits.grants {
                    return error(ErrorCode::UnknownMethod, "Grants are not available in this version of Moksha");
                }
                // The user taps a revealed website itself, so it needs no grant.
                if self.session(applet_id).is_some_and(|s| s.revealed.as_deref() == Some(id.as_str())) {
                    return Outcome::Now(Ok(json!({ "granted": true, "expiresInMs": 0 })));
                }
                self.start_context(applet_id, &id, now);
                // The page is awake for as long as the grant can be used.
                self.extend_awake(applet_id, &id, now + GRANT_MS);
                self.user_action(view, document_id, request_id, Some(target), UserAction::Grant { grant }, now)
            }
            Call::ContextIdle { id, enabled } => {
                let Some(context) = self.context_mut(applet_id, &id) else { return unknown_context(&id) };
                context.rest_after_ms = enabled.then_some(now + crate::activity::IDLE_GRACE_MS);
                ok()
            }
            Call::ContextHold { id, level } => {
                if self.context_view(applet_id, &id).is_none() {
                    return unknown_context(&id);
                }
                if !self.limits.activity {
                    return error(ErrorCode::UnknownMethod, "Holds are not available in this version of Moksha");
                }
                // A hold starts a page that waits for its turn, as routers that select a tab by a hold
                // expect. A discarded or lazy page waits: the hold applies once it starts or is restored.
                if self.session(applet_id).and_then(|s| s.contexts.get(&id)).is_some_and(|c| c.due()) {
                    self.start_context(applet_id, &id, now);
                }
                self.hold(applet_id, &id, level, now);
                ok()
            }
            Call::ContextActive { id } => {
                if !self.limits.discard {
                    return error(ErrorCode::UnknownMethod, "context.active is not available in this version of Moksha");
                }
                if let Some(id) = &id
                    && self.context_view(applet_id, id).is_none()
                {
                    return unknown_context(id);
                }
                if let Some(session) = self.session_mut(applet_id) {
                    session.set_active(id.clone(), now);
                }
                if let Some(id) = id {
                    self.start_context(applet_id, &id, now);
                }
                ok()
            }
            Call::PageFiles { call_id, ids } => match self.page_files(view, document_id, request_id, call_id, ids) {
                Ok(()) => Outcome::Later,
                Err(failure) => Outcome::Now(Err(failure)),
            },
            Call::PageShare { title, text, url, active } => {
                // The user tapped the website itself, so only a revealed page with user activation shares.
                let Role::Context(id) = &view.role else { return error(ErrorCode::InvalidArgument, "page.share is for context documents") };
                let revealed = self.session(applet_id).is_some_and(|s| s.revealed.as_deref() == Some(id.as_str()));
                if !revealed || !active {
                    return error(ErrorCode::UserActionRequired, "The website can share only from the user's tap while it is shown");
                }
                self.user_action(view, document_id, request_id, Some(view.clone()), UserAction::Share { title, text, url }, now)
            }
            Call::DebugLog { entries } => {
                if debug_log::on(applet_id) {
                    let src = match &view.role {
                        Role::Foreground => "client".to_string(),
                        Role::Context(id) => format!("page:{id}"),
                    };
                    let screens = self.active_manifest(applet_id)
                        .and_then(|(_, manifest)| manifest.screens.as_ref()).map_or(0, Vec::len);
                    debug_log::document(applet_id, &src, entries, screens);
                }
                ok()
            }
        }
    }

    fn user_action(&mut self, view: &ViewRef, document_id: &str, request_id: u64, context: Option<ViewRef>, action: UserAction, now: u64) -> Outcome {
        match self.begin_user_action(view, document_id, request_id, context, action, now) {
            Ok(()) => Outcome::Later,
            Err(failure) => Outcome::Now(Err(failure)),
        }
    }

    /// Sends `reset` to every bound context document of the session.
    /// Also tells the new foreground which context documents already accept calls, since it
    /// missed their `context.bound`.
    fn reset_contexts(&mut self, applet_id: &str) {
        let Some(session) = self.session(applet_id) else { return };
        let ids: Vec<String> = session.contexts.keys().cloned().collect();
        for id in ids {
            let Some(view) = self.context_view(applet_id, &id) else { continue };
            self.event(&view, "reset", json!({}));
            if let Some(document) = self.documents.current(&view) {
                let generation = document.generation;
                let data = json!({ "id": id, "generation": document.generation, "url": document.url });
                self.foreground_event(applet_id, "context.bound", data);
                // A new foreground also needs the context's history position, or Back cannot tell
                // that the website has entries to go back to until the next navigation.
                if let Some(context) = self.session(applet_id).and_then(|s| s.contexts.get(&id)) {
                    let data = json!({
                        "id": id, "url": context.url, "generation": generation,
                        "index": context.index, "size": context.size,
                        "canGoBack": context.can_go_back, "canGoForward": context.can_go_forward,
                        "sameDocument": true, "reload": false,
                    });
                    self.foreground_event(applet_id, "context.navigated", data);
                }
            }
        }
    }

    /// Starts a page call: checks the context and its document, then hands the operation to the page.
    #[allow(clippy::too_many_arguments)]
    fn page_call(&mut self, applet_id: &str, document_id: &str, request_id: u64, context: String, generation: u64, op: String, args: Value, timeout_ms: Option<u64>, now: u64) -> Outcome {
        let Some(target) = self.context_view(applet_id, &context) else { return unknown_context(&context) };
        if op == "watch.open" || op == "watch.close" {
            return error(ErrorCode::InvalidArgument, "Watches open and close with watch.subscribe and watch.unsubscribe");
        }
        self.start_context(applet_id, &context, now);
        let Some(document) = self.documents.current(&target) else {
            return error(ErrorCode::NotReady, "The context has no bound page");
        };
        if generation < document.generation {
            return error(ErrorCode::ContextReplaced, "The page the call was for has been replaced");
        }
        if generation > document.generation {
            return error(ErrorCode::NotReady, "The page the call is for has not bound yet");
        }
        let context_document = document.id.clone();
        let position = if debug_log::on(applet_id) {
            self.active_manifest(applet_id).and_then(|(_, manifest)| debug_log::context_index(manifest, &context))
        } else { None };
        let Some(session) = self.contexts.sessions.get_mut(applet_id) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        if session.calls.values().filter(|c| c.context_id == context).count() >= self.limits.pending_requests_max {
            return error(ErrorCode::QuotaExceeded, "Too many open calls in this context");
        }
        let paced = PACED_OPS.contains(&op.as_str());
        if paced {
            let (burst, refill_ms) = (self.limits.input_burst, u64::from(self.limits.input_refill_ms));
            let budget = session.input_budgets.entry(context.clone()).or_insert_with(|| InputBudget::full(burst, now));
            if let Err(retry_after_ms) = budget.take(now, burst, refill_ms) {
                let body = ErrorBody::new(ErrorCode::RateLimited, "Too many inputs in this context; wait for the user's next tap")
                    .with_details(json!({ "dispatched": false, "retryAfterMs": retry_after_ms }));
                return Outcome::Now(Err(body));
            }
        }
        let budget_ms = timeout_ms.unwrap_or(self.limits.rpc_deadline_ms).min(self.limits.action_timeout_ms);
        let handle = CallHandle {
            trace: debug_log::Trace::start(applet_id, position, args.pointer("/args/receipt").is_some_and(Value::is_string)),
            receipt: args.pointer("/args/receipt").and_then(Value::as_str).map(str::to_owned),
            foreground_document: document_id.into(),
            request_id,
            context_id: context,
            context_document,
            dispatched: false,
            navigating: false,
            completed_steps: None,
            deadline_ms: now + budget_ms,
            paced,
            inputs: 0,
            op,
            started_ms: now,
            watch: None,
        };
        let op = handle.op.clone();
        let call_id = session.begin_call(handle);
        self.event(&target, "call", json!({ "callId": call_id, "op": op, "args": args, "deadlineMs": budget_ms }));
        Outcome::Later
    }

    /// Asks the context to cancel the asking document's calls that have not dispatched input.
    fn page_cancel(&mut self, applet_id: &str, document_id: &str, context: String, call_id: Option<String>) -> Outcome {
        let Some(target) = self.context_view(applet_id, &context) else { return unknown_context(&context) };
        let Some(session) = self.session(applet_id) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        let mine = |id: &String, c: &CallHandle| {
            c.foreground_document == document_id && c.context_id == context && call_id.as_ref().is_none_or(|wanted| wanted == id)
        };
        let open = session.calls.iter().any(|(id, c)| mine(id, c) && (!c.dispatched || c.receipt.is_some()));
        if open {
            let session = self.session_mut(applet_id).expect("active session");
            let ids: Vec<_> = session.calls.iter().filter(|(id, c)| mine(id, c) && c.receipt.is_some()).map(|(id, _)| id.clone()).collect();
            let cancelled: Vec<_> = ids.iter().filter_map(|id| session.calls.remove(id)).collect();
            for handle in cancelled {
                if let Some(token) = &handle.receipt { self.session_mut(applet_id).expect("active session").grants.remove(token); }
                self.fail_call(applet_id, &handle, ErrorBody::new(ErrorCode::ContextReplaced, "Action cancelled"));
            }
            let data = match call_id {
                Some(id) => json!({ "callId": id }),
                None => json!({}),
            };
            self.event(&target, "cancel", data);
        }
        ok()
    }

    /// The context's answer to a call. An answer from a document other than the one called is ignored.
    fn page_result(&mut self, applet_id: &str, document_id: &str, call_id: String, succeeded: bool, value: Option<Value>, failure: Option<ErrorBody>) -> Outcome {
        let Some(session) = self.contexts.sessions.get_mut(applet_id) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        if session.calls.get(&call_id).is_none_or(|c| c.context_document != document_id) {
            return ok(); // Expired, failed by the host, or not this document's.
        }
        let Some(handle) = session.calls.remove(&call_id) else { return ok() };
        let outcome = match succeeded {
            true => Ok(value.unwrap_or(Value::Null)),
            false => Err(failure.unwrap_or_else(|| ErrorBody::new(ErrorCode::InvalidArgument, "page.result failed without an error"))),
        };
        self.answer_call(applet_id, &handle, outcome);
        ok()
    }

    /// Records how far a call got and tells the foreground document that asked.
    fn page_progress(&mut self, applet_id: &str, document_id: &str, call_id: String, state: CallState, completed_steps: Option<u64>) -> Outcome {
        let foreground = self.foreground_view(applet_id);
        let Some(session) = self.contexts.sessions.get_mut(applet_id) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        let Some(handle) = session.calls.get_mut(&call_id).filter(|c| c.context_document == document_id) else {
            return error(ErrorCode::Retired, "The call has ended");
        };
        if let Some(id) = &handle.receipt {
            if foreground.as_ref().is_none_or(|v| !self.documents.is_current(v, &handle.foreground_document))
                || session.contexts.get(&handle.context_id).is_none_or(|ctx| ctx.navigating_since.is_some())
                || session.revealed.as_ref() == Some(&handle.context_id)
                || session.suspended_at_ms.is_some() || handle.deadline_ms <= crate::host::mono_ms()
                || (!handle.dispatched && session.grants.get(id) != Some(&handle.foreground_document))
            {
                return error(ErrorCode::Retired, "The action is no longer current");
            }
            session.grants.remove(id);
        }
        if !handle.dispatched && let Some(trace) = &handle.trace {
            trace.input(applet_id);
        }
        handle.dispatched = true;
        if state == CallState::Navigating {
            handle.navigating = true;
        }
        if completed_steps.is_some() {
            handle.completed_steps = completed_steps;
        }
        let foreground_document = handle.foreground_document.clone();
        let mut data = json!({ "context": handle.context_id, "callId": call_id, "state": state });
        if let Some(steps) = completed_steps {
            data["completedSteps"] = json!(steps);
        }
        if let Some(view) = self.foreground_view(applet_id).filter(|v| self.documents.is_current(v, &foreground_document)) {
            self.event(&view, "page.progress", data);
        }
        ok()
    }

    /// Has the shell dispatch real input to the asking context document's view, for one of its open
    /// calls. The request stays open until the shell reports `InputDone`, the call's deadline passes
    /// or the document is retired. A revealed context gets none: the user is looking at it, and
    /// input from the applet would count as the user's gesture there.
    fn page_input(&mut self, view: &ViewRef, document_id: &str, request_id: u64, call_id: String, events: Vec<InputEvent>) -> Outcome {
        if !self.limits.trusted_input {
            return error(ErrorCode::InputUnavailable, "Trusted input is not available in this version of Moksha");
        }
        if events.is_empty() || events.len() > INPUT_EVENTS_MAX {
            return error(ErrorCode::InvalidArgument, format!("page.input takes 1 to {INPUT_EVENTS_MAX} events"));
        }
        let text: usize = events.iter().map(|e| if let InputEvent::Text { text } = e { text.chars().count() } else { 0 }).sum();
        if text > INPUT_TEXT_MAX {
            return error(ErrorCode::InvalidArgument, format!("page.input types at most {INPUT_TEXT_MAX} characters"));
        }
        let Role::Context(id) = &view.role else { unreachable!() };
        let Some(session) = self.contexts.sessions.get_mut(&view.applet_id) else {
            return error(ErrorCode::Retired, "The applet is not active");
        };
        // The view already committed another document, which this one's input would reach. The
        // shell runs the command within this event, so it sees the same document the host does.
        if session.contexts.get(id).is_some_and(|c| c.navigating_since.is_some()) {
            return error(ErrorCode::ContextReplaced, "The page changed before the input");
        }
        let revealed = session.revealed.as_ref() == Some(id);
        let Some(handle) = session.calls.get_mut(&call_id).filter(|c| c.context_document == document_id) else {
            return error(ErrorCode::NotFound, "page.input needs an open call of this page");
        };
        if handle.receipt.is_some() && (!handle.dispatched || session.suspended_at_ms.is_some() || handle.deadline_ms <= crate::host::mono_ms()) {
            return error(ErrorCode::Retired, "The action expired before input");
        }
        if revealed {
            return error(ErrorCode::InputUnavailable, "Trusted input goes only to a hidden page");
        }
        // Taps, keys and text act on the website, so only a call that spent the input budget sends
        // them. Any call may move the pointer, for a trusted hover.
        let pointer_only = events.iter().all(|e| matches!(e, InputEvent::Hover { .. } | InputEvent::HoverExit));
        if !handle.paced && !pointer_only {
            return error(ErrorCode::InputUnavailable, "Trusted taps, keys and text need an input operation");
        }
        if handle.inputs >= CALL_INPUTS_MAX {
            return error(ErrorCode::InputUnavailable, format!("One call sends trusted input at most {CALL_INPUTS_MAX} times"));
        }
        handle.inputs += 1;
        let op = PendingOp { view: view.clone(), document_id: document_id.into(), request_id, deadline_ms: handle.deadline_ms, started_ms: crate::host::mono_ms() };
        let token = self.documents.begin_op(op);
        self.out.push(ShellCommand::Input { view: view.clone(), token, events });
        Outcome::Later
    }

    /// The shell's answer to `Input`: ends the `page.input` request it belongs to, if still open.
    pub fn input_done(&mut self, view: &ViewRef, token: u64, succeeded: bool, message: Option<String>) {
        let outcome = match succeeded {
            true => Ok(json!({})),
            false => Err(ErrorBody::new(ErrorCode::InputUnavailable, message.unwrap_or_else(|| "The input could not be dispatched".into()))),
        };
        self.finish_op(token, Some(&view.applet_id), outcome);
    }

    /// Forwards one watch message to the foreground, after the size rule for its kind. `data`
    /// goes out as the page wrote it; only a snapshot or a patch is read, for its checks.
    fn page_emit(&mut self, view: &ViewRef, params: EmitParams, request_id: u64, document_id: &str) -> Outcome {
        let Role::Context(id) = &view.role else { unreachable!() };
        let EmitParams { incarnation, stream, kind, seq, view: page_view, url, data } = params;
        // The same bytes measure the message here and carry it to the store.
        let size = data.get().len();
        let (mut nothing, mut turn) = (false, TurnValue::Nothing);
        match kind {
            EmitKind::Snapshot if size > self.limits.page_max_bytes => {
                return error(ErrorCode::PageTooLarge, "The snapshot is too large");
            }
            EmitKind::Snapshot => {
                if let Some(f) = fields(data) {
                    (nothing, turn) = (read_nothing(&f), snapshot_turn(&f));
                }
            }
            EmitKind::Patch => {
                let records = match size > self.limits.patch_max_bytes {
                    true => None,
                    false => Some(fields(data).map_or(0, |f| upsert_records(&f))),
                };
                let Some(records) = records.filter(|n| *n <= self.limits.patch_records_max) else {
                    return error(ErrorCode::PatchTooLarge, "The patch is too large");
                };
                if records > 0 {
                    turn = TurnValue::Rows;
                }
            }
            EmitKind::Status => {}
        }
        let generation = self.documents.current(view).map_or(0, |d| d.generation);
        let key = (id.clone(), stream.clone());
        let ordered = self.session(&view.applet_id).and_then(|s| s.subscriptions.get(&key)).is_some_and(|s| s.ordered);
        if incarnation.is_some() && !ordered { return ok(); }
        if ordered {
            use crate::projection::Admission;
            let Some(n) = page_view["n"].as_u64() else { return ok() };
            if page_view["generation"] != generation || page_view["url"] != url {
                return ok();
            }
            let Some(session) = self.session_mut(&view.applet_id) else { return ok() };
            if session.contexts.get(id).and_then(|c| c.last_view.as_ref()).is_some_and(|v|
                v["generation"] == generation && v["n"].as_u64().is_some_and(|turn| turn > n)) {
                return ok();
            }
            let Some(subscription) = session.subscriptions.get_mut(&key) else { return ok() };
            if incarnation != Some(subscription.serial) { return ok(); }
            match subscription.cursor.admit(generation, n, seq, kind) {
                Admission::Ignore => return ok(),
                Admission::Resync => {
                    self.store_resync(&view.applet_id, id, &stream, crate::host::mono_ms());
                    return ok();
                }
                Admission::Accept => {}
            }
        }
        if let Some(context) = self.context_mut(&view.applet_id, id)
            && context.last_view.as_ref() != Some(&page_view)
        {
            context.last_view = Some(page_view.clone());
        }
        if debug_log::on(&view.applet_id) {
            debug_log::host(&view.applet_id, "page.emit", json!({ "context": id, "kind": kind, "bytes": size }));
        }
        if stream.starts_with(crate::web_feeds::PREFIX) {
            if ordered {
                self.web_emit(&view.applet_id, id, &stream, kind, seq, &page_view, data.get());
            }
            return ok();
        }
        let target = self.foreground_view(&view.applet_id).and_then(|foreground| {
            self.documents.current(&foreground).map(|doc| (foreground, doc.id.clone()))
        });
        let Some((foreground, recipient)) = target else {
            self.watch_emitted(&view.applet_id, id, &stream, kind, seq, &page_view, &url, nothing, turn, data.get().as_bytes(), None);
            return ok();
        };
        let event = EmitEvent {
            kind: "event",
            document_id: &recipient,
            name: "page.emit",
            data: EmitEventData { incarnation, context: id, data, generation, kind, seq, stream: &stream, url: &url, view: &page_view },
        };
        if let Ok(payload) = serde_json::to_string(&event) {
            let ordered = ordered && !self.store_off && crate::store::initialized();
            if !ordered {
                self.post_emit(&foreground, id, &stream, kind, payload.clone());
            }
            self.watch_emitted(&view.applet_id, id, &stream, kind, seq, &page_view, &url, nothing, turn, data.get().as_bytes(), ordered.then_some(payload));
            // An ordered page producer sends one part, then waits for this exact
            // foreground commit. Retiring the document also retires its pending op.
            if ordered && self.session(&view.applet_id).is_some_and(|s| s.suspended_at_ms.is_none()) {
                let now = crate::host::mono_ms();
                let op = self.documents.begin_op(PendingOp {
                    view: view.clone(), document_id: document_id.into(), request_id,
                    deadline_ms: now + 6000, started_ms: now,
                });
                let sub = self.session_mut(&view.applet_id).and_then(|s| s.subscriptions.get_mut(&key));
                if let Some(sub) = sub {
                    let old = sub.credit.replace((generation, page_view["n"].as_u64().unwrap_or(0), seq, op));
                    if let Some((_, _, _, previous)) = old {
                        self.finish_op(previous, Some(&view.applet_id), Err(ErrorBody::new(ErrorCode::ContextReplaced, "Watch advanced")));
                    }
                    return Outcome::Later;
                }
                self.documents.finish_op(op, Some(&view.applet_id));
            }
        }
        ok()
    }
}

fn unknown_context(id: &str) -> Outcome {
    error(ErrorCode::NotFound, format!("Unknown context {id}"))
}

/// Why a notification is refused: an `id` of 1 to 64 `[A-Za-z0-9._-]`, a title of 1 to 120
/// characters, a body of at most 500, and a `url` that is https on one of the applet's origins.
fn notification_problem(manifest: &Manifest, id: &str, title: &str, body: Option<&str>, url: Option<&str>) -> Result<(), String> {
    let id_ok = (1..=64).contains(&id.len()) && id.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'));
    if !id_ok {
        return Err("notifications.post needs an id of 1 to 64 letters, digits, '.', '_' or '-'".into());
    }
    if title.trim().is_empty() || title.chars().count() > 120 {
        return Err("notifications.post needs a title of 1 to 120 characters".into());
    }
    if body.is_some_and(|b| b.chars().count() > 500) {
        return Err("notifications.post takes a body of at most 500 characters".into());
    }
    if let Some(url) = url {
        let origin = url::Url::parse(url).ok().filter(|u| u.scheme() == "https").map(|u| u.origin().ascii_serialization());
        let declared = origin.is_some_and(|o| manifest.origins.iter().any(|d| crate::applets::origin_of(d).as_deref() == Some(o.as_str())));
        if !declared {
            return Err("notifications.post takes only an https url on one of the applet's origins".into());
        }
    }
    Ok(())
}

/// An http or https URL with a host and no credentials.
fn web_url(value: &str) -> Option<String> {
    let url = url::Url::parse(value).ok()?;
    let web = matches!(url.scheme(), "https" | "http");
    if !web || !url.username().is_empty() || url.password().is_some() || url.host_str().is_none() {
        return None;
    }
    Some(url.into())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::activity::tests::{APPLET, discarded_views, live_host, view};

    #[test]
    fn renderer_requires_current_foreground_document() {
        let mut host = bound_host();
        let foreground = ViewRef { applet_id: APPLET.into(), role: Role::Foreground };
        let id = host.documents.bind(&foreground, "https://example.org/", false, false).id.clone();
        let frame = json!({"contract": generated::CONTRACT, "kind":"request", "operation":"open",
            "id":"1", "timeoutMs":1000, "body":{"appletId":APPLET, "contracts":[generated::CONTRACT],
            "lifetime":"window", "features":["storage"]}});
        let envelope = |doc: &str| json!({"type":"request", "requestId":1, "documentId":doc,
            "method":"runtime.request", "params":{"frame":frame.to_string(),"startedAt":crate::host::mono_ms()}}).to_string();
        host.out.clear();
        host.document_message(foreground.clone(), &envelope(&id), crate::host::mono_ms());
        let [ShellCommand::PostMessage { payload, .. }] = host.out.as_slice() else { panic!("missing response") };
        let result: Value = serde_json::from_str(payload).unwrap();
        let ready = wire::decode_frame(result["result"].as_str().unwrap().as_bytes()).unwrap();
        assert_eq!(ready["kind"], "reply");
        assert_eq!(ready["body"]["contexts"], json!(["a", "b", "c"]));
        assert_eq!(ready["body"]["capabilities"], json!([]));

        let site = view("a");
        let page = host.documents.current(&site).unwrap().id.clone();
        host.out.clear();
        host.document_message(site, &envelope(&page), 0);
        let [ShellCommand::PostMessage { payload, .. }] = host.out.as_slice() else { panic!("missing denial") };
        let denial: Value = serde_json::from_str(payload).unwrap();
        assert_eq!(denial["error"]["code"], "INVALID_ARGUMENT");

        host.retire_document(&foreground);
        host.documents.bind(&foreground, "https://example.org/", false, false);
        host.out.clear();
        host.document_message(foreground, &envelope(&id), 1);
        assert!(host.out.is_empty());
        let key = crate::endpoints::Endpoint::Document(id);
        assert_eq!(host.renderers.request(&key, &frame.to_string(), 0), Err(generated::FailureCode::ContextReplaced));
    }

    /// The `same_document` of the `LoadUrl` a foreground `context.navigate` to `url` sends.
    fn navigate(host: &mut Host, url: &str) -> Option<bool> {
        let foreground = ViewRef { applet_id: APPLET.into(), role: Role::Foreground };
        let params = json!({ "id": "a", "url": url, "sameDocument": true });
        host.out.clear();
        let outcome = host.call(&foreground, "foreground", 1, "context.navigate", params, 1_000);
        assert!(matches!(outcome, Outcome::Now(Ok(_))));
        host.out.iter().find_map(|c| match c {
            ShellCommand::LoadUrl { same_document, .. } => Some(*same_document),
            _ => None,
        })
    }

    /// A host whose context `a` started and bound its document at its start URL.
    fn bound_host() -> Host {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host
    }

    #[test]
    fn same_document_reaches_the_shell_for_a_bound_page_on_its_origin() {
        let mut host = bound_host();
        assert_eq!(navigate(&mut host, "https://example.com/post/1"), Some(true));
    }

    #[test]
    fn same_document_is_dropped_for_another_origin() {
        let mut host = bound_host();
        assert_eq!(navigate(&mut host, "https://other.example/post/1"), Some(false));
    }

    #[test]
    fn same_document_is_dropped_while_the_page_is_not_bound() {
        let mut host = live_host();
        host.start_context(APPLET, "a", 0);
        assert_eq!(navigate(&mut host, "https://example.com/post/1"), Some(false));
        host.documents.bind(&view("a"), "https://example.com/a", true, false);
        host.context_mut(APPLET, "a").expect("context").navigating_since = Some(500);
        assert_eq!(navigate(&mut host, "https://example.com/post/1"), Some(false));
    }

    #[test]
    fn a_page_routed_to_the_url_it_is_on_does_not_count_as_loading() {
        let mut host = bound_host();
        host.end_load(&view("a"));
        assert_eq!(navigate(&mut host, "https://example.com/a"), Some(true));
        assert_eq!(host.context_mut(APPLET, "a").expect("context").loading_until_ms, 0);
        assert_eq!(navigate(&mut host, "https://example.com/post/1"), Some(true));
        assert!(host.context_mut(APPLET, "a").expect("context").loading_until_ms > 0);
    }

    #[test]
    fn the_link_hint_reaches_the_shell_and_stays_off_the_wire_when_absent() {
        let mut host = bound_host();
        let mut hint = |params: Value| {
            let commands = foreground_call(&mut host, "context.navigate", params);
            let load = commands.into_iter().find(|c| matches!(c, ShellCommand::LoadUrl { .. })).expect("load");
            serde_json::to_value(load).expect("json").get("linkHint").cloned()
        };
        let url = "https://example.com/post/1";
        assert_eq!(hint(json!({ "id": "a", "url": url, "sameDocument": true, "linkHint": "absent" })), Some(json!("absent")));
        assert_eq!(hint(json!({ "id": "a", "url": url, "sameDocument": true, "linkHint": "present" })), Some(json!("present")));
        assert_eq!(hint(json!({ "id": "a", "url": url, "sameDocument": true })), None);
    }

    #[test]
    fn a_page_that_has_not_started_starts_at_the_url() {
        let mut host = live_host();
        assert_eq!(navigate(&mut host, "https://example.com/post/1"), None);
        assert_eq!(crate::activity::tests::created(&host.out), ["a"]);
    }

    #[test]
    fn a_window_the_page_opens_on_its_own_origin_loads_as_a_new_document() {
        let mut host = bound_host();
        let commands = host.dispatch(ShellEvent::WindowRequested { view: view("a"), url: "https://example.com/post/2".into() }).expect("dispatch");
        let same_document = commands.iter().find_map(|c| match c {
            ShellCommand::LoadUrl { same_document, .. } => Some(*same_document),
            _ => None,
        });
        assert_eq!(same_document, Some(false));
    }

    /// A foreground call to the host with `params`; the commands it sent.
    fn foreground_call(host: &mut Host, method: &str, params: Value) -> Vec<ShellCommand> {
        let foreground = ViewRef { applet_id: APPLET.into(), role: Role::Foreground };
        host.out.clear();
        let _ = host.call(&foreground, "foreground", 1, method, params, 1_000);
        std::mem::take(&mut host.out)
    }

    /// The contexts whose views the commands restore, in order.
    fn restored(commands: &[ShellCommand]) -> Vec<String> {
        let id = |c: &ShellCommand| match c {
            ShellCommand::RestoreView { view: ViewRef { role: Role::Context(id), .. }, .. } => Some(id.clone()),
            _ => None,
        };
        commands.iter().filter_map(id).collect()
    }

    /// A host whose context `c` was discarded.
    fn discarded_host() -> Host {
        let mut host = crate::activity::tests::started_host(true);
        host.session_mut(APPLET).expect("session").active = Some("a".into());
        host.hold(APPLET, "b", Some(ActivityLevel::Running), 0);
        assert_eq!(host.discard_idle(1_000), 1);
        host
    }

    #[test]
    fn the_page_the_applet_shows_is_restored() {
        let mut host = discarded_host();
        let commands = foreground_call(&mut host, "context.active", json!({ "id": "c" }));
        assert_eq!(restored(&commands), ["c"]);
        assert!(!host.discarded(APPLET, "c"));
        assert_eq!(host.session(APPLET).and_then(|s| s.active.clone()), Some("c".into()));
        assert!(discarded_views(&commands).is_empty());
    }

    #[test]
    fn a_page_call_restores_a_discarded_page() {
        let mut host = discarded_host();
        let params = json!({ "context": "c", "generation": 1, "op": "read" });
        assert_eq!(restored(&foreground_call(&mut host, "page.call", params)), ["c"]);
    }

    #[test]
    fn a_discarded_page_navigated_elsewhere_is_restored_then_loads() {
        let mut host = discarded_host();
        let commands = foreground_call(&mut host, "context.navigate", json!({ "id": "c", "url": "https://example.com/post/1" }));
        assert_eq!(restored(&commands), ["c"]);
        let loads = commands.iter().any(|c| matches!(c, ShellCommand::LoadUrl { url, same_document: false, .. } if url == "https://example.com/post/1"));
        assert!(loads, "the restored page loads the new URL as a new document");
    }

    #[test]
    fn a_hold_or_a_watch_leaves_a_discarded_page_discarded() {
        let mut host = discarded_host();
        let starts = |commands: &[ShellCommand]| restored(commands).len() + crate::activity::tests::created(commands).len();
        assert_eq!(starts(&foreground_call(&mut host, "context.hold", json!({ "id": "c", "level": "running" }))), 0);
        let subscribe = json!({ "context": "c", "id": "w", "spec": { "list": "rows" } });
        assert_eq!(starts(&foreground_call(&mut host, "watch.subscribe", subscribe)), 0);
        assert!(host.discarded(APPLET, "c"));
    }

    #[test]
    fn a_hold_starts_a_page_that_waits_for_its_turn() {
        use crate::activity::tests::created;
        let mut host = live_host();
        assert!(host.start_context(APPLET, "a", 0));
        let commands = foreground_call(&mut host, "context.hold", json!({ "id": "b", "level": "awake" }));
        assert_eq!(created(&commands), ["b"], "a hold before the first commit starts the page");
        assert!(created(&foreground_call(&mut host, "context.hold", json!({ "id": "b", "level": "running" }))).is_empty());
    }

    #[test]
    fn back_never_steps_back_in_a_discarded_page() {
        let mut host = discarded_host();
        host.context_mut(APPLET, "c").expect("context").can_go_back = true;
        let back = |host: &mut Host| host.dispatch(ShellEvent::Back { applet_id: Some(APPLET.into()) }).expect("dispatch");
        let commands = back(&mut host);
        assert!(!commands.iter().any(|c| matches!(c, ShellCommand::HistoryGo { .. })));
        assert!(commands.iter().any(|c| matches!(c, ShellCommand::MoveTaskToBack { .. })));
        host.context_mut(APPLET, "b").expect("context").can_go_back = true;
        let commands = back(&mut host);
        assert!(commands.iter().any(|c| matches!(c, ShellCommand::HistoryGo { view, .. } if *view == crate::activity::tests::view("b"))));
    }

    #[test]
    fn a_lazy_page_starts_when_the_applet_first_uses_it() {
        use crate::activity::tests::{created, lazy_host};
        let mut host = lazy_host();
        let subscribe = json!({ "context": "c", "id": "w", "spec": { "list": "rows" } });
        assert!(created(&foreground_call(&mut host, "watch.subscribe", subscribe)).is_empty(), "a watch waits for the page");
        assert!(created(&foreground_call(&mut host, "context.hold", json!({ "id": "c", "level": "running" }))).is_empty());
        assert_eq!(created(&foreground_call(&mut host, "context.active", json!({ "id": "c" }))), ["c"]);
        let mut host = lazy_host();
        let params = json!({ "context": "c", "generation": 1, "op": "read" });
        assert_eq!(created(&foreground_call(&mut host, "page.call", params)), ["c"]);
    }

    #[test]
    fn context_active_is_unknown_where_pages_are_never_discarded() {
        let mut host = live_host();
        host.limits.discard = false;
        let foreground = ViewRef { applet_id: APPLET.into(), role: Role::Foreground };
        let outcome = host.call(&foreground, "foreground", 1, "context.active", json!({ "id": "a" }), 1_000);
        assert!(matches!(outcome, Outcome::Now(Err(ErrorBody { code: ErrorCode::UnknownMethod, .. }))));
    }

    #[test]
    fn pages_learn_that_this_hacklet_routes_inside_the_page() {
        let limits = serde_json::to_value(Limits::default()).expect("limits");
        assert_eq!(limits["inPageNavigation"], json!(true));
    }
}
