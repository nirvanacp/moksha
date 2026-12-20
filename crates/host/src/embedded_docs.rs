//! App-owned documents. The Android transport dispatches these on its disk executor
//! after the window registry has checked session, capability and deadline.
use crate::storage::{Database, StorageError};
use moksha_contracts::{
    ErrorCode, StorageBatch, StorageCheck, StorageKey, StorageOperation, StoragePut,
    generated::{FailureCode as Fault, Write},
    wire,
};
use serde_json::{Value, json};
use std::path::Path;

fn failure(error: StorageError) -> Fault {
    match error.code {
        ErrorCode::InvalidArgument => Fault::InvalidInput,
        ErrorCode::QuotaExceeded => Fault::Overload,
        _ => Fault::ServiceFailure,
    }
}

fn execute(path: &Path, applet: &str, request: &Value) -> Result<Value, Fault> {
    let body = &request["body"];
    let key = StorageKey {
        collection: body["collection"]
            .as_str()
            .ok_or(Fault::InvalidInput)?
            .to_owned(),
        key: body["key"].as_str().ok_or(Fault::InvalidInput)?.to_owned(),
    };
    let mut db = Database::open(path).map_err(failure)?;
    let get = |db: &mut Database| -> Result<Value, Fault> {
        let (data, _) = db
            .execute(applet, 1, &StorageOperation::Get(key.clone()))
            .map_err(failure)?;
        let doc = &data["document"];
        Ok(if doc.is_null() {
            json!({"revision":null})
        } else {
            json!({"revision":doc["revision"].to_string(),"value":doc["value"]})
        })
    };
    match request["operation"].as_str() {
        Some("storageGet") => get(&mut db),
        Some("storagePut") => {
            let put: Write =
                serde_json::from_value(body.clone()).map_err(|_| Fault::InvalidInput)?;
            let expected_revision = put
                .expected_revision
                .map(|s| s.parse())
                .transpose()
                .map_err(|_| Fault::InvalidInput)?;
            let batch = StorageBatch {
                checks: vec![StorageCheck {
                    collection: key.collection.clone(),
                    key: key.key.clone(),
                    expected_revision,
                }],
                puts: vec![StoragePut {
                    collection: put.collection,
                    key: put.key,
                    value: put.value,
                }],
                ..Default::default()
            };
            match db.execute(applet, 1, &StorageOperation::Commit(batch)) {
                Ok((data, _)) => Ok(json!({"revision":data["namespaceRevision"].to_string()})),
                Err(error) if matches!(error.code, ErrorCode::Conflict) => {
                    let current = get(&mut db)?;
                    let mut conflict = json!({"code":"conflict","recovery":"reconcile"});
                    if !current["revision"].is_null() {
                        conflict["currentRevision"] = current["revision"].clone();
                    }
                    Ok(conflict)
                }
                Err(error) => Err(failure(error)),
            }
        }
        _ => Err(Fault::Unavailable),
    }
}

pub fn request(path: &Path, applet: &str, frame: &str) -> String {
    let result = wire::decode_frame(frame.as_bytes()).and_then(|decoded| {
        if decoded["kind"] != "request" {
            return Err(Fault::InvalidInput);
        }
        execute(path, applet, &decoded)
    });
    result
        .unwrap_or_else(|code| json!({"code":code,"recovery":"none"}))
        .to_string()
}
