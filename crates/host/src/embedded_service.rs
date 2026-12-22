//! One installation-local module per service worker. Dropping an idle worker
//! releases the interpreter and SQLite connection. The APK supplies the code.
use moksha_servelet_runtime::{Level, Limits, Request, Servelet};
use serde::Deserialize;
use serde_json::{Value, json};
use std::sync::{
    Arc,
    atomic::{AtomicU32, Ordering},
};
use std::{cell::RefCell, path::Path};

struct Instance {
    database: String,
    module: Servelet,
    errors: Arc<AtomicU32>,
}

thread_local! {
    static ACTIVE: RefCell<Option<Instance>> = const { RefCell::new(None) };
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Input {
    method: String,
    path: String,
    body: Option<Value>,
}

const ERROR: &str = r#"{"transportError":"serviceFailure"}"#;

/// An empty module means consult the worker cache. Only a cache miss can
/// request code. Never retry a request after entering the module.
pub fn request(database: String, caller: String, raw: String, wasm: &[u8]) -> String {
    let Ok(input) = serde_json::from_str::<Input>(&raw) else {
        return ERROR.into();
    };
    if !matches!(
        input.method.as_str(),
        "GET" | "POST" | "PUT" | "PATCH" | "DELETE"
    ) || !input.path.starts_with('/')
        || input.path.starts_with("//")
        || input.path.contains(['#', '\\'])
        || input.path.chars().any(char::is_control)
        || input.path.len() > 8192
    {
        return ERROR.into();
    }
    ACTIVE.with_borrow_mut(|slot| {
        if slot.as_ref().is_none_or(|old| old.database != database) {
            if wasm.is_empty() {
                return r#"{"load":true}"#.into();
            }
            *slot = None;
            let errors = Arc::new(AtomicU32::new(0));
            let counter = Arc::clone(&errors);
            let Ok(module) = Servelet::open_with_log(
                wasm,
                Path::new(&database),
                Limits::default(),
                Box::new(move |level, _| {
                    if matches!(level, Level::Error) {
                        counter.fetch_add(1, Ordering::Relaxed);
                    }
                }),
            ) else {
                return ERROR.into();
            };
            *slot = Some(Instance {
                database,
                module,
                errors,
            });
        }
        let Some(instance) = slot else {
            return ERROR.into();
        };
        let result = instance.module.handle(&Request {
            method: input.method,
            path: input.path,
            body: input.body,
            caller,
        });
        match result {
            Ok(response) => json!({
                "status": response.status, "body": response.body,
                "guestErrors": instance.errors.swap(0, Ordering::Relaxed).min(1024)
            })
            .to_string(),
            Err(_) => {
                *slot = None;
                ERROR.into()
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn module_only_requested_for_local_calls_without_caller_override() {
        let call = |raw: &str| request("test".into(), "sample".into(), raw.into(), &[]);
        assert_eq!(
            call(r#"{"method":"GET","path":"/health"}"#),
            r#"{"load":true}"#
        );
        assert_eq!(call(r#"{"method":"GET","path":"//site"}"#), ERROR);
        assert_eq!(
            call(r#"{"method":"GET","path":"/","caller":"other"}"#),
            ERROR
        );
    }
}
