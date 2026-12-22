//! The JNI binding of the Android shell's `NativeBridge`: the two native methods, and the event
//! sink and logger that call back into Java and logcat.
use moksha_host::{EventSink, Level, Logger, dispatch, start};
use jni::{
    EnvUnowned, JavaVM, jni_sig, jni_str,
    objects::{Global, JClass, JString, JValue},
};
use std::sync::Arc;

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_NativeBridge_dispatch<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    event: JString<'local>,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> { JString::from_str(env, dispatch(&event.to_string())) })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

mod local;
mod service;
use local::guarded_request;

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_RendererBridge_exchange<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
    message: JString<'local>,
    started: i64,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> {
            let response = guarded_request(|| moksha_host::embedded(
                &handle.to_string(), &message.to_string(), started.max(0) as u64));
            JString::from_str(env, response)
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_RendererBridge_attached<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
) -> i32 {
    unowned.with_env(|_| -> jni::errors::Result<_> {
        Ok(i32::from(moksha_host::renderer_attached(&handle.to_string())))
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_runtime_RendererBridge_observe<'local>(
    mut unowned: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: JString<'local>,
    context: JString<'local>,
    message: JString<'local>,
) -> JString<'local> {
    unowned.with_env(|env| -> jni::errors::Result<_> {
        let response = guarded_request(|| moksha_host::observe_browser(
            &handle.to_string(), &context.to_string(), &message.to_string()));
        JString::from_str(env, response)
    }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Starts the worker threads once per process. Returns "ok" or an error message.
#[unsafe(no_mangle)]
pub extern "system" fn Java_computer_nirvana_moksha_NativeBridge_configureStorage<'local>(
    mut unowned: EnvUnowned<'local>,
    class: JClass<'local>,
    directory: JString<'local>,
) -> JString<'local> {
    unowned
        .with_env(|env| -> jni::errors::Result<_> {
            let sink = || -> Result<Arc<dyn EventSink>, String> {
                let vm = env.get_java_vm().map_err(|e| e.to_string())?;
                let bridge = env.new_global_ref(&class).map_err(|e| e.to_string())?;
                Ok(Arc::new(Bridge { vm, bridge }))
            };
            let message = match sink().and_then(|sink| start(&std::path::PathBuf::from(directory.to_string()), sink, Arc::new(Logcat))) {
                Ok(()) => "ok".into(),
                Err(e) => e,
            };
            JString::from_str(env, message)
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// Delivers worker results to the static `NativeBridge` methods. It holds only a VM handle and
/// the bridge class, never an Activity.
struct Bridge {
    vm: JavaVM,
    bridge: Global<JClass<'static>>,
}

impl Bridge {
    fn call(&self, method: &'static jni::strings::JNIStr, json: String) {
        let _ = self.vm.attach_current_thread(|env| -> jni::errors::Result<()> {
            let value = JString::from_str(env, json)?;
            env.call_static_method(&*self.bridge, method, jni_sig!("(Ljava/lang/String;)V"), &[JValue::Object(value.as_ref())])?;
            Ok(())
        });
    }
}

impl EventSink for Bridge {
    fn diagnostic(&self, json: String) {
        self.call(jni_str!("onDiagnostic"), json);
    }
    fn storage_result(&self, json: String) {
        self.call(jni_str!("onStorageResult"), json);
    }
    fn servelet_result(&self, json: String) {
        self.call(jni_str!("onServeletResult"), json);
    }
}

/// Writes servelet lines to logcat under the tag `servelet` in debug builds on Android; release
/// builds and other targets drop them.
struct Logcat;

impl Logger for Logcat {
    #[cfg(all(target_os = "android", debug_assertions))]
    fn servelet_line(&self, level: Level, line: &str) {
        use std::ffi::{CString, c_char, c_int};
        #[link(name = "log")]
        unsafe extern "C" {
            fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
        }
        // android/log.h priorities: DEBUG 3, INFO 4, WARN 5, ERROR 6.
        let priority = match level {
            Level::Debug => 3,
            Level::Info => 4,
            Level::Warn => 5,
            Level::Error => 6,
        };
        let Ok(text) = CString::new(line.replace('\0', " ")) else { return };
        // SAFETY: both pointers are NUL-terminated strings that outlive the call.
        unsafe { __android_log_write(priority, c"servelet".as_ptr(), text.as_ptr()) };
    }

    #[cfg(not(all(target_os = "android", debug_assertions)))]
    fn servelet_line(&self, _level: Level, _line: &str) {}
}
