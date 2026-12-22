//! Client-owned persistence and local services. No renderer allocation or dispatch.
use jni::{EnvUnowned, objects::{JClass, JString}};

pub(crate) fn guarded_request(call: impl FnOnce() -> String) -> String {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(call))
        .unwrap_or_else(|_| r#"{"transportError":"serviceFailure"}"#.into())
}

#[cfg(test)]
#[test]
fn panic_stays_inside_transport() {
    assert_eq!(guarded_request(|| panic!("forced")), r#"{"transportError":"serviceFailure"}"#);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_RendererBridge_clock(
    _env: EnvUnowned<'_>, _class: JClass<'_>,
) -> i64 {
    std::panic::catch_unwind(moksha_host::renderer_clock).unwrap_or_default() as i64
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_ReceiptStore_record<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    command: JString<'local>,
) -> JString<'local> {
    unowned.with_env(|env| -> jni::errors::Result<_> {
        let response = guarded_request(|| moksha_host::receipts::request(
            std::path::Path::new(&path.to_string()), &command.to_string()));
        JString::from_str(env, response)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_AppDocuments_record<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    applet: JString<'local>,
    command: JString<'local>,
) -> JString<'local> {
    unowned.with_env(|env| -> jni::errors::Result<_> {
        let response = guarded_request(|| moksha_host::embedded_docs::request(
            std::path::Path::new(&path.to_string()), &applet.to_string(), &command.to_string()));
        JString::from_str(env, response)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_PackagedServelet_request<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    database: JString<'local>,
    caller: JString<'local>,
    raw: JString<'local>,
    module: jni::objects::JByteArray<'local>,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> {
            let bytes = env.convert_byte_array(&module)?;
            let response = guarded_request(|| {
                moksha_host::embedded_service::request(
                    database.to_string(),
                    caller.to_string(),
                    raw.to_string(),
                    &bytes,
                )
            });
            JString::from_str(env, response)
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}
