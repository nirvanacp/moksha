use crate::storage::{Database, StorageError, completion};
use moksha_contracts::{ErrorCode, StorageJob};
use crate::sink::EventSink;
use std::{
    panic::{AssertUnwindSafe, catch_unwind},
    path::PathBuf,
    sync::{
        Arc, OnceLock,
        mpsc::{SyncSender, sync_channel},
    },
};

// Process lifetime. The worker owns only the sink, never anything of the UI.
static JOBS: OnceLock<SyncSender<StorageJob>> = OnceLock::new();
pub fn initialized() -> bool {
    JOBS.get().is_some()
}
pub fn start(path: PathBuf, sink: Arc<dyn EventSink>) -> std::result::Result<(), String> {
    if initialized() {
        return Ok(());
    }
    let (sender, receiver) = sync_channel::<StorageJob>(64);
    std::thread::Builder::new()
        .name("moksha-sqlite".into())
        .spawn(move || {
            let mut database = None;
            for job in receiver {
                let result = catch_unwind(AssertUnwindSafe(|| {
                    if database.is_none() {
                        database = Some(Database::open(&path)?);
                    }
                    database.as_mut().expect("initialized database").execute(
                        &job.applet_id,
                        1,
                        &job.operation,
                    )
                }))
                .unwrap_or_else(|_| {
                    Err(StorageError {
                        code: ErrorCode::StorageFailure,
                        message: "Storage worker failed; reread before retrying".into(),
                    })
                });
                let completion = completion(&job, result);
                if let Ok(encoded) = serde_json::to_string(&completion) {
                    sink.storage_result(encoded);
                }
            }
            // Receiver shutdown releases the connection and the sink.
        })
        .map_err(|e| e.to_string())?;
    JOBS.set(sender)
        .map_err(|_| "Storage worker already configured".into())
}
pub fn submit(job: StorageJob) -> bool {
    JOBS.get().is_some_and(|q| q.try_send(job).is_ok())
}
