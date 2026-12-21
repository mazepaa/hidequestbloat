#![deny(unsafe_op_in_unsafe_fn)]

use core::slice;
use core::sync::atomic::{AtomicU32, Ordering};

const FBCLAY_MAGIC: &[u8; 16] = b"FBCLAYPACKAGE01\0";

/// Validate the fixed FBCLAY header and return its index offset.
/// Returns 0 on success, negative values for malformed input.
#[no_mangle]
pub unsafe extern "C" fn hqb_validate_fbclay_header(
    data: *const u8,
    len: usize,
    index_out: *mut u32,
) -> i32 {
    if data.is_null() || index_out.is_null() || len < 24 {
        return -1;
    }

    // SAFETY: the caller supplies a readable buffer of len bytes.
    let bytes = unsafe { slice::from_raw_parts(data, len) };
    if &bytes[..16] != FBCLAY_MAGIC {
        return -2;
    }

    let index = u32::from_le_bytes([
        bytes[16], bytes[17], bytes[18], bytes[19],
    ]);
    if index < 24 || index as usize >= len {
        return -3;
    }

    // SAFETY: index_out was checked for null and points to writable u32 storage.
    unsafe { *index_out = index };
    0
}

/// Recolour a known MESH vertex-colour stream after validating the complete
/// expected layout and every original opaque-white RGBA value.
/// Returns 0 on success, negative values on any mismatch (no partial writes).
#[no_mangle]
pub unsafe extern "C" fn hqb_recolour_mesh(
    data: *mut u8,
    len: usize,
    expected_len: usize,
    colour_offset: usize,
    vertex_count: usize,
    stride: usize,
    red: u8,
    green: u8,
    blue: u8,
) -> i32 {
    if data.is_null() || len != expected_len || len < 8 || stride < 4 {
        return -1;
    }

    // SAFETY: the caller supplies a writable buffer of len bytes.
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    if &bytes[4..8] != b"MESH" {
        return -2;
    }

    let Some(last_start) = vertex_count
        .checked_sub(1)
        .and_then(|n| n.checked_mul(stride))
        .and_then(|n| colour_offset.checked_add(n))
    else {
        return -3;
    };
    if last_start.checked_add(4).map_or(true, |end| end > len) {
        return -3;
    }

    // Validate the entire stream first. A mismatch must never leave a partially
    // modified FBCLAY block behind.
    for vertex in 0..vertex_count {
        let Some(offset) = vertex.checked_mul(stride)
            .and_then(|n| colour_offset.checked_add(n)) else {
            return -3;
        };
        if bytes[offset..offset + 4] != [0xff, 0xff, 0xff, 0xff] {
            return -4;
        }
    }

    for vertex in 0..vertex_count {
        let offset = colour_offset + vertex * stride;
        bytes[offset] = red;
        bytes[offset + 1] = green;
        bytes[offset + 2] = blue;
        bytes[offset + 3] = 0xff;
    }
    0
}


fn find_bytes(data: &[u8], needle: &[u8], from: usize) -> Option<usize> {
    if needle.is_empty() || from > data.len() || needle.len() > data.len().saturating_sub(from) {
        return None;
    }
    data[from..].windows(needle.len()).position(|window| window == needle).map(|p| p + from)
}

fn find_unique(data: &[u8], needle: &[u8]) -> Option<usize> {
    let first = find_bytes(data, needle, 0)?;
    if find_bytes(data, needle, first + needle.len()).is_some() {
        None
    } else {
        Some(first)
    }
}

fn patch_named_group_scale(data: &mut [u8], group_name: &str) -> bool {
    let marker = format!("\"name\":\"{}\"", group_name);
    let Some(group) = find_unique(data, marker.as_bytes()) else { return false; };
    let entity_start = group + marker.len();
    let entity_end = find_bytes(data, b"{\"id\":", entity_start).unwrap_or(data.len());

    let original_scale = b"\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}";
    let hidden_scale = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
    let Some(scale) = find_bytes(data, original_scale, group) else { return false; };
    if scale >= entity_end || find_bytes(data, original_scale, scale + original_scale.len())
        .is_some_and(|next| next < entity_end) || original_scale.len() != hidden_scale.len() {
        return false;
    }

    let position_marker = b"\"localPosition\":{\"x\":";
    let Some(position) = find_bytes(data, position_marker, group) else { return false; };
    if position >= entity_end { return false; }
    let Some(relative_end) = find_bytes(data, b"}", position) else { return false; };
    let position_end = relative_end;
    if position_end >= entity_end { return false; }

    let mut position_json = data[position..=position_end].to_vec();
    for axis in [b"x".as_slice(), b"y".as_slice(), b"z".as_slice()] {
        let mut key = Vec::with_capacity(3);
        key.push(b'"');
        key.extend_from_slice(axis);
        key.extend_from_slice(b"\":");
        let Some(key_at) = find_bytes(&position_json, &key, 0) else { return false; };
        let value_at = key_at + key.len();
        let Some(value_end_rel) = position_json[value_at..].iter().position(|b| *b == b',' || *b == b'}') else {
            return false;
        };
        let value_end = value_at + value_end_rel;
        let number = &position_json[value_at..value_end];
        if number.is_empty() { return false; }
        let mut zero = vec![b'0'; number.len()];
        if number.contains(&b'.') {
            if number.len() < 2 { return false; }
            zero[1] = b'.';
        }
        position_json[value_at..value_end].copy_from_slice(&zero);
    }

    data[scale..scale + hidden_scale.len()].copy_from_slice(hidden_scale);
    data[position..=position_end].copy_from_slice(&position_json);
    true
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_entry_scene(data: *mut u8, len: usize) -> i32 {
    if data.is_null() || len == 0 { return -1; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    let mut working = bytes.to_vec();

    let original_tint = b"\"x\":0.4000000059604645,\"y\":0.10000000149011612,\"z\":0.5,\"w\":0.0";
    let replacement_tint = b"\"x\":1.0000000000000000,\"y\":0.0000000000000000,\"z\":0.00,\"w\":0.0";
    if original_tint.len() != replacement_tint.len() { return -2; }
    let Some(tint) = find_unique(&working, original_tint) else { return -3; };
    working[tint..tint + replacement_tint.len()].copy_from_slice(replacement_tint);

    let sky_marker = b"\"name\":\"pathway_light_sky\"";
    let Some(sky) = find_unique(&working, sky_marker) else { return -4; };
    let original_scale = b"\"localScale\":{\"x\":1.0000001192092896,\"y\":1.0,\"z\":1.0000001192092896}";
    let normalized_scale = b"\"localScale\":{\"x\":1.0000000000000000,\"y\":1.0,\"z\":1.0000000000000000}";
    if original_scale.len() != normalized_scale.len() { return -5; }
    let entity_end = find_bytes(&working, b"{\"id\":", sky + sky_marker.len()).unwrap_or(working.len());
    let Some(scale) = find_bytes(&working, original_scale, sky) else { return -6; };
    if scale >= entity_end { return -7; }
    working[scale..scale + normalized_scale.len()].copy_from_slice(normalized_scale);

    bytes.copy_from_slice(&working);
    0
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_transition_scene(data: *mut u8, len: usize) -> i32 {
    if data.is_null() || len != 24377 { return -1; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    let mut working = bytes.to_vec();
    let marker = b"\"name\":\"sky_paint_dark\"";
    let Some(entity) = find_unique(&working, marker) else { return -2; };
    let original = b"\"localScale\":{\"x\":1.0,\"y\":0.9999999403953552,\"z\":1.0}";
    let hidden = b"\"localScale\":{\"x\":0.0,\"y\":0.0000000000000000,\"z\":0.0}";
    if original.len() != hidden.len() { return -3; }
    let Some(scale) = find_bytes(&working, original, entity) else { return -4; };
    let entity_end = find_bytes(&working, b"{\"id\":", entity + marker.len()).unwrap_or(working.len());
    if scale >= entity_end || find_bytes(&working, original, scale + original.len()).is_some() {
        return -5;
    }
    working[scale..scale + hidden.len()].copy_from_slice(hidden);
    bytes.copy_from_slice(&working);
    0
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_particle_effects(
    data: *mut u8,
    len: usize,
    snowflakes_disabled: u8,
    wind_disabled: u8,
) -> i32 {
    if data.is_null() || len != 21583 { return -1; }
    if snowflakes_disabled == 0 && wind_disabled == 0 { return -2; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    let mut working = bytes.to_vec();

    if snowflakes_disabled != 0
        && (!patch_named_group_scale(&mut working, "particles_group1")
            || !patch_named_group_scale(&mut working, "particles_group2")) {
        return -3;
    }
    if wind_disabled != 0 && !patch_named_group_scale(&mut working, "wind_group") {
        return -4;
    }

    bytes.copy_from_slice(&working);
    0
}



mod library;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct HqbStringView {
    pub data: *const u8,
    pub len: usize,
}

fn view_matches(view: &HqbStringView, candidate: &[u8]) -> bool {
    if view.data.is_null() || view.len != candidate.len() {
        return false;
    }
    // SAFETY: each view is a JNI-owned readable byte span for this call.
    unsafe { slice::from_raw_parts(view.data, view.len) == candidate }
}

const HIDDEN_PACKAGES: [&[u8]; 6] = [
    b"com.oculus.browser",
    b"com.oculus.store",
    b"com.oculus.socialplatform",
    b"messenger_system_app",
    b"com.threethan.launcher",
    b"com.threethan.launcher.metastore",
];
const LIGHTNING_PACKAGES: [&[u8]; 2] = [
    b"com.threethan.launcher",
    b"com.threethan.launcher.metastore",
];

fn package_is_hidden(package: &HqbStringView) -> bool {
    if package.data.is_null() { return false; }
    // SAFETY: JNI owns this readable byte span for this call.
    let value = unsafe { slice::from_raw_parts(package.data, package.len) };
    HIDDEN_PACKAGES.iter().any(|entry| value == *entry)
}

fn text_contains_hidden_package(text: &HqbStringView) -> bool {
    if text.data.is_null() || text.len == 0 { return false; }
    // SAFETY: JNI owns this readable byte span for this call.
    let value = unsafe { slice::from_raw_parts(text.data, text.len) };
    HIDDEN_PACKAGES.iter().any(|entry| value.windows(entry.len()).any(|part| part == *entry))
}

#[no_mangle]
pub unsafe extern "C" fn hqb_is_hidden_package(value: *const u8, len: usize) -> u8 {
    if value.is_null() { return 0; }
    let view = HqbStringView { data: value, len };
    u8::from(package_is_hidden(&view))
}

#[no_mangle]
pub unsafe extern "C" fn hqb_contains_hidden_package(value: *const u8, len: usize) -> u8 {
    if value.is_null() { return 0; }
    let view = HqbStringView { data: value, len };
    u8::from(text_contains_hidden_package(&view))
}

#[no_mangle]
pub unsafe extern "C" fn hqb_is_lightning_package(value: *const u8, len: usize) -> u8 {
    if value.is_null() { return 0; }
    // SAFETY: JNI owns this readable byte span for this call.
    let value = unsafe { slice::from_raw_parts(value, len) };
    u8::from(LIGHTNING_PACKAGES.iter().any(|entry| value == *entry))
}

/// Filter package arrays without changing order. Output byte 1 means retained.
#[no_mangle]
pub unsafe extern "C" fn hqb_filter_packages(
    packages: *const HqbStringView,
    count: usize,
    keep_out: *mut u8,
) -> i32 {
    if count > 0 && (packages.is_null() || keep_out.is_null()) { return -1; }
    // SAFETY: JNI supplies valid pointer/length pairs for this call.
    let packages = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(packages, count) } };
    let keep = if count == 0 { &mut [] } else { unsafe { slice::from_raw_parts_mut(keep_out, count) } };
    for (index, package) in packages.iter().enumerate() {
        keep[index] = if package_is_hidden(package) { 0 } else { 1 };
    }
    0
}

/// Filter the Dock's ordered model. Kinds: 0=app/unknown, 1=Library,
/// 2=divider, 3=navigation. Recent apps are deliberately unlimited.
#[no_mangle]
pub unsafe extern "C" fn hqb_filter_dock_items(
    packages: *const HqbStringView,
    kinds: *const HqbStringView,
    count: usize,
    keep_out: *mut u8,
    pinned_count_out: *mut u32,
    recent_count_out: *mut u32,
) -> i32 {
    if (count > 0 && (packages.is_null() || kinds.is_null() || keep_out.is_null()))
        || pinned_count_out.is_null() || recent_count_out.is_null() {
        return -1;
    }
    // SAFETY: the JNI bridge owns all buffers for the duration of this call.
    let packages = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(packages, count) } };
    let kinds = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(kinds, count) } };
    let keep = if count == 0 { &mut [] } else { unsafe { slice::from_raw_parts_mut(keep_out, count) } };
    let mut seen_divider = false;
    let mut pinned = 0u32;
    let mut recent = 0u32;

    for index in 0..count {
        let kind = if view_matches(&kinds[index], b"LIBRARY") { 1 }
            else if view_matches(&kinds[index], b"DIVIDER") { 2 }
            else if view_matches(&kinds[index], b"NAVIGATION_ITEM") { 3 }
            else { 0 };
        if kind == 2 {
            seen_divider = true;
            keep[index] = 1;
            continue;
        }
        if kind == 1 {
            keep[index] = 1;
            continue;
        }
        if package_is_hidden(&packages[index]) {
            keep[index] = 0;
            continue;
        }
        keep[index] = 1;
        if !seen_divider {
            pinned = pinned.saturating_add(1);
        } else if kind != 3 {
            recent = recent.saturating_add(1);
        }
    }

    if recent == 0 {
        for index in 0..count {
            if view_matches(&kinds[index], b"DIVIDER") {
                keep[index] = 0;
            }
        }
    }
    unsafe {
        *pinned_count_out = pinned;
        *recent_count_out = recent;
    }
    0
}


/// Produce a stable Dock permutation with every Library slot at the far right.
/// All non-Library items retain their source order. The returned indices address
/// the original item array and are consumed by the Java ViewModel adapter.
#[no_mangle]
pub unsafe extern "C" fn hqb_order_dock_items(
    kinds: *const HqbStringView,
    count: usize,
    order_out: *mut i32,
) -> i32 {
    if count > 0 && (kinds.is_null() || order_out.is_null()) { return -1; }
    let kinds = if count == 0 { &[] } else {
        // SAFETY: JNI owns count readable kind views for this call.
        unsafe { slice::from_raw_parts(kinds, count) }
    };
    let order = if count == 0 { &mut [] } else {
        // SAFETY: JNI provides count writable output indices.
        unsafe { slice::from_raw_parts_mut(order_out, count) }
    };
    let mut cursor = 0usize;
    for index in 0..count {
        if !view_matches(&kinds[index], b"LIBRARY") {
            order[cursor] = index as i32;
            cursor += 1;
        }
    }
    for index in 0..count {
        if view_matches(&kinds[index], b"LIBRARY") {
            order[cursor] = index as i32;
            cursor += 1;
        }
    }
    0
}

/// Group task candidates by package while filtering framework/system UI packages.
/// Output: -1 excluded, -2 duplicate task ID, >=0 stable package-group index.
#[no_mangle]
pub unsafe extern "C" fn hqb_group_task_candidates(
    packages: *const HqbStringView,
    task_ids: *const i32,
    count: usize,
    group_out: *mut i32,
    group_count_out: *mut u32,
) -> i32 {
    if count > 0 && (packages.is_null() || task_ids.is_null() || group_out.is_null())
        || group_count_out.is_null() {
        return -1;
    }
    let packages = if count == 0 { &[] } else {
        // SAFETY: caller provides count readable HqbStringView entries.
        unsafe { slice::from_raw_parts(packages, count) }
    };
    let task_ids = if count == 0 { &[] } else {
        // SAFETY: caller provides count readable task IDs.
        unsafe { slice::from_raw_parts(task_ids, count) }
    };
    let output = if count == 0 { &mut [] } else {
        // SAFETY: caller provides count writable output entries.
        unsafe { slice::from_raw_parts_mut(group_out, count) }
    };

    let excluded: [&[u8]; 5] = [
        b"android",
        b"com.android.systemui",
        b"com.oculus.systemux",
        b"com.oculus.vrshell",
        b"dev.hidequestbloat",
    ];
    let mut group_packages: Vec<&[u8]> = Vec::new();
    let mut group_task_ids: Vec<Vec<i32>> = Vec::new();

    for index in 0..count {
        let view = &packages[index];
        if view.data.is_null() || view.len == 0 {
            output[index] = -1;
            continue;
        }
        // SAFETY: each view references a readable UTF-8 byte sequence for this call.
        let name = unsafe { slice::from_raw_parts(view.data, view.len) };
        if excluded.iter().any(|blocked| *blocked == name) {
            output[index] = -1;
            continue;
        }

        let group = match group_packages.iter().position(|existing| *existing == name) {
            Some(group) => group,
            None => {
                group_packages.push(name);
                group_task_ids.push(Vec::new());
                group_packages.len() - 1
            }
        };
        let task_id = task_ids[index];
        if group_task_ids[group].contains(&task_id) {
            output[index] = -2;
        } else {
            group_task_ids[group].push(task_id);
            output[index] = group as i32;
        }
    }

    // SAFETY: output pointer was checked and points to writable u32.
    unsafe { *group_count_out = group_packages.len().min(u32::MAX as usize) as u32; }
    0
}

#[repr(C)]
pub struct HqbDockLayout {
    pub content_width: i32,
    pub panel_width: i32,
    pub strip_shift: i32,
    pub library_shift: i32,
}

const DOCK_LENGTH_EXTRA_MIN: i32 = -100;
const DOCK_LENGTH_EXTRA_MAX: i32 = 200;
const DOCK_LENGTH_EXTRA_STEP: i32 = 25;
const DOCK_MIN_LEFT_GAP_PX: i64 = 6;
const DOCK_MIN_RIGHT_GAP_PX: i64 = 6;
// Keep 100 px of adjustable reserve in Auto mode so the full negative slider travel
// can shorten the panel without pushing app tiles into the clock or Library.
const DOCK_BASE_LEFT_GAP_PX: i64 = 56;
const DOCK_BASE_RIGHT_GAP_PX: i64 = 56;

/// Clamp and quantize the manual Dock-length preference in Rust, the single source of truth.
#[no_mangle]
pub extern "C" fn hqb_normalize_dock_length_extra(value: i32) -> i32 {
    let clamped = value.clamp(DOCK_LENGTH_EXTRA_MIN, DOCK_LENGTH_EXTRA_MAX);
    if clamped >= 0 {
        ((clamped + DOCK_LENGTH_EXTRA_STEP / 2) / DOCK_LENGTH_EXTRA_STEP)
            * DOCK_LENGTH_EXTRA_STEP
    } else {
        -(((-clamped + DOCK_LENGTH_EXTRA_STEP / 2) / DOCK_LENGTH_EXTRA_STEP)
            * DOCK_LENGTH_EXTRA_STEP)
    }
}

/// Compute Dock geometry while preserving clearance for the status pill and Library.
///
/// The app row is centred in the usable span between the independently measured left
/// status clearance and right Library clearance. This avoids reserving the larger of
/// those margins on both sides, which made negative length adjustments almost inert.
/// `extra_width` is normalized to the supported −100…+200 px range in 5 px steps.
///
/// Java applies `strip_shift` to the right-aligned DynamicAppsView.
#[no_mangle]
pub extern "C" fn hqb_compute_dock_layout(
    slot_width: i32,
    item_count: i32,
    visible_content_width: i32,
    status_right: i32,
    extra_width: i32,
    max_panel_width: i32,
    library_width: i32,
    edge_inset: i32,
) -> HqbDockLayout {
    let slot = slot_width.max(0) as i64;
    let count = item_count.max(0) as i64;
    let visible = visible_content_width.max(0) as i64;
    // Java supplies the exact combined app + Library extent after measuring the
    // real tile pitch. Keep the slot-count estimate only as a cold-start fallback.
    let content = if visible > 0 { visible } else { slot.saturating_mul(count) };
    let library = (library_width.max(0) as i64).min(content);
    let apps = content - library;
    let status = status_right.max(0) as i64;
    let inset = (edge_inset as i64).saturating_abs();
    let extra = hqb_normalize_dock_length_extra(extra_width) as i64;
    let max_panel = (max_panel_width.max(0) as i64).max(content);

    // Keep the icon row centred, but reserve only a compact outer gap. The right
    // clearance must still fit the actual Library control and its edge inset.
    let left_min = status.saturating_add(inset).saturating_add(DOCK_MIN_LEFT_GAP_PX);
    let right_min = inset.saturating_add(library).saturating_add(DOCK_MIN_RIGHT_GAP_PX);
    let left_base = status.saturating_add(inset).saturating_add(DOCK_BASE_LEFT_GAP_PX);
    let right_base = inset.saturating_add(library).saturating_add(DOCK_BASE_RIGHT_GAP_PX);

    let min_panel = apps.saturating_add(left_min).saturating_add(right_min);
    let base_panel = apps.saturating_add(left_base).saturating_add(right_base);
    let requested = base_panel.saturating_add(extra);
    let panel = requested.max(min_panel).min(max_panel.max(min_panel));
    let free_span = panel.saturating_sub(apps).saturating_sub(left_min)
        .saturating_sub(right_min).max(0);
    // Keep equal visual breathing room inside the safe span, not across the whole panel.
    let app_start = left_min.saturating_add(free_span / 2);
    // The app strip is right-aligned by BarView; convert its natural origin to
    // the safe-span app origin while retaining the Library extent.
    let strip_shift = (panel - content) - app_start;
    let library_shift = if library > 0 {
        (panel - inset - library) - (app_start + apps)
    } else {
        0
    };
    HqbDockLayout {
        content_width: content.min(i32::MAX as i64) as i32,
        panel_width: panel.min(i32::MAX as i64) as i32,
        strip_shift: strip_shift.min(i32::MAX as i64) as i32,
        library_shift: library_shift.max(0).min(i32::MAX as i64) as i32,
    }
}



/// Persistent correction shared by the per-frame Dock synchronizer.
/// Android supplies measured screen coordinates; all alignment arithmetic lives here.
static DOCK_SYNC_CORRECTION_BITS: AtomicU32 = AtomicU32::new(0.0f32.to_bits());

#[no_mangle]
pub extern "C" fn hqb_dock_sync_prepare_translation(target_translation: f32) -> f32 {
    target_translation
        + f32::from_bits(DOCK_SYNC_CORRECTION_BITS.load(Ordering::Relaxed))
}

#[no_mangle]
pub extern "C" fn hqb_dock_sync_translation(
    target_translation: f32,
    app_left: i32,
    app_right: i32,
    status_right: i32,
    library_parent_left: i32,
) -> f32 {
    let mut correction = f32::from_bits(DOCK_SYNC_CORRECTION_BITS.load(Ordering::Relaxed));
    let valid = app_left != i32::MIN
        && app_right != i32::MIN
        && status_right != i32::MIN
        && library_parent_left != i32::MIN
        && app_right >= app_left;

    if valid {
        let left_gap = (app_left as i64 - status_right as i64) as f32;
        let right_gap = (library_parent_left as i64 - app_right as i64) as f32;
        let delta = (right_gap - left_gap) * 0.5;
        if delta.is_finite() && delta.abs() > 0.5 {
            correction = (correction + delta).clamp(-500.0, 500.0);
            DOCK_SYNC_CORRECTION_BITS.store(correction.to_bits(), Ordering::Relaxed);
        }
    }

    target_translation + correction
}

#[cfg(test)]
mod tests {
    use super::*;



    fn sv(value: &[u8]) -> HqbStringView {
        HqbStringView { data: value.as_ptr(), len: value.len() }
    }


    #[test]
    fn hidden_package_policy_is_exact_and_covers_all_configured_packages() {
        let hidden: [&[u8]; 6] = [
            b"com.oculus.browser", b"com.oculus.store", b"com.oculus.socialplatform",
            b"messenger_system_app", b"com.threethan.launcher",
            b"com.threethan.launcher.metastore",
        ];
        for package in hidden { assert!(package_is_hidden(&sv(package))); }
        assert!(!package_is_hidden(&sv(b"com.oculus.browser.extra")));
        assert!(!package_is_hidden(&sv(b"com.example.visible")));
    }

    #[test]
    fn hidden_item_text_uses_substring_matching() {
        assert!(text_contains_hidden_package(&sv(b"DockItem{package=com.oculus.browser}")));
        assert!(!text_contains_hidden_package(&sv(b"com.example.visible")));
        assert!(!text_contains_hidden_package(&sv(b"")));
    }

    #[test]
    fn lightning_policy_contains_only_both_launcher_variants() {
        assert!(LIGHTNING_PACKAGES.iter().any(|p| *p == b"com.threethan.launcher"));
        assert!(LIGHTNING_PACKAGES.iter().any(|p| *p == b"com.threethan.launcher.metastore"));
        assert!(!LIGHTNING_PACKAGES.iter().any(|p| *p == b"com.oculus.browser"));
    }

    #[test]
    fn package_filter_preserves_visible_apps_and_removes_hidden_packages() {
        let packages = [sv(b"com.example.visible"), sv(b"com.oculus.browser")];
        let mut keep = [0u8; 2];
        let result = unsafe {
            hqb_filter_packages(packages.as_ptr(), 2, keep.as_mut_ptr())
        };
        assert_eq!(result, 0);
        assert_eq!(keep, [1, 0]);
    }

    #[test]
    fn dock_filter_preserves_library_and_has_no_recent_limit() {
        let packages = [
            sv(b"com.example.pinned"),
            sv(b""),
            sv(b"com.example.recent1"),
            sv(b"com.example.recent2"),
            sv(b"com.example.recent3"),
            sv(b""),
        ];
        let kinds = [
            sv(b"APP"), sv(b"DIVIDER"), sv(b"APP"),
            sv(b"APP"), sv(b"APP"), sv(b"LIBRARY"),
        ];
        let mut keep = [0u8; 6];
        let mut pinned = 0u32;
        let mut recent = 0u32;
        let result = unsafe {
            hqb_filter_dock_items(
                packages.as_ptr(), kinds.as_ptr(), 6,
                keep.as_mut_ptr(), &mut pinned, &mut recent,
            )
        };
        assert_eq!(result, 0);
        assert_eq!(keep, [1, 1, 1, 1, 1, 1]);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 3);
    }


    #[test]
    fn dock_order_moves_library_to_right_edge_without_reordering_other_items() {
        let kinds = [
            sv(b"APP"), sv(b"LIBRARY"), sv(b"APP"),
            sv(b"DIVIDER"), sv(b"NAVIGATION_ITEM"), sv(b"LIBRARY"),
        ];
        let mut order = [0i32; 6];
        assert_eq!(unsafe { hqb_order_dock_items(kinds.as_ptr(), kinds.len(), order.as_mut_ptr()) }, 0);
        assert_eq!(order, [0, 2, 3, 4, 1, 5]);
    }

    #[test]
    fn dock_order_without_library_is_identity() {
        let kinds = [sv(b"APP"), sv(b"DIVIDER"), sv(b"NAVIGATION_ITEM")];
        let mut order = [0i32; 3];
        assert_eq!(unsafe { hqb_order_dock_items(kinds.as_ptr(), kinds.len(), order.as_mut_ptr()) }, 0);
        assert_eq!(order, [0, 1, 2]);
    }

    #[test]
    fn task_candidates_filter_excluded_packages_and_group_duplicate_tasks() {
        let packages = [
            sv(b"com.example.alpha"),
            sv(b"android"),
            sv(b"com.example.beta"),
            sv(b"com.example.alpha"),
            sv(b"com.example.alpha"),
            sv(b"dev.hidequestbloat"),
            sv(b"com.example.beta"),
        ];
        let task_ids = [10, 1, 20, 11, 10, 2, -1];
        let mut groups = [0i32; 7];
        let mut group_count = 0u32;
        let result = unsafe {
            hqb_group_task_candidates(
                packages.as_ptr(), task_ids.as_ptr(), packages.len(),
                groups.as_mut_ptr(), &mut group_count,
            )
        };
        assert_eq!(result, 0);
        assert_eq!(group_count, 2);
        assert_eq!(groups, [0, -1, 1, 0, -2, -1, 1]);
    }

    #[test]
    fn dock_layout_centres_apps_and_places_library_at_the_right_inset() {
        let base = hqb_compute_dock_layout(64, 10, 640, 100, 0, 3600, 64, 0);
        assert_eq!(base.content_width, 640);
        assert_eq!(base.panel_width, 852);
        assert_eq!(base.strip_shift, 56);
        assert_eq!(base.library_shift, 56);
        let app_left = base.panel_width - base.content_width - base.strip_shift;
        assert_eq!(app_left + (base.content_width - 64) / 2, 444);
        assert_eq!(app_left + (base.content_width - 64)
                   + base.library_shift + 64, base.panel_width);

        let wider = hqb_compute_dock_layout(64, 10, 640, 100, 200, 3600, 64, 0);
        assert_eq!(wider.panel_width, 1052);
        assert_eq!(wider.library_shift, 156);

        let narrower = hqb_compute_dock_layout(64, 10, 640, 100, -100, 3600, 64, 0);
        assert_eq!(narrower.panel_width, 752);
        assert_eq!(narrower.library_shift, 6);
        assert_eq!(base.panel_width - narrower.panel_width, 100);
        let below_range = hqb_compute_dock_layout(64, 10, 640, 100, -200, 3600, 64, 0);
        assert_eq!(below_range.panel_width, narrower.panel_width);

        let inset = hqb_compute_dock_layout(64, 10, 640, 100, 0, 3600, 64, 20);
        assert_eq!(inset.panel_width, 892);
        assert_eq!(inset.library_shift, 56);

        let clock_left = hqb_compute_dock_layout(64, 10, 640, 100, 0, 3600, 64, -20);
        assert_eq!(clock_left.panel_width, 892);
        assert_eq!(clock_left.library_shift, 56);

        // A 72 px pitch with a 64 px final tile gives 712 px for ten app tiles,
        // not 720 px: the trailing inter-item gap is not part of the content.
        let exact = hqb_compute_dock_layout(72, 10, 712 + 64, 100, 0, 3600, 64, 0);
        assert_eq!(exact.content_width, 776);
        assert_eq!(exact.panel_width, 988);
        assert_eq!(exact.strip_shift, 56);
        assert_eq!(exact.library_shift, 56);

        let standalone = hqb_compute_dock_layout(72, 10, 712, 100, 0, 3600, 0, 0);
        assert_eq!(standalone.content_width, 712);
        assert_eq!(standalone.panel_width, 924);
        assert_eq!(standalone.strip_shift, 56);
        assert_eq!(standalone.library_shift, 0);

        let more_icons = hqb_compute_dock_layout(72, 12, 856, 100, 0, 3600, 0, 0);
        let app_left = more_icons.panel_width - more_icons.content_width
            - more_icons.strip_shift;
        assert_eq!(app_left, 156);
        assert!(more_icons.content_width > standalone.content_width);
    }

    #[test]
    fn dock_length_preference_is_clamped_and_quantized_in_rust() {
        assert_eq!(hqb_normalize_dock_length_extra(-1000), -100);
        assert_eq!(hqb_normalize_dock_length_extra(-103), -100);
        assert_eq!(hqb_normalize_dock_length_extra(-97), -100);
        assert_eq!(hqb_normalize_dock_length_extra(-2), 0);
        assert_eq!(hqb_normalize_dock_length_extra(3), 0);
        assert_eq!(hqb_normalize_dock_length_extra(13), 25);
        assert_eq!(hqb_normalize_dock_length_extra(198), 200);
        assert_eq!(hqb_normalize_dock_length_extra(999), 200);
    }

    #[test]
    fn dock_sync_balances_bounds_clamps_correction_and_handles_missing_geometry() {
        DOCK_SYNC_CORRECTION_BITS.store(0.0f32.to_bits(), Ordering::Relaxed);
        // Left gap 200, right gap 100: move the strip 50 px left.
        let corrected = hqb_dock_sync_translation(20.0, 400, 900, 200, 1000);
        assert!((corrected + 30.0).abs() < 0.001);
        // The translated row now has equal 150 px gaps, so no further drift.
        let stable = hqb_dock_sync_translation(20.0, 350, 850, 200, 1000);
        assert!((stable + 30.0).abs() < 0.001);

        DOCK_SYNC_CORRECTION_BITS.store(0.0f32.to_bits(), Ordering::Relaxed);
        let positive = hqb_dock_sync_translation(0.0, 1000, 1200, 0, 3000);
        assert!((positive - 400.0).abs() < 0.001);
        let bounded = hqb_dock_sync_translation(0.0, 10000, 10200, 0, 22000);
        assert!((bounded - 500.0).abs() < 0.001);
        let missing = hqb_dock_sync_translation(12.0, i32::MIN, 0, 0, 0);
        assert!((missing - 512.0).abs() < 0.001);
        DOCK_SYNC_CORRECTION_BITS.store(0.0f32.to_bits(), Ordering::Relaxed);
    }

    #[test]
    fn accepts_valid_fbclay_header() {
        let mut bytes = [0u8; 32];
        bytes[..16].copy_from_slice(FBCLAY_MAGIC);
        bytes[16..20].copy_from_slice(&24u32.to_le_bytes());
        let mut index = 0;
        let result = unsafe {
            hqb_validate_fbclay_header(bytes.as_ptr(), bytes.len(), &mut index)
        };
        assert_eq!(result, 0);
        assert_eq!(index, 24);
    }

    #[test]
    fn rejects_invalid_mesh_without_partial_changes() {
        let mut bytes = vec![0u8; 28];
        bytes[4..8].copy_from_slice(b"MESH");
        bytes[8..12].copy_from_slice(&[0xff, 0xff, 0xff, 0xff]);
        bytes[20..24].copy_from_slice(&[0x00, 0xff, 0xff, 0xff]);
        let original = bytes.clone();
        let result = unsafe {
            hqb_recolour_mesh(bytes.as_mut_ptr(), bytes.len(), 28, 8, 2, 12, 0x12, 0x12, 0x14)
        };
        assert_eq!(result, -4);
        assert_eq!(bytes, original);
    }

    #[test]
    fn recolours_only_after_full_layout_validation() {
        let mut bytes = vec![0u8; 28];
        bytes[4..8].copy_from_slice(b"MESH");
        bytes[8..12].copy_from_slice(&[0xff, 0xff, 0xff, 0xff]);
        bytes[20..24].copy_from_slice(&[0xff, 0xff, 0xff, 0xff]);
        let result = unsafe {
            hqb_recolour_mesh(bytes.as_mut_ptr(), bytes.len(), 28, 8, 2, 12, 0x12, 0x12, 0x14)
        };
        assert_eq!(result, 0);
        assert_eq!(&bytes[8..12], &[0x12, 0x12, 0x14, 0xff]);
        assert_eq!(&bytes[20..24], &[0x12, 0x12, 0x14, 0xff]);
    }
}
