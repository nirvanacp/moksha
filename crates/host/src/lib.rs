mod activity;
mod applets;
mod compat;
mod contexts;
mod debug_log;
mod dialogs;
mod documents;
mod fetch;
mod files;
mod flows;
mod github;
mod gitlab;
mod host;
mod imports;
mod journal;
mod outbound;
mod projection;
mod remote;
mod rpc;
mod semver;
mod servelets;
mod services;
mod sink;
mod source;
mod storage;
mod storage_worker;
mod store;
mod transfers;
mod watches;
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
}

/// Handles one shell event, as JSON, and answers the JSON of the shell commands it produces. A
/// failed event becomes a `showError` command; a panic resets the host, attached to the same files.
pub fn dispatch(input: &str) -> String {
    dispatch_with(|| serde_json::from_str(input))
}

/// The shell already has the payload as a string. Decode only the shell-owned view reference.
pub fn dispatch_document_message(view_json: &str, payload: String) -> String {
    dispatch_with(|| Ok(ShellEvent::DocumentMessage { view: serde_json::from_str(view_json)?, payload }))
}

fn dispatch_with(decode: impl FnOnce() -> serde_json::Result<ShellEvent>) -> String {
    let outcome = catch_unwind(AssertUnwindSafe(|| {
        let event = decode().map_err(|e| format!("Invalid shell event: {e}"))?;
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
