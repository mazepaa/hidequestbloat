//! Rust-owned JNI entry points for the Android/Xposed adapters.
//!
//! The bridge keeps Java strings pinned only for the duration of a core call and
//! passes borrowed byte views to the policy layer. No per-element String copies.
use crate::{
    hqb_compute_dock_layout, hqb_contains_hidden_package, hqb_filter_dock_items,
    hqb_filter_packages, hqb_group_task_candidates, hqb_is_hidden_package, hqb_plan_dock_items,
    hqb_is_lightning_package, hqb_order_dock_items, hqb_set_transition_color,
    hqb_set_transition_options, hqb_start_direct_watcher, hqb_set_native_logging,
    HqbStringView,
};
use crate::library::{
    hqb_is_library_hidden_id, hqb_library_double_tap_timeout_ms, hqb_library_hold_begin,
    hqb_library_hold_end, hqb_library_hold_expired, hqb_library_hold_move,
    hqb_library_hold_timeout_ms, hqb_library_tap_decision, hqb_library_tap_reset,
    hqb_library_touch_slop, hqb_library_was_recently_held,
};
use jni_sys::{
    jboolean, jbooleanArray, jbyteArray, jclass, jfloat, jint, jintArray, jlong, jobject, jobjectArray,
    jstring, JNIEnv, JNI_ABORT, JNI_FALSE, JNI_TRUE,
};
use core::ffi::c_char;
use std::ffi::CString;
use core::ptr;
use core::sync::atomic::{AtomicBool, Ordering};

static DECODE_HOOK_ENABLED: AtomicBool = AtomicBool::new(false);
static EMPTY: [u8; 1] = [0];

#[inline]
unsafe fn table<'a>(env: *mut JNIEnv) -> &'a jni_sys::JNINativeInterface_ {
    // SAFETY: JNI supplies a valid JNIEnv pointer for the duration of each call.
    unsafe { &**env }
}

struct JavaStringArray {
    env: *mut JNIEnv,
    entries: Vec<(jstring, *const c_char)>,
    views: Vec<HqbStringView>,
}

impl JavaStringArray {
    fn new(env: *mut JNIEnv) -> Self {
        Self { env, entries: Vec::new(), views: Vec::new() }
    }

    unsafe fn read(&mut self, array: jobjectArray) -> bool {
        if self.env.is_null() || array.is_null() {
            return false;
        }
        let api = unsafe { table(self.env) };
        let count = unsafe { (api.GetArrayLength.unwrap())(self.env, array) };
        if count < 0 || unsafe { (api.ExceptionCheck.unwrap())(self.env) != 0 } {
            return false;
        }
        let count = count as usize;
        self.entries.reserve(count);
        self.views.reserve(count);

        for index in 0..count {
            let value = unsafe { (api.GetObjectArrayElement.unwrap())(self.env, array, index as jint) };
            if unsafe { (api.ExceptionCheck.unwrap())(self.env) != 0 } {
                return false;
            }
            if value.is_null() {
                self.entries.push((ptr::null_mut(), ptr::null()));
                self.views.push(HqbStringView { data: EMPTY.as_ptr(), len: 0 });
                continue;
            }

            let value = value.cast();
            let chars = unsafe { (api.GetStringUTFChars.unwrap())(self.env, value, ptr::null_mut()) };
            if chars.is_null() || unsafe { (api.ExceptionCheck.unwrap())(self.env) != 0 } {
                unsafe { (api.DeleteLocalRef.unwrap())(self.env, value) };
                return false;
            }
            let byte_len = unsafe { (api.GetStringUTFLength.unwrap())(self.env, value) };
            if byte_len < 0 || unsafe { (api.ExceptionCheck.unwrap())(self.env) != 0 } {
                unsafe {
                    (api.ReleaseStringUTFChars.unwrap())(self.env, value, chars);
                    (api.DeleteLocalRef.unwrap())(self.env, value);
                }
                return false;
            }

            self.entries.push((value, chars));
            self.views.push(HqbStringView {
                data: chars.cast::<u8>(),
                len: byte_len as usize,
            });
        }
        true
    }

    fn views(&self) -> &[HqbStringView] {
        &self.views
    }
}

impl Drop for JavaStringArray {
    fn drop(&mut self) {
        if self.env.is_null() {
            return;
        }
        // SAFETY: every non-null pair was acquired by this thread from this JNIEnv.
        unsafe {
            let api = table(self.env);
            for (value, chars) in self.entries.drain(..) {
                if !value.is_null() {
                    if !chars.is_null() {
                        (api.ReleaseStringUTFChars.unwrap())(self.env, value, chars);
                    }
                    (api.DeleteLocalRef.unwrap())(self.env, value);
                }
            }
        }
    }
}

unsafe fn with_java_string<T>(
    env: *mut JNIEnv,
    value: jstring,
    callback: impl FnOnce(*const u8, usize) -> T,
) -> Option<T> {
    if env.is_null() || value.is_null() {
        return None;
    }
    let api = unsafe { table(env) };
    let chars = unsafe { (api.GetStringUTFChars.unwrap())(env, value, ptr::null_mut()) };
    if chars.is_null() || unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
        return None;
    }
    let len = unsafe { (api.GetStringUTFLength.unwrap())(env, value) };
    if len < 0 || unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
        unsafe { (api.ReleaseStringUTFChars.unwrap())(env, value, chars) };
        return None;
    }
    let result = callback(chars.cast(), len as usize);
    unsafe { (api.ReleaseStringUTFChars.unwrap())(env, value, chars) };
    Some(result)
}

unsafe fn make_int_array(env: *mut JNIEnv, values: &[jint]) -> jintArray {
    if env.is_null() || values.len() > jint::MAX as usize {
        return ptr::null_mut();
    }
    let api = unsafe { table(env) };
    let result = unsafe { (api.NewIntArray.unwrap())(env, values.len() as jint) };
    if result.is_null() {
        return ptr::null_mut();
    }
    if !values.is_empty() {
        unsafe { (api.SetIntArrayRegion.unwrap())(env, result, 0, values.len() as jint, values.as_ptr()) };
    }
    if unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } { ptr::null_mut() } else { result }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_VrshellPathway_nativeSetLogging(
    _env: *mut JNIEnv,
    _class: jclass,
    enabled: jboolean,
) {
    hqb_set_native_logging(u8::from(enabled != 0));
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_VrshellPathway_nativeSetTargetColor(
    _env: *mut JNIEnv,
    _class: jclass,
    rgb: jint,
) {
    if (0..=0x00ff_ffff).contains(&rgb) {
        hqb_set_transition_color(rgb as u32);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_VrshellPathway_nativeSetOptions(
    _env: *mut JNIEnv,
    _class: jclass,
    animation: jboolean,
    snowflakes: jboolean,
    upper_clouds: jboolean,
    wind: jboolean,
) {
    hqb_set_transition_options(
        u8::from(animation != 0),
        u8::from(snowflakes != 0),
        u8::from(upper_clouds != 0),
        u8::from(wind != 0),
    );
    DECODE_HOOK_ENABLED.store(
        animation != 0 || snowflakes != 0 || upper_clouds != 0 || wind != 0,
        Ordering::Release,
    );
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_VrshellPathway_nativeStartDirectWatcher(
    _env: *mut JNIEnv,
    _class: jclass,
) -> jboolean {
    if !DECODE_HOOK_ENABLED.load(Ordering::Acquire) {
        return JNI_FALSE;
    }
    if hqb_start_direct_watcher() != 0 { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTapDecision(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
    now_ms: jlong,
) -> jint {
    hqb_library_tap_decision(root as u64, now_ms as u64)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTapReset(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
) {
    hqb_library_tap_reset(root as u64);
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryDoubleTapTimeoutMs(
    _env: *mut JNIEnv,
    _class: jclass,
) -> jlong {
    hqb_library_double_tap_timeout_ms() as jlong
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldTimeoutMs(
    _env: *mut JNIEnv,
    _class: jclass,
) -> jlong {
    hqb_library_hold_timeout_ms() as jlong
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTouchSlop(
    _env: *mut JNIEnv,
    _class: jclass,
    platform_slop: jfloat,
    density: jfloat,
) -> jfloat {
    hqb_library_touch_slop(platform_slop, density)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldBegin(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
    now_ms: jlong,
    x: jfloat,
    y: jfloat,
) -> jint {
    hqb_library_hold_begin(root as u64, now_ms as u64, x, y)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldMove(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
    x: jfloat,
    y: jfloat,
    slop: jfloat,
) -> jint {
    hqb_library_hold_move(root as u64, x, y, slop)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldEnd(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
) {
    hqb_library_hold_end(root as u64);
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldExpired(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
    now_ms: jlong,
) -> jint {
    hqb_library_hold_expired(root as u64, now_ms as u64)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryWasRecentlyHeld(
    _env: *mut JNIEnv,
    _class: jclass,
    root: jlong,
    now_ms: jlong,
) -> jboolean {
    if hqb_library_was_recently_held(root as u64, now_ms as u64) != 0 {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeIsLibraryHiddenId(
    env: *mut JNIEnv,
    _class: jclass,
    value: jstring,
) -> jboolean {
    let hidden = unsafe {
        with_java_string(env, value, |data, len| hqb_is_library_hidden_id(data, len) != 0)
    };
    if hidden.unwrap_or(false) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeComputeDockLayout(
    env: *mut JNIEnv,
    _class: jclass,
    slot_width: jint,
    item_count: jint,
    visible_content_width: jint,
    status_right: jint,
    extra_width: jint,
) -> jintArray {
    let layout = hqb_compute_dock_layout(
        slot_width, item_count, visible_content_width, status_right, extra_width, 3600,
    );
    unsafe {
        make_int_array(
            env,
            &[layout.content_width, layout.panel_width, layout.center_shift],
        )
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeIsHiddenPackage(
    env: *mut JNIEnv,
    _class: jclass,
    input: jstring,
) -> jboolean {
    let hidden = unsafe {
        with_java_string(env, input, |data, len| hqb_is_hidden_package(data, len) != 0)
    };
    if hidden.unwrap_or(false) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeContainsHiddenPackage(
    env: *mut JNIEnv,
    _class: jclass,
    input: jstring,
) -> jboolean {
    let contains = unsafe {
        with_java_string(env, input, |data, len| hqb_contains_hidden_package(data, len) != 0)
    };
    if contains.unwrap_or(false) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeIsLightningPackage(
    env: *mut JNIEnv,
    _class: jclass,
    input: jstring,
) -> jboolean {
    let lightning = unsafe {
        with_java_string(env, input, |data, len| hqb_is_lightning_package(data, len) != 0)
    };
    if lightning.unwrap_or(false) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeFilterPackages(
    env: *mut JNIEnv,
    _class: jclass,
    package_names: jobjectArray,
) -> jbooleanArray {
    let mut strings = JavaStringArray::new(env);
    if !unsafe { strings.read(package_names) } {
        return ptr::null_mut();
    }
    let packages = strings.views();
    let mut keep = vec![0u8; packages.len()];
    let status = unsafe { hqb_filter_packages(packages.as_ptr(), packages.len(), keep.as_mut_ptr()) };
    if status != 0 || packages.len() > jint::MAX as usize {
        return ptr::null_mut();
    }

    let values: Vec<jboolean> = keep.into_iter().map(|value| u8::from(value != 0)).collect();
    let api = unsafe { table(env) };
    let result = unsafe { (api.NewBooleanArray.unwrap())(env, values.len() as jint) };
    if result.is_null() {
        return ptr::null_mut();
    }
    if !values.is_empty() {
        unsafe { (api.SetBooleanArrayRegion.unwrap())(env, result, 0, values.len() as jint, values.as_ptr()) };
    }
    if unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } { ptr::null_mut() } else { result }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeFilterDockItems(
    env: *mut JNIEnv,
    _class: jclass,
    package_names: jobjectArray,
    item_kind_names: jobjectArray,
) -> jintArray {
    let mut package_strings = JavaStringArray::new(env);
    let mut kind_strings = JavaStringArray::new(env);
    if !unsafe { package_strings.read(package_names) }
        || !unsafe { kind_strings.read(item_kind_names) }
    {
        return ptr::null_mut();
    }
    let packages = package_strings.views();
    let kinds = kind_strings.views();
    if kinds.len() != packages.len() || packages.len() > jint::MAX as usize - 2 {
        return ptr::null_mut();
    }

    let mut keep = vec![0u8; packages.len()];
    let mut pinned = 0u32;
    let mut recent = 0u32;
    let status = unsafe {
        hqb_filter_dock_items(
            packages.as_ptr(),
            kinds.as_ptr(),
            packages.len(),
            keep.as_mut_ptr(),
            &mut pinned,
            &mut recent,
        )
    };
    if status != 0 {
        return ptr::null_mut();
    }
    let mut values = Vec::with_capacity(packages.len() + 2);
    values.push(pinned as jint);
    values.push(recent as jint);
    values.extend(keep.into_iter().map(|value| if value != 0 { 1 } else { 0 }));
    unsafe { make_int_array(env, &values) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativePlanDockItems(
    env: *mut JNIEnv,
    _class: jclass,
    package_names: jobjectArray,
    item_kind_names: jobjectArray,
) -> jintArray {
    let mut package_strings = JavaStringArray::new(env);
    let mut kind_strings = JavaStringArray::new(env);
    if !unsafe { package_strings.read(package_names) }
        || !unsafe { kind_strings.read(item_kind_names) } {
        return ptr::null_mut();
    }
    let packages = package_strings.views();
    let kinds = kind_strings.views();
    if kinds.len() != packages.len() || packages.len() > jint::MAX as usize - 3 {
        return ptr::null_mut();
    }

    let mut plan = vec![-1i32; packages.len() + 3];
    let status = unsafe {
        hqb_plan_dock_items(packages.as_ptr(), kinds.as_ptr(), packages.len(), plan.as_mut_ptr())
    };
    if status != 0 || plan[2] < 0 || plan[2] as usize > packages.len() {
        return ptr::null_mut();
    }
    plan.truncate(plan[2] as usize + 3);
    unsafe { make_int_array(env, &plan) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeOrderDockItems(
    env: *mut JNIEnv,
    _class: jclass,
    item_kind_names: jobjectArray,
) -> jintArray {
    let mut strings = JavaStringArray::new(env);
    if !unsafe { strings.read(item_kind_names) } {
        return ptr::null_mut();
    }
    let kinds = strings.views();
    if kinds.len() > jint::MAX as usize {
        return ptr::null_mut();
    }
    let mut order = vec![-1i32; kinds.len()];
    let status = unsafe { hqb_order_dock_items(kinds.as_ptr(), kinds.len(), order.as_mut_ptr()) };
    if status != 0 {
        return ptr::null_mut();
    }
    unsafe { make_int_array(env, &order) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_TaskManagerDialog_nativeGroupTaskCandidates(
    env: *mut JNIEnv,
    _class: jclass,
    package_names: jobjectArray,
    task_ids: jintArray,
) -> jintArray {
    if task_ids.is_null() {
        return ptr::null_mut();
    }
    let mut strings = JavaStringArray::new(env);
    if !unsafe { strings.read(package_names) } {
        return ptr::null_mut();
    }
    let packages = strings.views();
    let api = unsafe { table(env) };
    let count = unsafe { (api.GetArrayLength.unwrap())(env, task_ids) };
    if count < 0 || count as usize != packages.len() || count == jint::MAX {
        return ptr::null_mut();
    }
    let mut ids = vec![0i32; count as usize];
    if count > 0 {
        unsafe { (api.GetIntArrayRegion.unwrap())(env, task_ids, 0, count, ids.as_mut_ptr()) };
    }
    if unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
        return ptr::null_mut();
    }

    let mut groups = vec![-1i32; count as usize];
    let mut group_count = 0u32;
    let status = unsafe {
        hqb_group_task_candidates(
            packages.as_ptr(),
            ids.as_ptr(),
            packages.len(),
            groups.as_mut_ptr(),
            &mut group_count,
        )
    };
    if status != 0 {
        return ptr::null_mut();
    }
    let mut values = Vec::with_capacity(count as usize + 1);
    values.push(group_count as jint);
    values.extend(groups);
    unsafe { make_int_array(env, &values) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_SettingsActivity_nativeParseColour(
    env: *mut JNIEnv,
    _class: jclass,
    input: jstring,
) -> jint {
    unsafe {
        with_java_string(env, input, |data, len| {
            let bytes = core::slice::from_raw_parts(data, len);
            crate::settings::parse_colour(bytes)
        })
    }.unwrap_or(-1)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_SettingsActivity_nativeClampDockPinLimit(
    _env: *mut JNIEnv,
    _class: jclass,
    value: jint,
) -> jint {
    crate::settings::hqb_clamp_dock_pin_limit(value)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_SettingsActivity_nativeClampDockLength(
    _env: *mut JNIEnv,
    _class: jclass,
    value: jint,
) -> jint {
    crate::settings::hqb_clamp_dock_length(value)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_SettingsActivity_nativeNormalizeDockLengthSlider(
    _env: *mut JNIEnv,
    _class: jclass,
    value: jint,
) -> jint {
    crate::settings::hqb_normalize_dock_length_slider(value)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeClampDockPinLimit(
    _env: *mut JNIEnv,
    _class: jclass,
    value: jint,
) -> jint {
    crate::settings::hqb_clamp_dock_pin_limit(value)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeClampDockLength(
    _env: *mut JNIEnv,
    _class: jclass,
    value: jint,
) -> jint {
    crate::settings::hqb_clamp_dock_length(value)
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeScanPinDex(
    env: *mut JNIEnv,
    _class: jclass,
    dex_array: jbyteArray,
    target_descriptor: jstring,
) -> jobjectArray {
    if env.is_null() || dex_array.is_null() || target_descriptor.is_null() {
        return ptr::null_mut();
    }
    let api = unsafe { table(env) };
    let length = unsafe { (api.GetArrayLength.unwrap())(env, dex_array) };
    if length < 0 {
        return ptr::null_mut();
    }
    let bytes = unsafe {
        (api.GetByteArrayElements.unwrap())(env, dex_array, ptr::null_mut())
    };
    if bytes.is_null() {
        return ptr::null_mut();
    }

    let scanned = unsafe {
        with_java_string(env, target_descriptor, |target_data, target_len| {
            let target_bytes = core::slice::from_raw_parts(target_data, target_len);
            let Ok(target) = core::str::from_utf8(target_bytes) else {
                return Vec::new();
            };
            let dex_bytes = core::slice::from_raw_parts(bytes.cast::<u8>(), length as usize);
            crate::dex::scan_pin_dex(dex_bytes, target)
        })
    };
    unsafe {
        (api.ReleaseByteArrayElements.unwrap())(env, dex_array, bytes, JNI_ABORT);
    }
    let Some(classes) = scanned else {
        return ptr::null_mut();
    };
    if classes.len() > jint::MAX as usize {
        return ptr::null_mut();
    }

    let string_class = unsafe {
        (api.FindClass.unwrap())(env, b"java/lang/String\0".as_ptr().cast())
    };
    if string_class.is_null() || unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
        return ptr::null_mut();
    }
    let result = unsafe {
        (api.NewObjectArray.unwrap())(
            env,
            classes.len() as jint,
            string_class,
            ptr::null_mut(),
        )
    };
    if result.is_null() || unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
        unsafe { (api.DeleteLocalRef.unwrap())(env, string_class) };
        return ptr::null_mut();
    }

    for (index, class_name) in classes.iter().enumerate() {
        let Ok(encoded) = CString::new(class_name.as_bytes()) else {
            unsafe { (api.DeleteLocalRef.unwrap())(env, string_class) };
            return ptr::null_mut();
        };
        let value = unsafe { (api.NewStringUTF.unwrap())(env, encoded.as_ptr()) };
        if value.is_null() {
            unsafe { (api.DeleteLocalRef.unwrap())(env, string_class) };
            return ptr::null_mut();
        }
        unsafe {
            (api.SetObjectArrayElement.unwrap())(env, result, index as jint, value);
            (api.DeleteLocalRef.unwrap())(env, value);
        }
        if unsafe { (api.ExceptionCheck.unwrap())(env) != 0 } {
            unsafe { (api.DeleteLocalRef.unwrap())(env, string_class) };
            return ptr::null_mut();
        }
    }
    unsafe { (api.DeleteLocalRef.unwrap())(env, string_class) };
    result
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeDockItemKind(
    env: *mut JNIEnv,
    _class: jclass,
    value: jstring,
) -> jstring {
    let kind = unsafe {
        with_java_string(env, value, |data, len| {
            crate::dock::classify_item_kind(core::slice::from_raw_parts(data, len))
        })
    }.flatten();
    let Some(kind) = kind else {
        return ptr::null_mut();
    };
    let api = unsafe { table(env) };
    unsafe { (api.NewStringUTF.unwrap())(env, kind.as_ptr().cast()) }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeShouldInspectDockObject(
    env: *mut JNIEnv,
    _class: jclass,
    class_name: jstring,
    is_container: jboolean,
) -> jboolean {
    let inspect = unsafe {
        with_java_string(env, class_name, |data, len| {
            crate::dock::should_inspect_class(
                core::slice::from_raw_parts(data, len),
                is_container != 0,
            )
        })
    }.unwrap_or(false);
    if inspect { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_DockLibraryHook_nativeIsLightningPackageOrChild(
    env: *mut JNIEnv,
    _class: jclass,
    value: jstring,
) -> jboolean {
    let matches = unsafe {
        with_java_string(env, value, |data, len| {
            crate::dock::is_lightning_package(core::slice::from_raw_parts(data, len))
        })
    }.unwrap_or(false);
    if matches { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub unsafe extern "system" fn Java_dev_hidequestbloat_VrshellPathway_nativeNotifyLibraryLoad(
    _env: *mut JNIEnv,
    _class: jclass,
) {
    crate::elf_hook::notify_library_load();
}

#[no_mangle]
pub extern "C" fn hqb_force_link_jni_bridge() {}
