//! Minimal, zero-dependency JNI ABI definitions for Android native bridges.
//! Includes `NewStringUTF`, `GetByteArrayElements`, `ReleaseByteArrayElements`, and `GetArrayLength`.

use std::ffi::{c_char, c_void, CString};

pub type JInt = i32;
pub type JLong = i64;
pub type JFloat = f32;
pub type JBoolean = u8;
pub type JSize = i32;
pub type JObject = *mut c_void;
pub type JClass = JObject;
pub type JString = JObject;
pub type JByteArray = JObject;

pub const JNI_FALSE: JBoolean = 0;
pub const JNI_TRUE: JBoolean = 1;
pub const JNI_ABORT: JInt = 2;

/// Partial JNI function table matching official JNI spec slot indices:
/// - 167: `NewStringUTF`
/// - 171: `GetArrayLength`
/// - 184: `GetByteArrayElements`
/// - 192: `ReleaseByteArrayElements`
#[repr(C)]
pub struct JniNativeInterface {
    pub _pad0: [*const c_void; 167],
    pub new_string_utf:
        unsafe extern "C" fn(env: *mut *const JniNativeInterface, bytes: *const c_char) -> JString,
    pub _pad1: [*const c_void; 3], // 168, 169, 170
    pub get_array_length:
        unsafe extern "C" fn(env: *mut *const JniNativeInterface, array: JObject) -> JSize,
    pub _pad2: [*const c_void; 12], // 172..183
    pub get_byte_array_elements: unsafe extern "C" fn(
        env: *mut *const JniNativeInterface,
        array: JByteArray,
        is_copy: *mut JBoolean,
    ) -> *mut i8,
    pub _pad3: [*const c_void; 7], // 185..191
    pub release_byte_array_elements: unsafe extern "C" fn(
        env: *mut *const JniNativeInterface,
        array: JByteArray,
        elems: *mut i8,
        mode: JInt,
    ),
}

pub type JniEnv = *mut *const JniNativeInterface;

/// Allocates a Java `String` from a Rust `&str`.
///
/// # Safety
/// `env` must be a valid JNIEnv pointer provided by the ART VM on the current thread.
pub unsafe fn new_java_string(env: JniEnv, text: &str) -> JString {
    if env.is_null() || (*env).is_null() {
        return std::ptr::null_mut();
    }
    let c_str = CString::new(text).unwrap_or_else(|_| CString::new("").expect("empty CString"));
    let fns = *env;
    ((*fns).new_string_utf)(env, c_str.as_ptr())
}

/// Copies a slice from a Java `byte[]` into a closure without leaking pinned elements.
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn with_byte_array_slice<F, R>(env: JniEnv, array: JByteArray, len: JInt, f: F) -> R
where
    F: FnOnce(&[u8]) -> R,
{
    if env.is_null() || (*env).is_null() || array.is_null() || len <= 0 {
        return f(&[]);
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = (len as usize).min(total);
    if count == 0 {
        return f(&[]);
    }
    let mut is_copy: JBoolean = JNI_FALSE;
    let ptr = ((*fns).get_byte_array_elements)(env, array, &mut is_copy as *mut _);
    if ptr.is_null() {
        return f(&[]);
    }
    let slice = std::slice::from_raw_parts(ptr as *const u8, count);
    let result = f(slice);
    ((*fns).release_byte_array_elements)(env, array, ptr, JNI_ABORT);
    result
}
