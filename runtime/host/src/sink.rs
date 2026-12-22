//! How the host reaches the runtime that embeds it. The worker threads answer through an
//! `EventSink`; servelets write their log lines through a `Logger`. Each runtime implements both:
//! Android calls the shell's static Java methods and writes to logcat.
use moksha_contracts::ShellEvent;
pub use moksha_servelet_runtime::Level;

/// Receives the JSON the worker threads produce, on those threads. Implementations hand it to the
/// runtime's UI thread, which relays it back through `dispatch` where an event needs an answer.
pub trait EventSink: Send + Sync {
    /// A storage job finished: the JSON of its completion.
    fn storage_result(&self, json: String);
    /// Nonblocking delivery of a schema-projected diagnostic to the local run.
    fn diagnostic(&self, _json: String) {}
    /// A servelet answered, or the store or the debug log has a shell event: its JSON.
    fn servelet_result(&self, json: String);
}

/// Receives each line a servelet logs, already prefixed with `<servelet id>@<module hash prefix>: `,
/// and the worker's own lines about servelets.
pub trait Logger: Send + Sync {
    fn servelet_line(&self, level: Level, line: &str);
}

/// Encodes a shell event and hands it to the sink's servelet channel.
pub(crate) fn deliver(sink: &dyn EventSink, event: &ShellEvent) {
    if let Ok(encoded) = serde_json::to_string(event) {
        sink.servelet_result(encoded);
    }
}
