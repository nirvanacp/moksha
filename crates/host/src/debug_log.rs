//! Project host and page events into the Android run journal. No raw event,
//! website identity, applet-provided time or arbitrary field crosses the sink.
use crate::sink::EventSink;
use moksha_contracts::{ErrorCode, LogEntry, generated::FailureCode};
use serde_json::{Value, json};
use std::{
    collections::BTreeMap,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, AtomicU32, Ordering},
    },
};

static ENABLED: AtomicBool = AtomicBool::new(false);
static APPLETS: Mutex<BTreeMap<String, Arc<AtomicU32>>> = Mutex::new(BTreeMap::new());
static DELIVERY: OnceLock<Arc<dyn EventSink>> = OnceLock::new();

pub fn on(applet_id: &str) -> bool {
    ENABLED.load(Ordering::Relaxed)
        && APPLETS
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .contains_key(applet_id)
}

pub fn delivers() -> bool {
    DELIVERY.get().is_some()
}

pub fn set_delivery(sink: Arc<dyn EventSink>) {
    let _ = DELIVERY.set(sink);
}

pub fn set(applet_id: &str, enabled: bool) {
    let mut applets = APPLETS.lock().unwrap_or_else(|e| e.into_inner());
    if enabled {
        applets.insert(applet_id.into(), Arc::new(AtomicU32::new(1)));
    } else {
        applets.remove(applet_id);
    }
    ENABLED.store(!applets.is_empty(), Ordering::Relaxed);
}

// A call owns only its run-local number and declared positions. An outstanding
// call cannot emit into a later run, even if a new run reuses its number.
pub struct Trace {
    run: Arc<AtomicU32>,
    op: u32,
    context: Option<u16>,
}

fn next(run: &AtomicU32) -> Option<u32> {
    // Hosted operations use odd numbers. Android reserves even numbers.
    run.fetch_update(Ordering::Relaxed, Ordering::Relaxed, |n| {
        n.checked_add(2).filter(|v| *v <= i32::MAX as u32)
    })
    .ok()
}

fn current(owner: &str) -> Option<Arc<AtomicU32>> {
    if !ENABLED.load(Ordering::Relaxed) {
        return None;
    }
    APPLETS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(owner)
        .cloned()
}

pub fn context_index(manifest: &moksha_contracts::Manifest, id: &str) -> Option<u16> {
    manifest
        .contexts
        .iter()
        .position(|c| c.id == id)?
        .try_into()
        .ok()
}

fn result_stage(error: Option<ErrorCode>, dispatched: bool) -> &'static str {
    match error {
        Some(ErrorCode::Deadline | ErrorCode::Retired | ErrorCode::ContextReplaced)
            if dispatched =>
        {
            "UNCERTAIN"
        }
        Some(_) => "ERROR",
        None => "REPLY",
    }
}

impl Trace {
    pub fn start(owner: &str, context: Option<u16>, pending: bool) -> Option<Self> {
        let run = current(owner)?;
        let op = next(&run)?;
        let trace = Trace { run, op, context };
        trace.emit(owner, None, "REQUEST", None, None);
        if pending {
            trace.emit(owner, None, "PENDING", None, None);
        }
        Some(trace)
    }

    fn payload(
        &self,
        owner: &str,
        child: Option<u32>,
        stage: &str,
        code: Option<FailureCode>,
        duration: Option<u64>,
    ) -> Option<Value> {
        if !Arc::ptr_eq(&self.run, &current(owner)?) {
            return None;
        }
        let mut event = json!({"owner":owner, "layer":if child.is_some() {"PAGE"} else {"HOST"}, "stage":stage, "op":child.unwrap_or(self.op)});
        if child.is_some() {
            event["parent"] = json!(self.op);
        }
        if let Some(ctx) = self.context {
            event["context"] = json!(ctx);
        }
        if let Some(ms) = duration {
            event["duration"] = json!(ms.min(1_800_000));
        }
        if let Some(error) = code {
            event["code"] = json!(error);
        }
        Some(event)
    }

    fn emit(
        &self,
        owner: &str,
        child: Option<u32>,
        stage: &str,
        code: Option<FailureCode>,
        duration: Option<u64>,
    ) {
        if let Some(sink) = DELIVERY.get()
            && let Some(event) = self.payload(owner, child, stage, code, duration)
        {
            sink.diagnostic(event.to_string());
        }
    }

    pub fn input(&self, owner: &str) {
        if let Some(child) = next(&self.run) {
            self.emit(owner, Some(child), "INPUT", None, None);
        }
    }

    pub fn finish(&self, owner: &str, duration: u64, error: Option<ErrorCode>, dispatched: bool) {
        self.emit(
            owner,
            None,
            result_stage(error, dispatched),
            error.map(ErrorCode::runtime_code),
            Some(duration),
        );
    }

    pub fn abandon(&self, owner: &str, duration: u64, dispatched: bool) {
        let stage = if dispatched { "UNCERTAIN" } else { "CANCELLED" };
        self.emit(
            owner,
            None,
            stage,
            Some(FailureCode::ContextReplaced),
            Some(duration),
        );
    }
}

pub fn navigation(owner: &str, context: Option<u16>, route: Option<usize>) {
    if let Some(sink) = DELIVERY.get()
        && on(owner)
    {
        let mut event = json!({"owner":owner,"layer":"HOST","stage":"NAVIGATE"});
        if let Some(ctx) = context {
            event["context"] = json!(ctx);
        }
        if let Some(index) = route.and_then(|i| u16::try_from(i).ok()) {
            event["route"] = json!(index);
        }
        sink.diagnostic(event.to_string());
    }
}

pub fn host(applet_id: &str, event: &str, data: Value) {
    send(applet_id, "HOST", event, Some(data));
}

pub fn shell(applet_id: &str, entry: LogEntry) {
    send(applet_id, "SHELL", &entry.ev, entry.d);
}

pub fn measurement(applet: &str, body: &Value) {
    if on(applet) {
        let event = match body["category"].as_str() {
            Some("render") => "emit.timing",
            Some("ready") => "ui.ready",
            Some("input") => "input",
            Some("retry") => "ui.retry",
            Some("cache") => "store.cached",
            Some("resync") => "reset",
            _ => return,
        };
        send(
            applet,
            "UI",
            event,
            Some(json!({"duration":body["elapsedMs"]})),
        );
    }
}

pub fn document(applet_id: &str, src: &str, entries: Vec<LogEntry>, screens: usize) {
    let layer = if src == "client" { "UI" } else { "PAGE" };
    for entry in entries.into_iter().take(200) {
        if entry.ev == "route" && src == "client" {
            let index = entry
                .d
                .as_ref()
                .and_then(|d| d["route"].as_u64())
                .and_then(|n| usize::try_from(n).ok())
                .filter(|n| *n < screens);
            navigation(applet_id, None, index);
        } else {
            send(applet_id, layer, &entry.ev, entry.d);
        }
    }
}

fn send(applet_id: &str, layer: &str, event: &str, data: Option<Value>) {
    if !on(applet_id) {
        return;
    }
    if let Some(sink) = DELIVERY.get()
        && let Some(mut payload) = project(layer, event, data.as_ref())
    {
        // Routing only. The journal never receives this key.
        payload["owner"] = json!(applet_id);
        sink.diagnostic(payload.to_string());
    }
}

fn project(layer: &str, event: &str, data: Option<&Value>) -> Option<Value> {
    let stage = match event {
        "applet.open" | "watch.open" | "context.start" | "agent.start" => "OPEN",
        "applet.close" | "context.release" | "watch.unsubscribe" => "CLOSE",
        "context.navigated" | "route" => "NAVIGATE",
        "ui.ready" => "READY",
        "ui.retry" => "RETRY",
        "page.call" | "op" => "REQUEST",
        "page.result" => "REPLY",
        "service.result" => "SERVICE",
        "watch.subscribe" | "watch.first" | "watch.continue" => "SUBSCRIBE",
        "context.data" | "page.emit" | "feed.parts" | "feed.publish" | "publish" | "emit.apply" => {
            "BATCH"
        }
        "store.gap" | "store.resync" | "reset" => "RESYNC",
        "context.restore" | "store.cached" | "store.load" | "store.write" => "CACHE",
        "context.discard" | "memory.trim" | "feed.trim" | "net.drop" => "DROPPED",
        "renderer.gone" | "context.gone" | "error" | "rejection" => "ERROR",
        "renderer.unresponsive" | "request.deadline" => "FAILED",
        "frame.long" | "scroll.frames" => "FRAME",
        "input.timing" | "input" => "INPUT",
        "receipt.dispatching" => "PENDING",
        "receipt.confirmed" => "CONFIRMED",
        "receipt.rejected" | "input.failed" => "FAILED",
        "receipt.unknown" | "input.unknown" => "UNCERTAIN",
        "receipt.superseded" | "input.cancelled" => "CANCELLED",
        "page.timing" | "page.net" => "LOAD",
        "page.beat" | "emit.timing" => "RENDER",
        _ => return None,
    };
    let mut value = json!({"layer": layer, "stage": stage});
    if let Some(data) = data {
        for (name, key, max) in [
            ("ms", "duration", 1_800_000),
            ("duration", "duration", 1_800_000),
            ("frame", "duration", 1_800_000),
            ("count", "count", 1_000_000),
            ("records", "count", 1_000_000),
            ("bytes", "bytes", 1_073_741_824),
        ] {
            if let Some(number) = data.get(name).and_then(Value::as_u64).filter(|n| *n <= max) {
                value[key] = json!(number);
            }
        }
    }
    Some(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scoped_operations_cannot_cross_recordings() {
        let owner = "test.correlation";
        set(owner, true);
        let a = Trace::start(owner, Some(3), false).unwrap();
        let b = Trace::start(owner, None, false).unwrap();
        let child = next(&a.run).unwrap();
        assert_ne!(a.op, b.op);
        assert_ne!(a.op, child);
        let event = a.payload(owner, Some(child), "INPUT", None, None).unwrap();
        assert_eq!(event["parent"], a.op);
        assert_eq!(event["context"], 3);
        let event = a
            .payload(
                owner,
                None,
                "ERROR",
                Some(ErrorCode::Deadline.runtime_code()),
                Some(8),
            )
            .unwrap();
        assert_eq!(event["code"], "deadline");
        assert_eq!(result_stage(Some(ErrorCode::Rejected), true), "ERROR");
        assert_eq!(result_stage(Some(ErrorCode::Deadline), true), "UNCERTAIN");
        assert_eq!(result_stage(Some(ErrorCode::Deadline), false), "ERROR");
        assert_eq!(event["op"], a.op);
        set(owner, false);
        set(owner, true);
        assert!(a.payload(owner, None, "REPLY", None, None).is_none());
        set(owner, false);
    }

    #[test]
    fn diagnostics_only_project_registered_measurements() {
        let private = json!({"ms": 42, "bytes": "private", "url": "private", "count": -1});
        assert_eq!(project("PAGE", "private", Some(&private)), None);
        assert_eq!(
            project("PAGE", "input.timing", Some(&private)),
            Some(json!({"layer":"PAGE","stage":"INPUT","duration":42}))
        );
    }
}
