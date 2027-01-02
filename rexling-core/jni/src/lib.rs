// The state snapshot is one large json! call.
#![recursion_limit = "256"]
mod activity;
mod host_events;
mod progress;
mod engine;
mod updates;
mod uploads;
mod forwards;
mod mirror;
use engine::Session;
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::{jlong, jstring, jbyteArray},
};
use std::{
    collections::HashMap,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicU64, Ordering},
    },
};

static SESSIONS: OnceLock<Mutex<HashMap<u64, Session>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
fn sessions() -> &'static Mutex<HashMap<u64, Session>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}
fn string(env: &mut JNIEnv, value: String) -> jstring {
    env.new_string(value)
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_create(
    mut env: JNIEnv,
    _class: JClass,
    browser: jni::objects::JObject,
) -> jlong {
    let result = std::panic::catch_unwind(|| -> anyhow::Result<u64> {
        let open_url: Option<engine::OpenUrl> = if browser.is_null() { None } else {
            let vm = env.get_java_vm()?;
            let handler = env.new_global_ref(browser)?;
            Some(Box::new(move |url| {
                let mut env = vm.attach_current_thread()?;
                let argument = env.new_string(url)?;
                let result = env.call_method(&handler, "test", "(Ljava/lang/Object;)Z", &[(&argument).into()]);
                if env.exception_check()? {
                    env.exception_clear()?;
                    anyhow::bail!("Android could not open the URL");
                }
                Ok(result?.z()?)
            }))
        };
        let session = Session::spawn_with_browser(open_url)?;
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        sessions()
            .lock()
            .map_err(|_| anyhow::anyhow!("session registry unavailable"))?
            .insert(id, session);
        Ok(id)
    });
    match result {
        Ok(Ok(id)) => id as jlong,
        _ => {
            let _ = env.throw_new(
                "java/lang/IllegalStateException",
                "Could not start terminal worker",
            );
            0
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_command(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    request: JString,
) -> jstring {
    let result =
        std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<()> {
            let request: String = env.get_string(&request)?.into();
            let value = serde_json::from_str(&request)?;
            let sessions = sessions()
                .lock()
                .map_err(|_| anyhow::anyhow!("session registry unavailable"))?;
            sessions
                .get(&(handle as u64))
                .ok_or_else(|| anyhow::anyhow!("terminal session is closed"))?
                .command(value)
        }));
    let message = match result {
        Ok(Ok(())) => String::new(),
        Ok(Err(e)) => e.to_string(),
        Err(_) => "Native command failed".into(),
    };
    string(&mut env, message)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_poll(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    after: jlong,
) -> jstring {
    let result = std::panic::catch_unwind(|| -> anyhow::Result<String> {
        let sessions = sessions()
            .lock()
            .map_err(|_| anyhow::anyhow!("session registry unavailable"))?;
        sessions
            .get(&(handle as u64))
            .ok_or_else(|| anyhow::anyhow!("terminal session is closed"))?
            .poll(after.max(0) as u64)
    });
    string(
        &mut env,
        match result {
            Ok(Ok(value)) => value,
            _ => String::new(),
        },
    )
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_destroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = std::panic::catch_unwind(|| {
        if let Ok(mut sessions) = sessions().lock() {
            sessions.remove(&(handle as u64));
        }
    });
}

/// Wait without holding the handle registry lock. Destroy wakes pending readers.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_awaitUpdate(
    _env: JNIEnv, _class: JClass, handle: jlong, after: jlong, timeout_ms: jlong,
) -> jlong {
    std::panic::catch_unwind(|| {
        let notifier=sessions().lock().ok().and_then(|s|s.get(&(handle as u64)).map(|s|s.updates.clone()));
        notifier.map_or(-1,|n|n.wait(after.max(0) as u64,timeout_ms.clamp(0,1000) as u64))
    }).unwrap_or(-1)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_readUpdate(
    mut env: JNIEnv, _class: JClass, handle: jlong, after: jlong,
) -> jbyteArray {
    let result=std::panic::catch_unwind(|| -> anyhow::Result<Vec<u8>> {
        let shared=sessions().lock().map_err(|_|anyhow::anyhow!("registry unavailable"))?
            .get(&(handle as u64)).map(|s|s.shared.clone()).ok_or_else(||anyhow::anyhow!("closed"))?;
        let mut state=shared.lock().map_err(|_|anyhow::anyhow!("state unavailable"))?;
        Ok(updates::encode(&mut state,after.max(0) as u64))
    });
    match result {Ok(Ok(bytes))=>env.byte_array_from_slice(&bytes).map(|a|a.into_raw()).unwrap_or(std::ptr::null_mut()),
        _=>{let _=env.throw_new("java/lang/IllegalStateException","Native update failed");std::ptr::null_mut()}}
}

/// The polling coroutine owns the writable direct buffer for this call and
/// decodes it before reusing it. No reference to its memory escapes JNI.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_readUpdateInto(
    mut env: JNIEnv, _class: JClass, handle: jlong, after: jlong,
    target: jni::objects::JByteBuffer,
) -> jni::sys::jint {
    let result = std::panic::catch_unwind(|| -> anyhow::Result<i32> {
        let address = env.get_direct_buffer_address(&target)?;
        let capacity = env.get_direct_buffer_capacity(&target)?;
        let shared = sessions().lock().map_err(|_| anyhow::anyhow!("registry unavailable"))?
            .get(&(handle as u64)).map(|session| session.shared.clone())
            .ok_or_else(|| anyhow::anyhow!("closed"))?;
        let mut state = shared.lock().map_err(|_| anyhow::anyhow!("state unavailable"))?;
        let dst = unsafe { std::slice::from_raw_parts_mut(address, capacity) };
        updates::read_into(&mut state, after.max(0) as u64, dst)
    });
    match result {
        Ok(Ok(size)) => size,
        _ => {
            let _ = env.throw_new("java/lang/IllegalStateException", "Native update failed");
            0
        }
    }
}

mod input_queue;

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_uploadCreate(mut env:JNIEnv,_class:JClass,request:JString)->jlong {
    create_file_transfer(&mut env, request, false)
}
fn create_file_transfer(env: &mut JNIEnv, request: JString, receiving: bool) -> jlong {
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->anyhow::Result<u64>{
        let request:String=env.get_string(&request)?.into();uploads::create(serde_json::from_str(&request)?,receiving)
    }));
    match result {
        Ok(Ok(id))=>id as jlong,
        _=>{let _=env.throw_new("java/lang/IllegalStateException",if receiving {"Could not start file download"} else {"Could not start file upload"});0}
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_uploadPoll(mut env:JNIEnv,_class:JClass,handle:jlong)->jstring {
    string(&mut env,uploads::poll(handle as u64).to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_uploadDestroy(_env:JNIEnv,_class:JClass,handle:jlong) {uploads::destroy(handle as u64);}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_browserDownloadSelection(
    mut env: JNIEnv, _class: JClass, endpoint: JString, session: JString, browser: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<_> {
        let url: String = env.get_string(&endpoint)?.into();
        let session: String = env.get_string(&session)?.into();
        let browser: String = env.get_string(&browser)?.into();
        let endpoint = rex_core::transport::Endpoint::new(&url, std::time::Duration::from_secs(10))?;
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        runtime.block_on(rex_core::download::selected_file(endpoint, &session, &browser))
    }));
    let reply = match result {
        Ok(Ok((block, path))) => serde_json::json!({"block":block, "path":path}),
        Ok(Err(error)) => serde_json::json!({"error":error.to_string()}),
        Err(_) => serde_json::json!({"error":"Could not read the selected file."}),
    };
    string(&mut env, reply.to_string())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_browserFolder(
    mut env: JNIEnv, _class: JClass, endpoint: JString, session: JString, browser: JString, path: JString, prefix: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<_> {
        let url: String = env.get_string(&endpoint)?.into();
        let session: String = env.get_string(&session)?.into();
        let browser: String = env.get_string(&browser)?.into();
        let path: String = env.get_string(&path)?.into();
        let prefix: String = env.get_string(&prefix)?.into();
        let endpoint = rex_core::transport::Endpoint::new(&url, std::time::Duration::from_secs(10))?;
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        runtime.block_on(rex_core::download::browser_folder(endpoint, &session, &browser, &path, &prefix))
    }));
    let reply = match result {
        Ok(Ok(listing)) => listing,
        Ok(Err(error)) => serde_json::json!({"error":error.to_string()}),
        Err(_) => serde_json::json!({"error":"Could not read this folder."}),
    };
    string(&mut env, reply.to_string())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_downloadCreate(mut env:JNIEnv,_class:JClass,request:JString)->jlong {
    create_file_transfer(&mut env, request, true)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_downloadPoll(mut env:JNIEnv,_class:JClass,handle:jlong)->jstring {
    string(&mut env,uploads::poll(handle as u64).to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_downloadDestroy(_env:JNIEnv,_class:JClass,handle:jlong) {uploads::destroy(handle as u64);}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_forwardCreate(mut env: JNIEnv, _class: JClass, request: JString) -> jlong {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<u64> {
        let request: String = env.get_string(&request)?.into();
        forwards::create(serde_json::from_str(&request)?)
    }));
    match result {
        Ok(Ok(id)) => id as jlong,
        error => {
            let message = match error {Ok(Err(e))=>e.to_string(),_=>"Could not start forward".into()};
            let _=env.throw_new("java/lang/IllegalStateException",message);
            0
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_forwardPoll(mut env: JNIEnv, _class: JClass, id: jlong) -> jstring {
    let value = std::panic::catch_unwind(||forwards::poll(id as u64)).unwrap_or_else(|_|serde_json::json!({"phase":"failed"}));
    string(&mut env,value.to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_forwardDestroy(_env: JNIEnv, _class: JClass, id: jlong) {
    let _=std::panic::catch_unwind(||forwards::destroy(id as u64));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_networkCommand(mut env: JNIEnv, _class: JClass, request: JString) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<String> {
        let request: String = env.get_string(&request)?.into();
        #[cfg(target_os = "android")]
        return rex_core::network::command(&request);
        #[cfg(not(target_os = "android"))]
        { let _ = request; anyhow::bail!("Android networking bridge is unavailable on this platform") }
    }));
    let response = match result {Ok(Ok(v))=>v,Ok(Err(e))=>serde_json::json!({"error":e.to_string()}).to_string(),Err(_)=>"{\"error\":\"Network command failed\"}".into()};
    string(&mut env,response)
}


#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_probeServer(
    mut env: JNIEnv, _class: JClass, endpoint: JString, built_in: jni::sys::jboolean, key: JString, tailnet: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<serde_json::Value> {
        let endpoint: String = env.get_string(&endpoint)?.into();
        let key: String = env.get_string(&key)?.into();
        let tailnet: String = env.get_string(&tailnet)?.into();
        use std::time::Duration;
        let endpoint = rex_core::transport::Endpoint::new(&endpoint, Duration::from_secs(4))?;
        #[cfg(target_os = "android")]
        let endpoint = endpoint.with_probe_options(built_in != 0, &key, &tailnet);
        #[cfg(not(target_os = "android"))]
        let _ = (built_in, key, tailnet);
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        let result = runtime.block_on(async {
            tokio::time::timeout(Duration::from_secs(5), async {
                let mut control = rex_core::control::Control::connect(endpoint, None, Default::default()).await?;
                let version = control.call("server.version", serde_json::json!({})).await?;
                Ok::<_, anyhow::Error>(version)
            }).await?
        });
        runtime.shutdown_background();
        result
    }));
    let response = match result {
        Ok(Ok(version)) => serde_json::json!({"version":version["rex_version"]}),
        Ok(Err(error)) => serde_json::json!({"error":format!("{error:#}")}),
        Err(_) => serde_json::json!({"error":"Connection check failed"}),
    };
    string(&mut env,response.to_string())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_alertReply(
    mut env: JNIEnv, _class: JClass, request: JString,
) -> jstring {
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<()> {
        let raw: String=env.get_string(&request)?.into();
        let request=serde_json::from_str(&raw)?;
        let runtime=tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        runtime.block_on(async {tokio::time::timeout(std::time::Duration::from_secs(15),activity::reply(&request)).await?})
    }));
    string(&mut env,match result {
        Ok(Ok(()))=>String::new(),
        Ok(Err(error))=>error.to_string(),
        Err(_)=>"Reply could not be confirmed".into(),
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_shulhi_rex_NativeBridge_alertPreview(
    mut env: JNIEnv, _class: JClass, request: JString,
) -> jstring {
    let result=std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<String> {
        let raw: String=env.get_string(&request)?.into();
        let request=serde_json::from_str(&raw)?;
        let runtime=tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        runtime.block_on(async {tokio::time::timeout(std::time::Duration::from_secs(4),activity::notification_preview(&request)).await?})
    }));
    string(&mut env,result.ok().and_then(Result::ok).unwrap_or_default())
}
