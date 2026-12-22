mod activity;
mod applets;
mod compat;
mod contexts;
mod debug_log;
mod dialogs;
mod documents;
mod endpoints;
mod fetch;
mod files;
mod flows;
mod github;
mod gitlab;
mod history;
mod host;
mod imports;
mod journal;
mod outbound;
mod presentation;
mod projection;
pub mod embedded_docs;
pub mod embedded_service;
pub mod receipts;
mod remote;
mod rowstore;
mod rpc;
mod semver;
mod servelets;
mod services;
mod sink;
mod source;
mod storage;
mod storage_worker;
mod store;
mod streams;
mod transfers;
mod watches;
mod web_feeds;
mod writer;

use moksha_contracts::{ShellCommand, ShellEvent};
use host::Host;
pub use sink::{EventSink, Level, Logger};
use std::{
    cell::RefCell,
    panic::{AssertUnwindSafe, catch_unwind},
    path::Path,
    sync::Arc,
};

// All dispatch calls come from the runtime's UI thread, which owns the host.
thread_local! {
    static HOST: RefCell<Host> = RefCell::new(Host::default());
    // Shell restart and embedded renderer retirement are independent.
    static EMBEDDED: RefCell<endpoints::Registry> = RefCell::new(endpoints::Registry::default());
}

fn with_renderer(handle: &str, run: impl FnOnce(&mut endpoints::Registry) -> String) -> String {
    EMBEDDED.with(|cell| {
        let mut registry = cell.borrow_mut();
        catch_unwind(AssertUnwindSafe(|| run(&mut registry))).unwrap_or_else(|_| {
            // Never reuse a client whose transition was interrupted.
            registry.retire(&endpoints::Endpoint::Embedded(handle.into()));
            r#"{"transportError":"contextReplaced"}"#.into()
        })
    })
}

pub use host::mono_ms as renderer_clock;

/// Trusted embedded runtime calls only. A website has no access to this binding.
/// The native handle stays in the binding, separate from renderer request JSON.
pub fn embedded(handle: &str, message: &str, started: u64) -> String {
    use endpoints::{Endpoint, Policy};
    use moksha_contracts::wire::decode_applet;
    with_renderer(handle, |registry| {
        let result = if handle.is_empty() {
            decode_applet(message.as_bytes()).and_then(Policy::try_from).and_then(|p| registry.attach(p))
        } else if message.is_empty() {
            registry.retire(&Endpoint::Embedded(handle.into()));
            return String::new();
        } else {
            registry.request(&Endpoint::Embedded(handle.into()), message, started)
        };
        result.unwrap_or_else(|code| serde_json::json!({"transportError":code}).to_string())
    })
}

/// Only the owning worker may inspect its thread-local registry.
pub fn renderer_attached(handle: &str) -> bool {
    EMBEDDED.with(|cell| cell.borrow().connected(&endpoints::Endpoint::Embedded(handle.into())))
}

/// Reports originate in the browser driver, never the renderer RPC.
pub fn observe_browser(handle: &str, context: &str, observation: &str) -> String {
    with_renderer(handle, |registry| {
        let key = endpoints::Endpoint::Embedded(handle.into());
        registry.report(&key, context, observation)
            .unwrap_or_else(|code| serde_json::json!({"transportError":code}).to_string())
    })
}

/// Handles one shell event, as JSON, and answers the JSON of the shell commands it produces. A
/// failed event becomes a `showError` command; a panic resets the host, attached to the same files.
pub fn dispatch(input: &str) -> String {
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let event: ShellEvent = serde_json::from_str(input).map_err(|e| format!("Invalid shell event: {e}"))?;
        HOST.with(|host| host.borrow_mut().dispatch(event))
    }));
    let commands = match outcome {
        Ok(Ok(commands)) => commands,
        Ok(Err(message)) => vec![ShellCommand::ShowError { applet_id: None, message }],
        Err(_) => {
            // A panic may leave the host half-updated: start over, attached to the same files.
            HOST.with(|host| {
                let mut host = host.borrow_mut();
                let attach = host.files_dir.as_ref().map(|dir| ShellEvent::Attach {
                    files_dir: dir.to_string_lossy().into_owned(),
                    cache_dir: host.cache_dir.as_ref().map(|d| d.to_string_lossy().into_owned()).unwrap_or_default(),
                    debuggable: host.debuggable,
                    activity_off: host.activity_off,
                    light_off: host.light_off,
                    store_off: host.store_off,
                    website_first: host.website_first,
                    light_registry: host.light_registry,
                    device: host.device.clone(),
                });
                *host = Host::default();
                if let Some(attach) = attach {
                    let _ = catch_unwind(AssertUnwindSafe(|| host.dispatch(attach)));
                }
            });
            vec![ShellCommand::ShowError { applet_id: None, message: "Native host failed. Restart Moksha.".into() }]
        }
    };
    serde_json::to_string(&commands)
        .unwrap_or_else(|_| "[{\"type\":\"showError\",\"message\":\"Native response encoding failed\"}]".into())
}

/// Starts the worker threads once per process, for the app's files directory `dir`: storage in
/// `hacklet.sqlite3`, servelets under `servelets/`, the watch store under `applets/`, and the
/// debug log's answers. A worker already running is left as it is. They answer through `sink`;
/// servelet log lines go to `logger`.
pub fn start(dir: &Path, sink: Arc<dyn EventSink>, logger: Arc<dyn Logger>) -> Result<(), String> {
    catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        if !storage_worker::initialized() {
            storage_worker::start(dir.join("hacklet.sqlite3"), sink.clone())?;
        }
        if !servelets::initialized() {
            servelets::start(dir.join("servelets"), sink.clone(), logger)?;
        }
        if !store::initialized() {
            // The host never changes its limits, so the default is the limit it uses.
            store::start(dir.join("applets"), moksha_contracts::Limits::default().document_ready_ms, sink.clone())?;
        }
        if !debug_log::delivers() {
            debug_log::set_delivery(sink);
        }
        Ok(())
    }))
    .unwrap_or_else(|_| Err("Storage initialization failed".into()))
}
