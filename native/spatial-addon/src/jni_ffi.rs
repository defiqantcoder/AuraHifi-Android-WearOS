//! Minimal, zero-dependency JNI ABI definitions for the VibePlay spatial DSP add-on.
//!
//! Matches official JNI specification slot indices in `JNINativeInterface_`:
//! - 167: `NewStringUTF`
//! - 169: `GetStringUTFChars`
//! - 170: `ReleaseStringUTFChars`
//! - 171: `GetArrayLength`
//! - 183: `GetBooleanArrayElements`
//! - 184: `GetByteArrayElements`
//! - 187: `GetIntArrayElements`
//! - 189: `GetFloatArrayElements`
//! - 190: `GetDoubleArrayElements`
//! - 191: `ReleaseBooleanArrayElements`
//! - 192: `ReleaseByteArrayElements`
//! - 195: `ReleaseIntArrayElements`
//! - 197: `ReleaseFloatArrayElements`
//! - 198: `ReleaseDoubleArrayElements`

use std::ffi::{c_char, c_void, CStr, CString};

pub type JInt = i32;
pub type JLong = i64;
pub type JFloat = f32;
pub type JDouble = f64;
pub type JBoolean = u8;
pub type JSize = i32;
pub type JObject = *mut c_void;
pub type JClass = JObject;
pub type JString = JObject;
pub type JBooleanArray = JObject;
pub type JByteArray = JObject;
pub type JIntArray = JObject;
pub type JFloatArray = JObject;
pub type JDoubleArray = JObject;

pub const JNI_FALSE: JBoolean = 0;
pub const JNI_TRUE: JBoolean = 1;
pub const JNI_COMMIT_RELEASE: JInt = 0;
pub const JNI_ABORT: JInt = 2;

#[repr(C)]
pub struct JniNativeInterface {
    pub _pad0: [*const c_void; 167],
    pub new_string_utf:
        unsafe extern "C" fn(env: JniEnv, bytes: *const c_char) -> JString, // 167
    pub _pad1: [*const c_void; 1], // 168
    pub get_string_utf_chars:
        unsafe extern "C" fn(env: JniEnv, string: JString, is_copy: *mut JBoolean) -> *const c_char, // 169
    pub release_string_utf_chars:
        unsafe extern "C" fn(env: JniEnv, string: JString, utf: *const c_char), // 170
    pub get_array_length:
        unsafe extern "C" fn(env: JniEnv, array: JObject) -> JSize, // 171
    pub _pad2: [*const c_void; 11], // 172..182
    pub get_boolean_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JBooleanArray, is_copy: *mut JBoolean) -> *mut JBoolean, // 183
    pub get_byte_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JByteArray, is_copy: *mut JBoolean) -> *mut i8, // 184
    pub _pad3: [*const c_void; 2], // 185, 186
    pub get_int_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JIntArray, is_copy: *mut JBoolean) -> *mut JInt, // 187
    pub _pad4: [*const c_void; 1], // 188
    pub get_float_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JFloatArray, is_copy: *mut JBoolean) -> *mut JFloat, // 189
    pub get_double_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JDoubleArray, is_copy: *mut JBoolean) -> *mut JDouble, // 190
    pub release_boolean_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JBooleanArray, elems: *mut JBoolean, mode: JInt), // 191
    pub release_byte_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JByteArray, elems: *mut i8, mode: JInt), // 192
    pub _pad5: [*const c_void; 2], // 193, 194
    pub release_int_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JIntArray, elems: *mut JInt, mode: JInt), // 195
    pub _pad6: [*const c_void; 1], // 196
    pub release_float_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JFloatArray, elems: *mut JFloat, mode: JInt), // 197
    pub release_double_array_elements:
        unsafe extern "C" fn(env: JniEnv, array: JDoubleArray, elems: *mut JDouble, mode: JInt), // 198
}

pub type JniEnv = *mut *const JniNativeInterface;

/// Allocates a Java `String` from a Rust `&str`.
///
/// # Safety
/// `env` must be a valid JNIEnv pointer provided by ART on the current thread.
pub unsafe fn new_java_string(env: JniEnv, text: &str) -> JString {
    if env.is_null() || (*env).is_null() {
        return std::ptr::null_mut();
    }
    let c_str = CString::new(text).unwrap_or_else(|_| CString::new("").expect("empty CString"));
    let fns = *env;
    ((*fns).new_string_utf)(env, c_str.as_ptr())
}

/// Copies a Java `String` into an owned Rust `String`, returning `None` if null or invalid UTF-8.
///
/// # Safety
/// `env` and `jstr` must be valid JNI references on the current thread.
pub unsafe fn read_java_string(env: JniEnv, jstr: JString) -> Option<String> {
    if env.is_null() || (*env).is_null() || jstr.is_null() {
        return None;
    }
    let fns = *env;
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_string_utf_chars)(env, jstr, &mut is_copy);
    if ptr.is_null() {
        return None;
    }
    let result = CStr::from_ptr(ptr).to_str().ok().map(|s| s.to_owned());
    ((*fns).release_string_utf_chars)(env, jstr, ptr);
    result
}

/// Borrows a Java `float[]` mutably for in-place DSP processing, releasing with mode 0 (copy back).
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn with_float_array_mut<F, R>(env: JniEnv, array: JFloatArray, max_elems: usize, f: F) -> R
where
    F: FnOnce(&mut [f32]) -> R,
{
    if env.is_null() || (*env).is_null() || array.is_null() || max_elems == 0 {
        return f(&mut []);
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = max_elems.min(total);
    if count == 0 {
        return f(&mut []);
    }
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_float_array_elements)(env, array, &mut is_copy);
    if ptr.is_null() {
        return f(&mut []);
    }
    let slice = std::slice::from_raw_parts_mut(ptr, count);
    let result = f(slice);
    ((*fns).release_float_array_elements)(env, array, ptr, JNI_COMMIT_RELEASE);
    result
}

/// Copies a Java `byte[]` into an owned `Vec<u8>` safely without leaking pinned elements.
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn copy_byte_array(env: JniEnv, array: JByteArray, max_len: usize) -> Vec<u8> {
    if env.is_null() || (*env).is_null() || array.is_null() || max_len == 0 {
        return Vec::new();
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = total.min(max_len);
    if count == 0 {
        return Vec::new();
    }
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_byte_array_elements)(env, array, &mut is_copy);
    if ptr.is_null() {
        return Vec::new();
    }
    let out = std::slice::from_raw_parts(ptr as *const u8, count).to_vec();
    ((*fns).release_byte_array_elements)(env, array, ptr, JNI_ABORT);
    out
}

/// Copies a Java `double[]` into a `Vec<f64>` safely.
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn copy_double_array(env: JniEnv, array: JDoubleArray, max_len: usize) -> Vec<f64> {
    if env.is_null() || (*env).is_null() || array.is_null() || max_len == 0 {
        return Vec::new();
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = total.min(max_len);
    if count == 0 {
        return Vec::new();
    }
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_double_array_elements)(env, array, &mut is_copy);
    if ptr.is_null() {
        return Vec::new();
    }
    let out = std::slice::from_raw_parts(ptr, count).to_vec();
    ((*fns).release_double_array_elements)(env, array, ptr, JNI_ABORT);
    out
}

/// Copies a Java `int[]` into a `Vec<i32>` safely.
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn copy_int_array(env: JniEnv, array: JIntArray, max_len: usize) -> Vec<i32> {
    if env.is_null() || (*env).is_null() || array.is_null() || max_len == 0 {
        return Vec::new();
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = total.min(max_len);
    if count == 0 {
        return Vec::new();
    }
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_int_array_elements)(env, array, &mut is_copy);
    if ptr.is_null() {
        return Vec::new();
    }
    let out = std::slice::from_raw_parts(ptr, count).to_vec();
    ((*fns).release_int_array_elements)(env, array, ptr, JNI_ABORT);
    out
}

/// Copies a Java `boolean[]` into a `Vec<bool>` safely.
///
/// # Safety
/// `env` and `array` must be valid JNI references on the current thread.
pub unsafe fn copy_boolean_array(env: JniEnv, array: JBooleanArray, max_len: usize) -> Vec<bool> {
    if env.is_null() || (*env).is_null() || array.is_null() || max_len == 0 {
        return Vec::new();
    }
    let fns = *env;
    let total = ((*fns).get_array_length)(env, array).max(0) as usize;
    let count = total.min(max_len);
    if count == 0 {
        return Vec::new();
    }
    let mut is_copy = JNI_FALSE;
    let ptr = ((*fns).get_boolean_array_elements)(env, array, &mut is_copy);
    if ptr.is_null() {
        return Vec::new();
    }
    let out = std::slice::from_raw_parts(ptr, count)
        .iter()
        .map(|&v| v != JNI_FALSE)
        .collect();
    ((*fns).release_boolean_array_elements)(env, array, ptr, JNI_ABORT);
    out
}
