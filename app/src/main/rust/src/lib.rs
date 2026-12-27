#![deny(unsafe_op_in_unsafe_fn)]

use core::slice;
use core::sync::atomic::{AtomicU8, AtomicU32, Ordering};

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

/// Recolour a known MESH vertex-colour stream after validating its header and bounds.
/// RGB is replaced while each vertex's original alpha is preserved. The complete
/// layout is checked before any write, so malformed buffers are left untouched.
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

    // Validate every computed vertex address before writing anything.
    for vertex in 0..vertex_count {
        let Some(offset) = vertex.checked_mul(stride)
            .and_then(|n| colour_offset.checked_add(n)) else {
            return -3;
        };
        if offset.checked_add(4).map_or(true, |end| end > len) {
            return -3;
        }
    }

    for vertex in 0..vertex_count {
        let offset = colour_offset + vertex * stride;
        bytes[offset] = red;
        bytes[offset + 1] = green;
        bytes[offset + 2] = blue;
        // Alpha is deliberately preserved. Some VrShell meshes are not white.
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



const TRANSITION_ANIMATION: u8 = 1;
const TRANSITION_SNOWFLAKES: u8 = 2;
const TRANSITION_CLOUDS: u8 = 4;
const TRANSITION_WIND: u8 = 8;

const PATCH_SKY_PAINT: u32 = 1;
const PATCH_PATHWAY_LIGHT_SKY: u32 = 2;
const PATCH_PATHWAY_LIGHT_FLOOR: u32 = 4;
const PATCH_ENTRY_SCENE: u32 = 8;
const PATCH_TRANSITION_SCENE: u32 = 16;
const PATCH_PARTICLES: u32 = 32;

static TRANSITION_OPTIONS: AtomicU8 = AtomicU8::new(0);
static TRANSITION_COLOR: AtomicU32 = AtomicU32::new(0x121214);

#[no_mangle]
pub extern "C" fn hqb_set_transition_options(
    animation_enabled: u8,
    snowflakes_disabled: u8,
    clouds_disabled: u8,
    wind_disabled: u8,
) {
    let mut options = 0;
    if animation_enabled != 0 { options |= TRANSITION_ANIMATION; }
    if snowflakes_disabled != 0 { options |= TRANSITION_SNOWFLAKES; }
    if clouds_disabled != 0 { options |= TRANSITION_CLOUDS; }
    if wind_disabled != 0 { options |= TRANSITION_WIND; }
    TRANSITION_OPTIONS.store(options, Ordering::Release);
}

#[no_mangle]
pub extern "C" fn hqb_set_transition_color(rgb: u32) {
    TRANSITION_COLOR.store(rgb & 0x00ff_ffff, Ordering::Release);
}

/// Processes only recognised VrShell transition payloads after their normal Zstd decode.
/// Returns a bitmask of successful edits; unknown or malformed payloads remain untouched.
#[no_mangle]
pub unsafe extern "C" fn hqb_process_decoded_resource(data: *mut u8, len: usize) -> u32 {
    if data.is_null() || len < 8 { return 0; }

    let options = TRANSITION_OPTIONS.load(Ordering::Acquire);
    if options == 0 { return 0; }

    let animation = options & TRANSITION_ANIMATION != 0;
    let snowflakes = options & TRANSITION_SNOWFLAKES != 0;
    let clouds = options & TRANSITION_CLOUDS != 0;
    let wind = options & TRANSITION_WIND != 0;
    let rgb = TRANSITION_COLOR.load(Ordering::Acquire);
    let red = ((rgb >> 16) & 0xff) as u8;
    let green = ((rgb >> 8) & 0xff) as u8;
    let blue = (rgb & 0xff) as u8;
    let mut patched = 0;

    if animation {
        let mesh_layout = match len {
            48_192 => Some((17_616, 1_529, PATCH_SKY_PAINT)),
            48_800 => Some((17_648, 1_558, PATCH_PATHWAY_LIGHT_SKY)),
            34_032 => Some((12_240, 1_090, PATCH_PATHWAY_LIGHT_FLOOR)),
            _ => None,
        };
        if let Some((colour_offset, vertex_count, patch_flag)) = mesh_layout {
            let is_mesh = {
                let bytes = unsafe { slice::from_raw_parts(data, len) };
                &bytes[4..8] == b"MESH"
            };
            if is_mesh && unsafe {
                hqb_recolour_mesh(
                    data, len, len, colour_offset, vertex_count, 20, red, green, blue,
                )
            } == 0 {
                patched |= patch_flag;
            }
        }

        let is_entry_scene = {
            let bytes = unsafe { slice::from_raw_parts(data, len) };
            len <= 65_536
                && bytes.first() == Some(&b'{')
                && find_bytes(bytes, br#""x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0"#, 0).is_some()
                && find_bytes(bytes, br#""name":"pathway_light_sky""#, 0).is_some()
        };
        if is_entry_scene && unsafe { hqb_patch_entry_scene(data, len) } == 0 {
            patched |= PATCH_ENTRY_SCENE;
        }
    }

    if animation || clouds {
        let is_transition_scene = {
            let bytes = unsafe { slice::from_raw_parts(data, len) };
            len == 24_377
                && find_bytes(bytes, br#""name":"sky_paint_dark""#, 0).is_some()
        };
        if is_transition_scene && unsafe { hqb_patch_transition_scene(data, len) } == 0 {
            patched |= PATCH_TRANSITION_SCENE;
        }

    if animation || clouds {
        let is_transition_scene = {
            let bytes = unsafe { slice::from_raw_parts(data, len) };
            len == 24_377
                && find_bytes(bytes, b"\\"name\\":\\"sky_paint_dark\\"", 0).is_some()
        };
        if is_transition_scene && unsafe { hqb_patch_transition_scene(data, len) } == 0 {
            patched |= PATCH_TRANSITION_SCENE;
        }
    }

    if snowflakes || wind {
        let is_particle_scene = {
            let bytes = unsafe { slice::from_raw_parts(data, len) };
            len == 21_583
                && ((snowflakes
                    && find_bytes(bytes, b"\\"name\\":\\"particles_group1\\"", 0).is_some())
                    || (wind
                        && find_bytes(bytes, b"\\"name\\":\\"wind_group\\"", 0).is_some()))
        };
        if is_particle_scene
            && unsafe {
                hqb_patch_particle_effects(data, len, u8::from(snowflakes), u8::from(wind))
            } == 0
        {
            patched |= PATCH_PARTICLES;
        }
    }

    patched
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
    fn quest3s_sky_mesh_layouts_recolour_rgb_and_preserve_original_alpha() {
        let layouts = [
            (48192usize, 17616usize, 1529usize),
            (48800usize, 17648usize, 1558usize),
        ];
        for (len, colour_offset, vertex_count) in layouts {
            let mut bytes = vec![0u8; len];
            bytes[4..8].copy_from_slice(b"MESH");
            for vertex in 0..vertex_count {
                let offset = colour_offset + vertex * 20;
                bytes[offset..offset + 4].copy_from_slice(&[
                    (vertex as u8).wrapping_mul(3), 0x66, 0x99, (vertex as u8) | 0x40,
                ]);
            }
            let result = unsafe {
                hqb_recolour_mesh(
                    bytes.as_mut_ptr(), len, len, colour_offset, vertex_count, 20,
                    0x12, 0x12, 0x14,
                )
            };
            assert_eq!(result, 0);
            for vertex in 0..vertex_count {
                let offset = colour_offset + vertex * 20;
                assert_eq!(&bytes[offset..offset + 3], &[0x12, 0x12, 0x14]);
                assert_eq!(bytes[offset + 3], (vertex as u8) | 0x40);
            }
        }
    }


    #[test]
    fn direct_decode_dispatch_recolours_all_quest3s_meshes_and_preserves_alpha() {
        hqb_set_transition_options(1, 0, 0, 0);
        hqb_set_transition_color(0x345678);
        let layouts = [
            (48_192usize, 17_616usize, 1_529usize, PATCH_SKY_PAINT),
            (48_800usize, 17_648usize, 1_558usize, PATCH_PATHWAY_LIGHT_SKY),
            (34_032usize, 12_240usize, 1_090usize, PATCH_PATHWAY_LIGHT_FLOOR),
        ];
        for (len, colour_offset, vertex_count, expected_flag) in layouts {
            let mut bytes = vec![0u8; len];
            bytes[4..8].copy_from_slice(b"MESH");
            for vertex in 0..vertex_count {
                let offset = colour_offset + vertex * 20;
                bytes[offset..offset + 4].copy_from_slice(&[
                    (vertex as u8).wrapping_mul(3), 0x66, 0x99, (vertex as u8) | 0x40,
                ]);
            }
            let flags = unsafe { hqb_process_decoded_resource(bytes.as_mut_ptr(), len) };
            assert_eq!(flags, expected_flag);
            for vertex in 0..vertex_count {
                let offset = colour_offset + vertex * 20;
                assert_eq!(&bytes[offset..offset + 3], &[0x34, 0x56, 0x78]);
                assert_eq!(bytes[offset + 3], (vertex as u8) | 0x40);
            }
        }
        hqb_set_transition_options(0, 0, 0, 0);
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
    fn rejects_out_of_bounds_mesh_without_partial_changes() {
        let mut bytes = vec![0u8; 28];
        bytes[4..8].copy_from_slice(b"MESH");
        let original = bytes.clone();
        let result = unsafe {
            hqb_recolour_mesh(bytes.as_mut_ptr(), bytes.len(), 28, 20, 2, 12, 0x12, 0x12, 0x14)
        };
        assert_eq!(result, -3);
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
        assert_eq!(&bytes[8..11], &[0x12, 0x12, 0x14]);
        assert_eq!(bytes[11], 0xff);
        assert_eq!(&bytes[20..23], &[0x12, 0x12, 0x14]);
        assert_eq!(bytes[23], 0xff);
    }
}
