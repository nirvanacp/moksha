//! Project host and page events into the Android run journal. No raw event,
//! website identity, applet-provided time or arbitrary field crosses the sink.
use crate::sink::EventSink;
use moksha_contracts::LogEntry;
use serde_json::{Value, json};
use std::{
    collections::BTreeSet,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

static ENABLED: AtomicBool = AtomicBool::new(false);
static APPLETS: Mutex<BTreeSet<String>> = Mutex::new(BTreeSet::new());
static DELIVERY: OnceLock<Arc<dyn EventSink>> = OnceLock::new();

pub fn on(applet_id: &str) -> bool {
    ENABLED.load(Ordering::Relaxed)
        && APPLETS
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .contains(applet_id)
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
        applets.insert(applet_id.into());
    } else {
        applets.remove(applet_id);
    }
    ENABLED.store(!applets.is_empty(), Ordering::Relaxed);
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
        send(applet, "UI", event, Some(json!({"duration":body["elapsedMs"]})));
    }
}

pub fn document(applet_id: &str, src: &str, entries: Vec<LogEntry>) {
    let layer = if src == "client" { "UI" } else { "PAGE" };
    for entry in entries.into_iter().take(200) {
        send(applet_id, layer, &entry.ev, entry.d);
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
    fn diagnostics_only_project_registered_measurements() {
        let private = json!({"ms": 42, "bytes": "private", "url": "private", "count": -1});
        assert_eq!(project("PAGE", "private", Some(&private)), None);
        assert_eq!(
            project("PAGE", "input.timing", Some(&private)),
            Some(json!({"layer":"PAGE","stage":"INPUT","duration":42}))
        );
    }
}
