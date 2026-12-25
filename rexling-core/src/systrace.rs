//! Perfetto (atrace) async slices for control round trips on Android, named `Rexling.rpc.<method>`,
//! so a trace shows each network wait beside the UI thread and frames. Off Android, or while no
//! trace is recording, these calls do nothing (one ATrace_isEnabled check).

#[cfg(target_os = "android")]
mod imp {
    use std::ffi::{CString, c_char};

    // libandroid, API 29+ (the app's minSdk).
    #[link(name = "android")]
    unsafe extern "C" {
        fn ATrace_isEnabled() -> bool;
        fn ATrace_beginAsyncSection(name: *const c_char, cookie: i32);
        fn ATrace_endAsyncSection(name: *const c_char, cookie: i32);
    }
    fn name(method: &str) -> Option<CString> {
        CString::new(format!("Rexling.rpc.{method}")).ok()
    }
    pub fn begin(method: &str, cookie: i32) -> bool {
        if !unsafe { ATrace_isEnabled() } {
            return false;
        }
        let Some(name) = name(method) else { return false };
        unsafe { ATrace_beginAsyncSection(name.as_ptr(), cookie) };
        true
    }
    pub fn end(method: &str, cookie: i32) {
        if let Some(name) = name(method) {
            unsafe { ATrace_endAsyncSection(name.as_ptr(), cookie) };
        }
    }
    #[repr(C)]
    struct Timespec {
        tv_sec: i64,
        tv_nsec: i64,
    }
    unsafe extern "C" {
        fn clock_gettime(clock: i32, time: *mut Timespec) -> i32;
    }
    /// CLOCK_MONOTONIC in ms: the clock behind SystemClock.uptimeMillis (64-bit ABIs only ship).
    pub fn monotonic_ms() -> u64 {
        let mut time = Timespec { tv_sec: 0, tv_nsec: 0 };
        unsafe { clock_gettime(1, &mut time) };
        time.tv_sec as u64 * 1000 + time.tv_nsec as u64 / 1_000_000
    }
}

#[cfg(not(target_os = "android"))]
mod imp {
    pub fn begin(_method: &str, _cookie: i32) -> bool {
        false
    }
    pub fn end(_method: &str, _cookie: i32) {}
    pub fn monotonic_ms() -> u64 {
        static START: std::sync::OnceLock<std::time::Instant> = std::sync::OnceLock::new();
        START.get_or_init(std::time::Instant::now).elapsed().as_millis() as u64
    }
}

/// Opens a slice for a request; returns whether one was opened (end it only then).
pub fn begin_rpc(method: &str, id: u64) -> bool {
    imp::begin(method, id as i32)
}
pub fn end_rpc(method: &str, id: u64) {
    imp::end(method, id as i32)
}
/// Milliseconds on the monotonic clock; on Android the same clock as SystemClock.uptimeMillis,
/// so the app can place engine events against its own click time.
pub fn monotonic_ms() -> u64 {
    imp::monotonic_ms()
}
