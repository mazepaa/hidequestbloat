#![deny(unsafe_op_in_unsafe_fn)]

use core::slice;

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



use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

#[derive(Clone, Copy)]
struct TapState {
    last_tap_ms: u64,
}

static LIBRARY_TAPS: OnceLock<Mutex<HashMap<u64, TapState>>> = OnceLock::new();

fn library_taps() -> &'static Mutex<HashMap<u64, TapState>> {
    LIBRARY_TAPS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Returns 0 for a duplicate event, 1 for a first tap, 2 for a double tap.
#[no_mangle]
pub extern "C" fn hqb_library_tap_decision(
    root: u64,
    now_ms: u64,
    duplicate_guard_ms: u64,
    double_tap_ms: u64,
) -> i32 {
    if root == 0 || double_tap_ms < duplicate_guard_ms {
        return -1;
    }
    let Ok(mut taps) = library_taps().lock() else {
        return -2;
    };
    if let Some(previous) = taps.get(&root).copied() {
        let elapsed = now_ms.saturating_sub(previous.last_tap_ms);
        if elapsed < duplicate_guard_ms {
            return 0;
        }
        if elapsed <= double_tap_ms {
            taps.remove(&root);
            return 2;
        }
    }
    taps.insert(root, TapState { last_tap_ms: now_ms });
    1
}

#[no_mangle]
pub extern "C" fn hqb_library_tap_reset(root: u64) {
    if let Ok(mut taps) = library_taps().lock() {
        taps.remove(&root);
    }
}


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
    // SAFETY: callers provide each view as a readable UTF-8 byte span.
    unsafe { slice::from_raw_parts(view.data, view.len) == candidate }
}

fn package_is_hidden(package: &HqbStringView, hidden: &[HqbStringView]) -> bool {
    hidden.iter().any(|entry| {
        if entry.data.is_null() || package.data.is_null() || entry.len != package.len {
            return false;
        }
        // SAFETY: both spans are owned by the JNI bridge for this call.
        unsafe {
            slice::from_raw_parts(package.data, package.len)
                == slice::from_raw_parts(entry.data, entry.len)
        }
    })
}


const LIGHTNING_SIDELOAD: &[u8] = b"com.threethan.launcher";
const LIGHTNING_METASTORE: &[u8] = b"com.threethan.launcher.metastore";

fn is_library_navigation_item(item: &HqbStringView) -> bool {
    view_matches(item, b"aui_bar_library")
        || view_matches(item, b"AUI_BAR_LIBRARY")
        || view_matches(item, b"navigation_button_library")
}

/// Keep existing hidden items, always unhide the stock Library control, and
/// keep both Lightning Launcher variants hidden from the navigator.
#[no_mangle]
pub unsafe extern "C" fn hqb_normalize_navigator_hidden(
    items: *const HqbStringView,
    count: usize,
    output: *mut HqbStringView,
    capacity: usize,
    output_count: *mut usize,
) -> i32 {
    if (count > 0 && items.is_null()) || output.is_null() || output_count.is_null()
        || capacity < count.saturating_add(2) {
        return -1;
    }
    let input = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(items, count) } };
    let out = unsafe { slice::from_raw_parts_mut(output, capacity) };
    let mut written = 0usize;

    for item in input {
        if is_library_navigation_item(item) {
            continue;
        }
        out[written] = *item;
        written += 1;
    }

    let contains = |needle: &[u8], current: &[HqbStringView]| {
        current.iter().any(|entry| view_matches(entry, needle))
    };
    if !contains(LIGHTNING_SIDELOAD, &out[..written]) {
        out[written] = HqbStringView {
            data: LIGHTNING_SIDELOAD.as_ptr(),
            len: LIGHTNING_SIDELOAD.len(),
        };
        written += 1;
    }
    if !contains(LIGHTNING_METASTORE, &out[..written]) {
        out[written] = HqbStringView {
            data: LIGHTNING_METASTORE.as_ptr(),
            len: LIGHTNING_METASTORE.len(),
        };
        written += 1;
    }

    unsafe { *output_count = written; }
    0
}

/// Filter package arrays without changing order. Output byte 1 means retained.
#[no_mangle]
pub unsafe extern "C" fn hqb_filter_packages(
    packages: *const HqbStringView,
    count: usize,
    hidden: *const HqbStringView,
    hidden_count: usize,
    keep_out: *mut u8,
) -> i32 {
    if (count > 0 && (packages.is_null() || keep_out.is_null()))
        || (hidden_count > 0 && hidden.is_null()) {
        return -1;
    }
    // SAFETY: pointer/length pairs are supplied by the JNI bridge for this call.
    let packages = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(packages, count) } };
    let hidden = if hidden_count == 0 {
        &[]
    } else {
        unsafe { slice::from_raw_parts(hidden, hidden_count) }
    };
    let keep = if count == 0 { &mut [] } else { unsafe { slice::from_raw_parts_mut(keep_out, count) } };
    for (index, package) in packages.iter().enumerate() {
        keep[index] = if package_is_hidden(package, hidden) { 0 } else { 1 };
    }
    0
}

/// Filter the Dock's ordered model. Kinds: 0=app/unknown, 1=Library,
/// 2=divider, 3=navigation. Recent apps are deliberately unlimited.
#[no_mangle]
pub unsafe extern "C" fn hqb_filter_dock_items(
    packages: *const HqbStringView,
    kinds: *const u8,
    count: usize,
    hidden: *const HqbStringView,
    hidden_count: usize,
    keep_out: *mut u8,
    pinned_count_out: *mut u32,
    recent_count_out: *mut u32,
) -> i32 {
    if (count > 0 && (packages.is_null() || kinds.is_null() || keep_out.is_null()))
        || (hidden_count > 0 && hidden.is_null())
        || pinned_count_out.is_null() || recent_count_out.is_null() {
        return -1;
    }
    // SAFETY: the JNI bridge owns all buffers for the duration of this call.
    let packages = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(packages, count) } };
    let kinds = if count == 0 { &[] } else { unsafe { slice::from_raw_parts(kinds, count) } };
    let hidden = if hidden_count == 0 {
        &[]
    } else {
        unsafe { slice::from_raw_parts(hidden, hidden_count) }
    };
    let keep = if count == 0 { &mut [] } else { unsafe { slice::from_raw_parts_mut(keep_out, count) } };
    let mut seen_divider = false;
    let mut pinned = 0u32;
    let mut recent = 0u32;

    for index in 0..count {
        let kind = kinds[index];
        if kind == 2 {
            seen_divider = true;
            keep[index] = 1;
            continue;
        }
        if kind == 1 {
            keep[index] = 1;
            continue;
        }
        if package_is_hidden(&packages[index], hidden) {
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
            if kinds[index] == 2 {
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

#[repr(C)]
pub struct HqbDockLayout {
    pub content_width: i32,
    pub panel_width: i32,
    pub center_shift: i32,
}

/// Compute the full-width dock strip and centered panel geometry.
#[no_mangle]
pub extern "C" fn hqb_compute_dock_layout(
    slot_width: i32,
    item_count: i32,
    visible_content_width: i32,
    status_right: i32,
    extra_width: i32,
    max_panel_width: i32,
) -> HqbDockLayout {
    let slot = slot_width.max(0) as i64;
    let count = item_count.max(0) as i64;
    let visible = visible_content_width.max(0) as i64;
    let content = visible.max(slot.saturating_mul(count));
    let status = status_right.max(0) as i64;
    let extra = extra_width as i64;
    let max_panel = max_panel_width.max(0) as i64;
    let left = status.saturating_add(24);
    // Keep the app strip clear of the status/clock view. When the requested
    // panel becomes narrower than a centered strip allows, anchor the strip at
    // the minimum safe left inset and consume only the right-side margin.
    let minimum_left = status.saturating_add(8);
    let minimum_panel = content.saturating_add(minimum_left).saturating_add(8);
    let requested_panel = content.saturating_add(2 * left).saturating_add(extra);
    let panel = minimum_panel.max(requested_panel.min(max_panel.max(minimum_panel)));
    let actual_left = minimum_left.max((panel - content) / 2);
    let shift = (panel - content).saturating_sub(actual_left);
    HqbDockLayout {
        content_width: content.min(i32::MAX as i64) as i32,
        panel_width: panel.min(i32::MAX as i64) as i32,
        center_shift: shift.min(i32::MAX as i64) as i32,
    }
}


#[derive(Clone, Copy)]
struct HoldState {
    down_x: f32,
    down_y: f32,
    down_ms: u64,
}

static LIBRARY_HOLDS: OnceLock<Mutex<HashMap<u64, HoldState>>> = OnceLock::new();
static LIBRARY_LAST_HOLDS: OnceLock<Mutex<HashMap<u64, u64>>> = OnceLock::new();

fn library_holds() -> &'static Mutex<HashMap<u64, HoldState>> {
    LIBRARY_HOLDS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn library_last_holds() -> &'static Mutex<HashMap<u64, u64>> {
    LIBRARY_LAST_HOLDS.get_or_init(|| Mutex::new(HashMap::new()))
}

#[no_mangle]
pub extern "C" fn hqb_library_hold_begin(root: u64, x: f32, y: f32, now_ms: u64) -> i32 {
    if root == 0 { return -1; }
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    holds.insert(root, HoldState { down_x: x, down_y: y, down_ms: now_ms });
    1
}

/// Returns 1 when movement exceeds the configured controller-ray slop and cancels the hold.
#[no_mangle]
pub extern "C" fn hqb_library_hold_move(root: u64, x: f32, y: f32, slop: f32) -> i32 {
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    let Some(state) = holds.get(&root).copied() else { return 0; };
    let dx = x - state.down_x;
    let dy = y - state.down_y;
    if dx.mul_add(dx, dy * dy) > slop.max(0.0) * slop.max(0.0) {
        holds.remove(&root);
        1
    } else {
        0
    }
}

/// Returns 1 once the hold timeout has elapsed, consuming the pending hold.
#[no_mangle]
pub extern "C" fn hqb_library_hold_expired(root: u64, now_ms: u64, timeout_ms: u64) -> i32 {
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    let Some(state) = holds.get(&root).copied() else { return 0; };
    if now_ms.saturating_sub(state.down_ms) < timeout_ms {
        return 0;
    }
    holds.remove(&root);
    1
}

#[no_mangle]
pub extern "C" fn hqb_library_hold_end(root: u64) {
    if let Ok(mut holds) = library_holds().lock() {
        holds.remove(&root);
    }
}

/// Returns 0 for a duplicate long-click event, 1 when it should launch Library.
#[no_mangle]
pub extern "C" fn hqb_library_long_click_decision(
    root: u64, now_ms: u64, debounce_ms: u64,
) -> i32 {
    if root == 0 { return -1; }
    let Ok(mut holds) = library_last_holds().lock() else { return -2; };
    if let Some(previous) = holds.get(&root).copied() {
        if now_ms.saturating_sub(previous) < debounce_ms {
            return 0;
        }
    }
    holds.insert(root, now_ms);
    1
}

#[no_mangle]
pub extern "C" fn hqb_library_was_recently_held(
    root: u64, now_ms: u64, debounce_ms: u64,
) -> i32 {
    let Ok(holds) = library_last_holds().lock() else { return -2; };
    match holds.get(&root) {
        Some(previous) if now_ms.saturating_sub(*previous) < debounce_ms => 1,
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;



    fn sv(value: &[u8]) -> HqbStringView {
        HqbStringView { data: value.as_ptr(), len: value.len() }
    }


    #[test]
    fn library_hold_state_machine_cancels_drag_and_triggers_timeout_once() {
        assert_eq!(hqb_library_hold_begin(88, 10.0, 20.0, 100), 1);
        assert_eq!(hqb_library_hold_move(88, 15.0, 25.0, 10.0), 0);
        assert_eq!(hqb_library_hold_expired(88, 500, 560), 0);
        assert_eq!(hqb_library_hold_expired(88, 660, 560), 1);
        assert_eq!(hqb_library_hold_expired(88, 700, 560), 0);

        assert_eq!(hqb_library_hold_begin(88, 10.0, 20.0, 1000), 1);
        assert_eq!(hqb_library_hold_move(88, 50.0, 20.0, 20.0), 1);
        assert_eq!(hqb_library_hold_expired(88, 2000, 560), 0);
    }

    #[test]
    fn library_long_click_debounce_is_centralized_in_rust() {
        assert_eq!(hqb_library_long_click_decision(89, 1000, 450), 1);
        assert_eq!(hqb_library_long_click_decision(89, 1200, 450), 0);
        assert_eq!(hqb_library_was_recently_held(89, 1300, 450), 1);
        assert_eq!(hqb_library_long_click_decision(89, 1500, 450), 1);
    }


    #[test]
    fn navigator_hidden_filter_always_unhides_stock_library_and_hides_lightning() {
        let items = [
            sv(b"aui_bar_library"),
            sv(b"com.example.user_hidden"),
            sv(b"AUI_BAR_LIBRARY"),
        ];
        let mut output = [HqbStringView { data: core::ptr::null(), len: 0 }; 5];
        let mut count = 0usize;
        let result = unsafe {
            hqb_normalize_navigator_hidden(
                items.as_ptr(), items.len(), output.as_mut_ptr(), output.len(), &mut count,
            )
        };
        assert_eq!(result, 0);
        let strings: Vec<&[u8]> = output[..count].iter().map(|v| unsafe {
            slice::from_raw_parts(v.data, v.len)
        }).collect();
        assert_eq!(strings, vec![
            b"com.example.user_hidden".as_slice(),
            LIGHTNING_SIDELOAD,
            LIGHTNING_METASTORE,
        ]);
    }

    #[test]
    fn package_filter_preserves_visible_apps_and_removes_hidden_packages() {
        let packages = [sv(b"com.example.visible"), sv(b"com.oculus.browser")];
        let hidden = [sv(b"com.oculus.browser")];
        let mut keep = [0u8; 2];
        let result = unsafe {
            hqb_filter_packages(packages.as_ptr(), 2, hidden.as_ptr(), 1, keep.as_mut_ptr())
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
        let kinds = [0u8, 2, 0, 0, 0, 1];
        let hidden: [HqbStringView; 0] = [];
        let mut keep = [0u8; 6];
        let mut pinned = 0u32;
        let mut recent = 0u32;
        let result = unsafe {
            hqb_filter_dock_items(
                packages.as_ptr(), kinds.as_ptr(), 6, hidden.as_ptr(), 0,
                keep.as_mut_ptr(), &mut pinned, &mut recent,
            )
        };
        assert_eq!(result, 0);
        assert_eq!(keep, [1, 1, 1, 1, 1, 1]);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 3);
    }

    #[test]
    fn library_tap_state_machine_distinguishes_single_double_and_duplicate() {
        hqb_library_tap_reset(77);
        assert_eq!(hqb_library_tap_decision(77, 1000, 85, 360), 1);
        assert_eq!(hqb_library_tap_decision(77, 1050, 85, 360), 0);
        assert_eq!(hqb_library_tap_decision(77, 1200, 85, 360), 2);
        assert_eq!(hqb_library_tap_decision(77, 1300, 85, 360), 1);
        assert_eq!(hqb_library_tap_decision(77, 1700, 85, 360), 1);
        hqb_library_tap_reset(77);
    }

    #[test]
    fn dock_layout_centres_unbounded_item_count_and_applies_signed_extra_width() {
        let base = hqb_compute_dock_layout(64, 10, 0, 100, 0, 3600);
        assert_eq!(base.content_width, 640);
        assert_eq!(base.panel_width, 888);
        assert_eq!(base.center_shift, 124);

        let wider = hqb_compute_dock_layout(64, 10, 0, 100, 200, 3600);
        assert_eq!(wider.panel_width, 1088);
        let narrower = hqb_compute_dock_layout(64, 10, 0, 100, -200, 3600);
        assert_eq!(narrower.panel_width, 756);
        assert_eq!(narrower.center_shift, 8);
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
