//! The renderer calls of Moksha's shared runtime service. Its class has its own symbols because
//! the manager also packages the Standalone session classes, which own `RendererBridge`.
use crate::local::guarded_request;
use jni::{
    EnvUnowned,
    objects::{JClass, JString},
};

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_service_Renderer_clock(
    _env: EnvUnowned<'_>,
    _class: JClass<'_>,
) -> i64 {
    std::panic::catch_unwind(moksha_host::renderer_clock).unwrap_or_default() as i64
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_service_Renderer_exchange<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
    message: JString<'local>,
    started: i64,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> {
            let response = guarded_request(|| {
                moksha_host::embedded(
                    &handle.to_string(),
                    &message.to_string(),
                    started.max(0) as u64,
                )
            });
            JString::from_str(env, response)
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_service_Renderer_attached<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
) -> i32 {
    unowned
        .with_env(|_| -> jni::errors::Result<_> {
            Ok(i32::from(moksha_host::renderer_attached(
                &handle.to_string(),
            )))
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_service_Renderer_observe<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
    context: JString<'local>,
    message: JString<'local>,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> {
            let response = guarded_request(|| {
                moksha_host::observe_browser(
                    &handle.to_string(),
                    &context.to_string(),
                    &message.to_string(),
                )
            });
            JString::from_str(env, response)
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}
