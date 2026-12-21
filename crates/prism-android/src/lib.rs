//! Android JNI bridge (`libprism_android.so`) exposing `prism-core`, `prism-video`,
//! `prism-torrent`, and `prism-send` to Kotlin (`dev.prism.manager.core.PrismBridge`).

mod dispatch;

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, OnceLock};

use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{Global, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jlong};
use jni::{EnvUnowned, JavaVM, jni_sig, jni_str};
use parking_lot::Mutex;
use prism_core::manager::{Core, CoreOptions};
use prism_send::{SendConfig, SendEvent, SendService};
use prism_video::android::{AndroidToolRunner, ToolOutput};
use prism_video::{CancellationToken, Tool, VideoError};
use tokio::runtime::Runtime;
use tokio::sync::mpsc::UnboundedSender;

pub(crate) struct AndroidApp {
    #[allow(dead_code)]
    pub rt: Runtime,
    pub core: Core,
    pub send: Arc<SendService>,
    pub vm: Option<JavaVM>,
    pub bridge: Option<Arc<Global<JObject<'static>>>>,
}

static APP: OnceLock<Arc<AndroidApp>> = OnceLock::new();
static STREAM_LINES: OnceLock<Mutex<HashMap<i64, UnboundedSender<(bool, String)>>>> =
    OnceLock::new();
static NEXT_CALL_ID: AtomicI64 = AtomicI64::new(1);

fn stream_map() -> &'static Mutex<HashMap<i64, UnboundedSender<(bool, String)>>> {
    STREAM_LINES.get_or_init(|| Mutex::new(HashMap::new()))
}

struct JniToolRunner {
    vm: JavaVM,
    bridge: Arc<Global<JObject<'static>>>,
}

fn tool_name(tool: Tool) -> &'static str {
    tool.name()
}

impl AndroidToolRunner for JniToolRunner {
    fn is_available(&self, tool: Tool) -> bool {
        let name = tool_name(tool);
        self.vm
            .attach_current_thread(|env| -> Result<bool, jni::errors::Error> {
                let jname = JString::from_str(env, name)?;
                let res = env.call_method(
                    self.bridge.as_ref(),
                    jni_str!("isToolAvailable"),
                    jni_sig!("(Ljava/lang/String;)Z"),
                    &[JValue::Object(jname.as_ref())],
                )?;
                res.z()
            })
            .unwrap_or(false)
    }

    fn version(&self, tool: Tool) -> Option<String> {
        let name = tool_name(tool);
        self.vm
            .attach_current_thread(|env| -> Result<Option<String>, jni::errors::Error> {
                let jname = JString::from_str(env, name)?;
                let res = env
                    .call_method(
                        self.bridge.as_ref(),
                        jni_str!("toolVersion"),
                        jni_sig!("(Ljava/lang/String;)Ljava/lang/String;"),
                        &[JValue::Object(jname.as_ref())],
                    )?
                    .l()?;
                if res.is_null() {
                    return Ok(None);
                }
                let js = env.cast_local::<JString>(res)?;
                let s = js.try_to_string(env)?;
                Ok((!s.trim().is_empty()).then_some(s))
            })
            .ok()
            .flatten()
    }

    fn run_capture(
        &self,
        tool: Tool,
        args: &[String],
        timeout_secs: u64,
    ) -> prism_video::Result<ToolOutput> {
        let name = tool_name(tool);
        let args_json =
            serde_json::to_string(args).map_err(|e| VideoError::Other(e.to_string()))?;
        let raw = self
            .vm
            .attach_current_thread(|env| -> Result<String, jni::errors::Error> {
                let jname = JString::from_str(env, name)?;
                let jargs = JString::from_str(env, &args_json)?;
                let res = env
                    .call_method(
                        self.bridge.as_ref(),
                        jni_str!("runToolCapture"),
                        jni_sig!("(Ljava/lang/String;Ljava/lang/String;J)Ljava/lang/String;"),
                        &[
                            JValue::Object(jname.as_ref()),
                            JValue::Object(jargs.as_ref()),
                            JValue::Long(timeout_secs as jlong),
                        ],
                    )?
                    .l()?;
                let js = env.cast_local::<JString>(res)?;
                js.try_to_string(env)
            })
            .map_err(|e| VideoError::Other(format!("JNI tool capture failed: {e}")))?;

        #[derive(serde::Deserialize)]
        struct WireOutput {
            code: i32,
            stdout: String,
            stderr: String,
        }
        let parsed: WireOutput =
            serde_json::from_str(&raw).map_err(|e| VideoError::Other(e.to_string()))?;
        Ok(ToolOutput {
            code: parsed.code,
            stdout: parsed.stdout,
            stderr: parsed.stderr,
        })
    }

    fn run_streaming(
        &self,
        tool: Tool,
        args: &[String],
        on_line: Box<dyn Fn(bool, String) + Send + Sync>,
        cancel: CancellationToken,
    ) -> prism_video::Result<i32> {
        let call_id = NEXT_CALL_ID.fetch_add(1, Ordering::Relaxed);
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel::<(bool, String)>();
        stream_map().lock().insert(call_id, tx);

        let forward = std::thread::spawn(move || {
            while let Some((is_err, line)) = rx.blocking_recv() {
                on_line(is_err, line);
            }
        });

        let cancel_vm = self.vm.clone();
        let cancel_bridge = self.bridge.clone();
        let cancel_done = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let cancel_done_flag = cancel_done.clone();
        let cancel_watcher = std::thread::spawn(move || {
            while !cancel_done_flag.load(Ordering::Relaxed) {
                if cancel.is_cancelled() {
                    let _ = cancel_vm.attach_current_thread(|env| -> Result<(), jni::errors::Error> {
                        env.call_method(
                            cancel_bridge.as_ref(),
                            jni_str!("cancelTool"),
                            jni_sig!("(J)V"),
                            &[JValue::Long(call_id)],
                        )?;
                        Ok(())
                    });
                    break;
                }
                std::thread::sleep(std::time::Duration::from_millis(120));
            }
        });

        let name = tool_name(tool);
        let args_json =
            serde_json::to_string(args).map_err(|e| VideoError::Other(e.to_string()))?;
        let res = self.vm.attach_current_thread(|env| -> Result<i32, jni::errors::Error> {
            let jname = JString::from_str(env, name)?;
            let jargs = JString::from_str(env, &args_json)?;
            let out = env.call_method(
                self.bridge.as_ref(),
                jni_str!("runToolStreaming"),
                jni_sig!("(Ljava/lang/String;Ljava/lang/String;J)I"),
                &[
                    JValue::Object(jname.as_ref()),
                    JValue::Object(jargs.as_ref()),
                    JValue::Long(call_id),
                ],
            )?;
            out.i()
        });

        cancel_done.store(true, Ordering::Relaxed);
        stream_map().lock().remove(&call_id);
        let _ = forward.join();
        let _ = cancel_watcher.join();

        res.map_err(|e| VideoError::Other(format!("JNI tool streaming failed: {e}")))
    }
}

fn emit_json(vm: &JavaVM, bridge: &Global<JObject<'static>>, method: &jni::strings::JNIStr, json: &str) {
    let _ = vm.attach_current_thread(|env| -> Result<(), jni::errors::Error> {
        let jstr = JString::from_str(env, json)?;
        env.call_method(
            bridge,
            method,
            jni_sig!("(Ljava/lang/String;)V"),
            &[JValue::Object(jstr.as_ref())],
        )?;
        Ok(())
    });
}

pub(crate) fn send_config(core: &Core) -> SendConfig {
    let s = core.settings();
    SendConfig {
        alias: s.send.alias.clone(),
        port: prism_send::proto::DEFAULT_PORT,
        data_dir: core.data_dir().to_path_buf(),
        folder: s.send.receive_dir(&s.downloads),
        pin: Some(s.send.pin.trim().to_string()).filter(|p| !p.is_empty()),
        favourites: s
            .send
            .favourites
            .iter()
            .map(|f| f.fingerprint.clone())
            .collect(),
        fast: s.send.fast,
        loopback: false,
    }
}

fn init_tracing() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        let filter = tracing_subscriber::EnvFilter::try_from_default_env()
            .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info,librqbit=warn"));
        let _ = tracing_subscriber::fmt()
            .with_env_filter(filter)
            .with_ansi(false)
            .try_init();
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_prism_manager_core_PrismBridge_nativeInit<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    context: JObject<'local>,
    bridge: JObject<'local>,
    data_dir: JString<'local>,
    cache_dir: JString<'local>,
    download_dir: JString<'local>,
) {
    let outcome = unowned_env.with_env(|env| -> Result<(), jni::errors::Error> {
        init_tracing();
        let data_dir_str = data_dir.try_to_string(env)?;
        let cache_dir_str = cache_dir.try_to_string(env)?;
        let download_dir_str = download_dir.try_to_string(env)?;

        // SAFETY: Environment variables are initialized once before worker threads spawn.
        unsafe {
            std::env::set_var("PRISM_DATA_DIR", &data_dir_str);
            std::env::set_var("PRISM_DOWNLOAD_DIR", &download_dir_str);
            std::env::set_var("TMPDIR", &cache_dir_str);
            std::env::set_var("HOME", &data_dir_str);
            std::env::set_var("XDG_CACHE_HOME", &cache_dir_str);
        }

        #[cfg(target_os = "android")]
        {
            if let Err(e) = rustls_platform_verifier::android::init_with_env(env, context) {
                tracing::warn!("rustls_platform_verifier init_with_env failed: {e}");
                if env.exception_check() {
                    env.exception_describe();
                    env.exception_clear();
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        let _ = context;

        if APP.get().is_some() {
            return Ok(());
        }

        let vm = env.get_java_vm()?;
        let bridge_global = Arc::new(env.new_global_ref(&bridge)?);

        prism_video::android::register_runner(Arc::new(JniToolRunner {
            vm: vm.clone(),
            bridge: bridge_global.clone(),
        }));

        {
            let vm_wake = vm.clone();
            let bridge_wake = bridge_global.clone();
            prism_core::platform::set_keep_awake_hook(Arc::new(move |on| {
                let _ = vm_wake.attach_current_thread(|env| -> Result<(), jni::errors::Error> {
                    env.call_method(
                        bridge_wake.as_ref(),
                        jni_str!("onKeepAwake"),
                        jni_sig!("(Z)V"),
                        &[JValue::Bool(jboolean::from(on))],
                    )?;
                    Ok(())
                });
            }));
        }

        let rt = match tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .thread_name("prism-rt")
            .build()
        {
            Ok(rt) => rt,
            Err(e) => {
                let _ = env.throw_new(
                    jni_str!("java/lang/RuntimeException"),
                    jni::strings::JNIString::from(format!("Failed to create Tokio runtime: {e}")),
                );
                return Err(jni::errors::Error::JavaException);
            }
        };

        let core = match rt.block_on(Core::start(CoreOptions {
            data_dir: PathBuf::from(&data_dir_str),
            ipc: false,
            clipboard: false,
        })) {
            Ok(core) => core,
            Err(e) => {
                let _ = env.throw_new(
                    jni_str!("java/lang/RuntimeException"),
                    jni::strings::JNIString::from(format!("Failed to start Prism core: {e:#}")),
                );
                return Err(jni::errors::Error::JavaException);
            }
        };

        // Ensure Android default download dir is used on first run if still pointing elsewhere.
        if core.settings().downloads.default_dir == PathBuf::from(".") {
            let _ = core.update_settings(&serde_json::json!({
                "downloads": { "defaultDir": download_dir_str }
            }));
        }

        let send = Arc::new(SendService::new());
        let app = Arc::new(AndroidApp {
            rt,
            core: core.clone(),
            send: send.clone(),
            vm: Some(vm.clone()),
            bridge: Some(bridge_global.clone()),
        });

        if APP.set(app.clone()).is_ok() {
            // CoreEvent forwarder
            let mut core_rx = core.subscribe();
            let vm_c = vm.clone();
            let br_c = bridge_global.clone();
            app.rt.spawn(async move {
                use tokio::sync::broadcast::error::RecvError;
                loop {
                    match core_rx.recv().await {
                        Ok(ev) => {
                            if let Ok(json) = serde_json::to_string(&ev) {
                                emit_json(&vm_c, &br_c, jni_str!("onCoreEvent"), &json);
                            }
                        }
                        Err(RecvError::Lagged(_)) => continue,
                        Err(RecvError::Closed) => break,
                    }
                }
            });

            // SendEvent forwarder
            let mut send_rx = send.subscribe();
            let vm_s = vm.clone();
            let br_s = bridge_global.clone();
            let core_s = core.clone();
            app.rt.spawn(async move {
                use tokio::sync::broadcast::error::RecvError;
                loop {
                    match send_rx.recv().await {
                        Ok(ev) => {
                            if let SendEvent::Received { path, from, .. } = &ev
                                && core_s.settings().send.add_to_list
                            {
                                let _ = core_s.add_received_file(path, from);
                            }
                            if let Ok(json) = serde_json::to_string(&ev) {
                                emit_json(&vm_s, &br_s, jni_str!("onSendEvent"), &json);
                            }
                        }
                        Err(RecvError::Lagged(_)) => continue,
                        Err(RecvError::Closed) => break,
                    }
                }
            });
        }
        Ok(())
    });
    outcome.resolve::<ThrowRuntimeExAndDefault>();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_prism_manager_core_PrismBridge_nativeInvoke<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    req_id: jlong,
    method: JString<'local>,
    args_json: JString<'local>,
) {
    let outcome = unowned_env.with_env(|env| -> Result<(), jni::errors::Error> {
        let method_str = method.try_to_string(env)?;
        let args_str = args_json.try_to_string(env)?;
        let Some(app) = APP.get().cloned() else {
            let _ = env.throw_new(
                jni_str!("java/lang/IllegalStateException"),
                jni_str!("Prism native engine not initialized"),
            );
            return Err(jni::errors::Error::JavaException);
        };
        let app_bg = app.clone();
        app.rt.spawn(async move {
            let res = dispatch::handle(&app_bg, &method_str, &args_str).await;
            let (ok, payload) = match res {
                Ok(val) => (true, serde_json::to_string(&val).unwrap_or_else(|_| "null".into())),
                Err(err) => (false, err),
            };
            let _ = app_bg.vm.as_ref().expect("jvm").attach_current_thread(|env| -> Result<(), jni::errors::Error> {
                let jpayload = JString::from_str(env, &payload)?;
                env.call_method(
                    app_bg.bridge.as_ref().expect("bridge").as_ref(),
                    jni_str!("onInvokeResult"),
                    jni_sig!("(JZLjava/lang/String;)V"),
                    &[
                        JValue::Long(req_id),
                        JValue::Bool(jboolean::from(ok)),
                        JValue::Object(jpayload.as_ref()),
                    ],
                )?;
                Ok(())
            });
        });
        Ok(())
    });
    outcome.resolve::<ThrowRuntimeExAndDefault>();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_prism_manager_core_PrismBridge_nativePushToolLine<'local>(
    mut unowned_env: EnvUnowned<'local>,
    _class: JClass<'local>,
    call_id: jlong,
    is_err: jboolean,
    line: JString<'local>,
) {
    let outcome = unowned_env.with_env(|env| -> Result<(), jni::errors::Error> {
        let line_str = line.try_to_string(env)?;
        if let Some(tx) = stream_map().lock().get(&(call_id as i64)) {
            let _ = tx.send((is_err.into(), line_str));
        }
        Ok(())
    });
    outcome.resolve::<ThrowRuntimeExAndDefault>();
}
