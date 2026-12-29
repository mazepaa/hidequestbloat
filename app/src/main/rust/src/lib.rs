#![deny(unsafe_op_in_unsafe_fn)]

use core::slice;
use core::sync::atomic::{AtomicU32, Ordering};

static SHOW_LAUNCHER_IN_DOCK: AtomicU32 = AtomicU32::new(0);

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
    if data.is_null() || len != expected_len || len < 8 || stride < 4 || vertex_count == 0 {
        return -1;
    }

    // SAFETY: the caller supplies a writable buffer of len bytes.
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    if &bytes[4..8] != b"MESH" {
        return -2;
    }

    // The final vertex bound proves every earlier stride-based address is valid.
    let Some(last_start) = (vertex_count - 1)
        .checked_mul(stride)
        .and_then(|n| colour_offset.checked_add(n))
    else {
        return -3;
    };
    let Some(end) = last_start.checked_add(4) else { return -3; };
    if end > len { return -3; }

    // Single validated pass: update RGB and preserve source alpha.
    for vertex in 0..vertex_count {
        let offset = colour_offset + vertex * stride;
        bytes[offset] = red;
        bytes[offset + 1] = green;
        bytes[offset + 2] = blue;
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

#[derive(Clone, Copy)]
struct CoordinatePatch {
    start: usize,
    end: usize,
    decimal: Option<usize>,
}

#[derive(Clone, Copy)]
struct NamedGroupPatch {
    scale_start: usize,
    coordinates: [CoordinatePatch; 3],
}

fn locate_named_group_patch(data: &[u8], marker: &[u8]) -> Option<NamedGroupPatch> {
    let group = find_unique(data, marker)?;
    let entity_start = group + marker.len();
    let entity_end = find_bytes(data, b"{\"id\":", entity_start).unwrap_or(data.len());

    let original_scale = b"\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}";
    let hidden_scale = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
    if original_scale.len() != hidden_scale.len() { return None; }
    let scale_start = find_bytes(data, original_scale, group)?;
    if scale_start >= entity_end
        || find_bytes(data, original_scale, scale_start + original_scale.len())
            .is_some_and(|next| next < entity_end)
    {
        return None;
    }

    let position_marker = b"\"localPosition\":{\"x\":";
    let position = find_bytes(data, position_marker, group)?;
    if position >= entity_end { return None; }
    let position_end = find_bytes(data, b"}", position)?;
    if position_end >= entity_end { return None; }

    let axes: [&[u8]; 3] = [b"\"x\":", b"\"y\":", b"\"z\":"];
    let mut coordinates = [CoordinatePatch { start: 0, end: 0, decimal: None }; 3];
    for (index, key) in axes.iter().enumerate() {
        let key_at = find_bytes(data, key, position)?;
        if key_at >= position_end { return None; }
        let value_start = key_at + key.len();
        if value_start > position_end { return None; }
        let value_end = value_start + data[value_start..=position_end]
            .iter().position(|byte| *byte == b',' || *byte == b'}')?;
        let number = &data[value_start..value_end];
        if number.is_empty() { return None; }
        let decimal = number.iter().position(|byte| *byte == b'.');
        if decimal.is_some() && number.len() < 2 { return None; }
        coordinates[index] = CoordinatePatch { start: value_start, end: value_end, decimal };
    }

    Some(NamedGroupPatch { scale_start, coordinates })
}

fn apply_named_group_patch(data: &mut [u8], patch: NamedGroupPatch) {
    let hidden_scale = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
    data[patch.scale_start..patch.scale_start + hidden_scale.len()]
        .copy_from_slice(hidden_scale);
    for coordinate in patch.coordinates {
        let number = &mut data[coordinate.start..coordinate.end];
        number.fill(b'0');
        if let Some(decimal) = coordinate.decimal {
            number[decimal] = b'.';
        }
    }
}

fn write_normalized_component(
    target: &mut [u8],
    start: usize,
    precision: usize,
    channel: u8,
) -> bool {
    let Some(end) = start.checked_add(precision + 2) else { return false; };
    let Some(value) = target.get_mut(start..end) else { return false; };
    value[0] = if channel == 255 { b'1' } else { b'0' };
    value[1] = b'.';
    value[2..].fill(b'0');
    if channel == 255 { return true; }

    let scale = 10u64.pow(precision as u32);
    let mut scaled = (u64::from(channel) * scale + 127) / 255;
    for digit in (0..precision).rev() {
        value[2 + digit] = b'0' + (scaled % 10) as u8;
        scaled /= 10;
    }
    true
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_entry_scene(
    data: *mut u8,
    len: usize,
    red: u8,
    green: u8,
    blue: u8,
) -> i32 {
    if data.is_null() || len == 0 { return -1; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };

    let original_tint = b"\"x\":0.4000000059604645,\"y\":0.10000000149011612,\"z\":0.5,\"w\":0.0";
    let mut replacement_tint = *b"\"x\":0.000000000000000,\"y\":0.00000000000000000,\"z\":0.00,\"w\":0.0";
    if original_tint.len() != replacement_tint.len() { return -2; }
    let Some(tint) = find_unique(bytes, original_tint) else { return -3; };

    let Some(x_key) = find_bytes(&replacement_tint, b"\"x\":", 0) else { return -8; };
    let Some(y_key) = find_bytes(&replacement_tint, b"\"y\":", 0) else { return -8; };
    let Some(z_key) = find_bytes(&replacement_tint, b"\"z\":", 0) else { return -8; };
    if !write_normalized_component(&mut replacement_tint, x_key + 4, 15, red)
        || !write_normalized_component(&mut replacement_tint, y_key + 4, 17, green)
        || !write_normalized_component(&mut replacement_tint, z_key + 4, 2, blue)
    {
        return -8;
    }

    let sky_marker = b"\"name\":\"pathway_light_sky\"";
    let Some(sky) = find_unique(bytes, sky_marker) else { return -4; };
    let original_scale = b"\"localScale\":{\"x\":1.0000001192092896,\"y\":1.0,\"z\":1.0000001192092896}";
    let normalized_scale = b"\"localScale\":{\"x\":1.0000000000000000,\"y\":1.0,\"z\":1.0000000000000000}";
    if original_scale.len() != normalized_scale.len() { return -5; }
    let entity_end = find_bytes(bytes, b"{\"id\":", sky + sky_marker.len()).unwrap_or(bytes.len());
    let Some(scale) = find_bytes(bytes, original_scale, sky) else { return -6; };
    if scale >= entity_end { return -7; }

    // Validate all source offsets before mutating the decoded buffer.
    bytes[tint..tint + replacement_tint.len()].copy_from_slice(&replacement_tint);
    bytes[scale..scale + normalized_scale.len()].copy_from_slice(normalized_scale);
    0
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_transition_scene(data: *mut u8, len: usize) -> i32 {
    if data.is_null() || len != 24_377 { return -1; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    let marker = b"\"name\":\"sky_paint_dark\"";
    let Some(entity) = find_unique(bytes, marker) else { return -2; };
    let original = b"\"localScale\":{\"x\":1.0,\"y\":0.9999999403953552,\"z\":1.0}";
    let hidden = b"\"localScale\":{\"x\":0.0,\"y\":0.0000000000000000,\"z\":0.0}";
    if original.len() != hidden.len() { return -3; }
    let Some(scale) = find_bytes(bytes, original, entity) else { return -4; };
    let entity_end = find_bytes(bytes, b"{\"id\":", entity + marker.len()).unwrap_or(bytes.len());
    if scale >= entity_end || find_bytes(bytes, original, scale + original.len()).is_some() {
        return -5;
    }
    bytes[scale..scale + hidden.len()].copy_from_slice(hidden);
    0
}

#[derive(Clone, Copy)]
struct NumericPatch {
    start: usize,
    end: usize,
}

/// Hide the 18 upper-cloud mesh transforms in the dedicated Quest 3S scene block.
/// Shared sky meshes and the three-dot transition dome are deliberately untouched.
#[no_mangle]
pub unsafe extern "C" fn hqb_patch_upper_clouds_scene(data: *mut u8, len: usize) -> i32 {
    if data.is_null() || len != 27_208 { return -1; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    const NAME_PREFIX: &[u8] = b"\"name\":\"long_cube1";
    const SCALE_MARKER: &[u8] = b"\"localScale\":{";
    const NEXT_ENTITY: &[u8] = b"},{\"id\":";
    let empty = NumericPatch { start: 0, end: 0 };
    let mut numeric = [empty; 54];
    let mut numeric_count = 0usize;
    let mut per_mesh = [0u8; 9];
    let mut patched = 0usize;
    let mut cursor = 0usize;

    while let Some(name_at) = find_bytes(bytes, NAME_PREFIX, cursor) {
        let suffix_at = name_at + NAME_PREFIX.len();
        if suffix_at >= len { break; }
        let mesh_index = match bytes[suffix_at] {
            b'"' => 0usize,
            b'(' => {
                if suffix_at + 3 >= len
                    || bytes[suffix_at + 1] < b'1'
                    || bytes[suffix_at + 1] > b'8'
                    || bytes[suffix_at + 2] != b')'
                    || bytes[suffix_at + 3] != b'"'
                {
                    return -2;
                }
                (bytes[suffix_at + 1] - b'0') as usize
            }
            _ => {
                cursor = suffix_at;
                continue;
            }
        };

        let entity_end = find_bytes(bytes, NEXT_ENTITY, suffix_at).unwrap_or(len);
        let Some(scale_at) = find_bytes(bytes, SCALE_MARKER, suffix_at) else { return -3; };
        if scale_at >= entity_end { return -3; }
        let scale_start = scale_at + SCALE_MARKER.len();
        let Some(scale_end) = find_bytes(bytes, b"}", scale_start) else { return -3; };
        if scale_end >= entity_end
            || find_bytes(bytes, SCALE_MARKER, scale_end + 1)
                .is_some_and(|next| next < entity_end)
        {
            return -3;
        }

        for axis in [b"\"x\":".as_slice(), b"\"y\":", b"\"z\":"] {
            let Some(key_at) = find_bytes(bytes, axis, scale_start) else { return -4; };
            if key_at >= scale_end { return -4; }
            let value_start = key_at + axis.len();
            let Some(relative_end) = bytes[value_start..=scale_end]
                .iter().position(|byte| *byte == b',' || *byte == b'}')
            else { return -4; };
            let value_end = value_start + relative_end;
            if value_end == value_start || numeric_count >= numeric.len() { return -4; }
            for byte in &bytes[value_start..value_end] {
                if !byte.is_ascii_digit() && *byte != b'.' && *byte != b'-' {
                    return -4;
                }
            }
            numeric[numeric_count] = NumericPatch { start: value_start, end: value_end };
            numeric_count += 1;
        }

        per_mesh[mesh_index] = per_mesh[mesh_index].saturating_add(1);
        patched += 1;
        cursor = entity_end.saturating_add(1);
    }

    if patched != 18 || numeric_count != 54 || per_mesh.iter().any(|count| *count != 2) {
        return -5;
    }

    // Validate all transforms before changing any of them.
    for patch in &numeric[..numeric_count] {
        for byte in &mut bytes[patch.start..patch.end] {
            if byte.is_ascii_digit() { *byte = b'0'; }
        }
    }
    0
}

#[no_mangle]
pub unsafe extern "C" fn hqb_patch_particle_effects(
    data: *mut u8,
    len: usize,
    snowflakes_disabled: u8,
    wind_disabled: u8,
) -> i32 {
    if data.is_null() || len != 21_583 { return -1; }
    if snowflakes_disabled == 0 && wind_disabled == 0 { return -2; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };

    // Resolve every target before writing, so malformed payloads remain untouched.
    let mut patches = [None; 3];
    let mut count = 0;
    if snowflakes_disabled != 0 {
        let Some(first) = locate_named_group_patch(bytes, b"\"name\":\"particles_group1\"") else {
            return -3;
        };
        let Some(second) = locate_named_group_patch(bytes, b"\"name\":\"particles_group2\"") else {
            return -3;
        };
        patches[count] = Some(first);
        patches[count + 1] = Some(second);
        count += 2;
    }
    if wind_disabled != 0 {
        let Some(wind) = locate_named_group_patch(bytes, b"\"name\":\"wind_group\"") else {
            return -4;
        };
        patches[count] = Some(wind);
        count += 1;
    }

    for patch in patches[..count].iter().flatten() {
        apply_named_group_patch(bytes, *patch);
    }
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
const PATCH_UPPER_CLOUDS: u32 = 64;
const PATCH_EXIT_TINT: u32 = 128;

// One atomic snapshot keeps option bits and RGB colour coherent for each decode.
// Layout: [24-bit RGB in bits 8..31 | four option bits in bits 0..3].
static TRANSITION_STATE: AtomicU32 = AtomicU32::new(0x12121400);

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
    TRANSITION_STATE.try_update(Ordering::AcqRel, Ordering::Acquire, |state| {
        Some((state & 0xffff_ff00) | u32::from(options))
    }).ok();
}

#[no_mangle]
pub extern "C" fn hqb_set_transition_color(rgb: u32) {
    TRANSITION_STATE.try_update(Ordering::AcqRel, Ordering::Acquire, |state| {
        Some(((rgb & 0x00ff_ffff) << 8) | (state & 0x0f))
    }).ok();
}

const ENTRY_TINT_MARKER: &[u8] =
    br#""x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0"#;
const ENTRY_SKY_MARKER: &[u8] = br#""name":"pathway_light_sky""#;

unsafe fn patch_tint_if_present(data: *mut u8, len: usize, red: u8, green: u8, blue: u8) -> bool {
    let bytes = unsafe { slice::from_raw_parts(data, len) };
    bytes.first() == Some(&b'{')
        && find_bytes(bytes, ENTRY_TINT_MARKER, 0).is_some()
        && find_bytes(bytes, ENTRY_SKY_MARKER, 0).is_some()
        && unsafe { hqb_patch_entry_scene(data, len, red, green, blue) } == 0
}

/// Pure transition-resource policy for one decoded buffer; state is the packed [RGB | options].
unsafe fn process_decoded(data: *mut u8, len: usize, state: u32) -> u32 {
    let options = (state & 0x0f) as u8;
    let options = (state & 0x0f) as u8;
    if options == 0 { return 0; }

    let animation = options & TRANSITION_ANIMATION != 0;
    let snowflakes = options & TRANSITION_SNOWFLAKES != 0;
    let clouds = options & TRANSITION_CLOUDS != 0;
    let wind = options & TRANSITION_WIND != 0;
    let rgb = (state >> 8) & 0x00ff_ffff;
    let red = ((rgb >> 16) & 0xff) as u8;
    let green = ((rgb >> 8) & 0xff) as u8;
    let blue = (rgb & 0xff) as u8;
    let mut patched = 0;

    if animation {
        match len {
            48_192 | 48_800 | 34_032 => {
                let (colour_offset, vertex_count, patch_flag) = match len {
                    48_192 => (17_616, 1_529, PATCH_SKY_PAINT),
                    48_800 => (17_648, 1_558, PATCH_PATHWAY_LIGHT_SKY),
                    _ => (12_240, 1_090, PATCH_PATHWAY_LIGHT_FLOOR),
                };
                if unsafe {
                    hqb_recolour_mesh(
                        data, len, len, colour_offset, vertex_count, 20, red, green, blue,
                    )
                } == 0 {
                    patched |= patch_flag;
                }
            }
            24_377 => {
                if unsafe { hqb_patch_transition_scene(data, len) } == 0 {
                    patched |= PATCH_TRANSITION_SCENE;
                }
                if unsafe { patch_tint_if_present(data, len, red, green, blue) } {
                    patched |= PATCH_EXIT_TINT;
                }
            }
            _ if len <= 65_536 => {
                if unsafe { patch_tint_if_present(data, len, red, green, blue) } {
                    patched |= PATCH_ENTRY_SCENE;
                }
            }
            _ => {}
        }
    }

    if clouds && len == 27_208
        && unsafe { hqb_patch_upper_clouds_scene(data, len) } == 0 {
        patched |= PATCH_UPPER_CLOUDS;
    }

    if (snowflakes || wind) && len == 21_583 {
        let bytes = unsafe { slice::from_raw_parts(data, len) };
        let candidate = (snowflakes
            && find_bytes(bytes, br#""name":"particles_group1""#, 0).is_some())
            || (wind && find_bytes(bytes, br#""name":"wind_group""#, 0).is_some());
        if candidate && unsafe {
            hqb_patch_particle_effects(data, len, u8::from(snowflakes), u8::from(wind))
        } == 0 {
            patched |= PATCH_PARTICLES;
        }
    }

    patched
}

/// Processes only recognised VrShell transition payloads after their normal Zstd decode.
#[no_mangle]
pub unsafe extern "C" fn hqb_process_decoded_resource(data: *mut u8, len: usize) -> u32 {
    if data.is_null() || len < 8 { return 0; }
    unsafe { process_decoded(data, len, TRANSITION_STATE.load(Ordering::Acquire)) }
}


mod dex;
mod dock;
mod elf_hook;
mod jni_bridge;
mod library;
mod settings;

#[no_mangle]
pub extern "C" fn hqb_set_native_logging(enabled: u8) {
    elf_hook::set_logging(enabled != 0);
}

#[no_mangle]
pub extern "C" fn hqb_start_direct_watcher() -> u8 {
    u8::from(elf_hook::start())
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

fn package_is_hidden_with_launcher_setting(
    package: &HqbStringView,
    launcher_visible: bool,
) -> bool {
    if package.data.is_null() { return false; }
    // SAFETY: JNI owns this readable byte span for this call.
    let value = unsafe { slice::from_raw_parts(package.data, package.len) };
    if launcher_visible && LIGHTNING_PACKAGES.iter().any(|entry| value == *entry) {
        return false;
    }
    HIDDEN_PACKAGES.iter().any(|entry| value == *entry)
}

fn package_is_hidden(package: &HqbStringView) -> bool {
    package_is_hidden_with_launcher_setting(
        package,
        SHOW_LAUNCHER_IN_DOCK.load(Ordering::Acquire) != 0,
    )
}

#[no_mangle]
pub extern "C" fn hqb_set_launcher_visible(visible: u8) {
    SHOW_LAUNCHER_IN_DOCK.store(u32::from(visible != 0), Ordering::Release);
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

/// Build the final Dock permutation in one pass over the source model.
/// Result indices address the original Java list; the Library item is stably moved last.
fn build_dock_plan(
    packages: &[HqbStringView],
    kinds: &[HqbStringView],
    layout_mode: u8,
    pinned_limit: u32,
    recent_limit: u32,
) -> (u32, u32, Vec<i32>) {
    const EXPANDED: u8 = 1;
    let expanded_pin_limit = pinned_limit.clamp(3, 10);
    let expanded_recent_limit = recent_limit.clamp(3, 5);
    let expanded = layout_mode == EXPANDED;
    let count = packages.len();
    let mut keep = vec![0u8; count];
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
        if kind == 1 || kind == 3 {
            keep[index] = 1;
            continue;
        }
        if package_is_hidden(&packages[index]) {
            continue;
        }

        if !expanded {
            // Vanilla retains Horizon's original item set and ordering.
            if !seen_divider {
                pinned = pinned.saturating_add(1);
            } else if kind != 3 {
                recent = recent.saturating_add(1);
            }
            keep[index] = 1;
            continue;
        }

        // In Expanded, only package-bearing app records are apps. An untyped
        // structural item with no package must not consume a recent slot or
        // keep an otherwise-empty divider visible.
        if packages[index].data.is_null() || packages[index].len == 0 {
            continue;
        }
        if !seen_divider {
            if pinned >= expanded_pin_limit { continue; }
            pinned = pinned.saturating_add(1);
        } else {
            if recent >= expanded_recent_limit {
                continue;
            }
            recent = recent.saturating_add(1);
        }
        keep[index] = 1;
    }

    if recent == 0 {
        for index in 0..count {
            if view_matches(&kinds[index], b"DIVIDER") {
                keep[index] = 0;
            }
        }
    }

    let mut order = Vec::with_capacity(count);
    if expanded {
        // Expanded layout places every retained app and navigation item before Library.
        for index in 0..count {
            if keep[index] != 0 && !view_matches(&kinds[index], b"LIBRARY") {
                order.push(index as i32);
            }
        }
        for index in 0..count {
            if keep[index] != 0 && view_matches(&kinds[index], b"LIBRARY") {
                order.push(index as i32);
            }
        }
    } else {
        // Vanilla mode preserves Meta's original ordering exactly.
        for index in 0..count {
            if keep[index] != 0 {
                order.push(index as i32);
            }
        }
    }
    (pinned, recent, order)
}

/// JNI batch API: plan[0]=pinned, plan[1]=recent, plan[2]=kept count,
/// plan[3..] are ordered indices into the original item list.
#[no_mangle]
pub unsafe extern "C" fn hqb_plan_dock_items(
    packages: *const HqbStringView,
    kinds: *const HqbStringView,
    count: usize,
    layout_mode: u8,
    pinned_limit: u32,
    recent_limit: u32,
    plan_out: *mut i32,
) -> i32 {
    if count > i32::MAX as usize - 3
        || (count > 0 && (packages.is_null() || kinds.is_null()))
        || plan_out.is_null() {
        return -1;
    }
    let packages = if count == 0 { &[] } else {
        // SAFETY: caller provides count readable package views.
        unsafe { slice::from_raw_parts(packages, count) }
    };
    let kinds = if count == 0 { &[] } else {
        // SAFETY: caller provides count readable kind views.
        unsafe { slice::from_raw_parts(kinds, count) }
    };
    let (pinned, recent, order) = build_dock_plan(packages, kinds, layout_mode, pinned_limit, recent_limit);
    // SAFETY: caller provides count+3 writable i32 slots.
    let output = unsafe { slice::from_raw_parts_mut(plan_out, count + 3) };
    output.fill(-1);
    output[0] = pinned as i32;
    output[1] = recent as i32;
    output[2] = order.len() as i32;
    output[3..3 + order.len()].copy_from_slice(&order);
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

/// Compute the symmetric Dock geometry shared by the clock and the Library button.
///
/// The app row (every slot except the Library slot) is centred in the bar, while the
/// Library slot sits at the right edge with the same inset as the clock has on the left.
/// The automatic panel width is `apps + 2 * (status_right + edge_inset + gap)`; the signed
/// `extra_width` (settings slider) modifies it, clamped so the row never overlaps the
/// status pill.
///
/// Java gives the strip the full panel width and centres the row with paddingLeft, then
/// anchors Library through its parent's layout parameters using `library_shift`.
#[no_mangle]
pub extern "C" fn hqb_compute_dock_layout(
    slot_width: i32,
    item_count: i32,
    visible_content_width: i32,
    status_right: i32,
    extra_width: i32,
    _pinned_count: i32,
    _recent_count: i32,
    library_width: i32,
    edge_inset: i32,
    max_panel_width: i32,
) -> HqbDockLayout {
    let slot = slot_width.max(0) as i64;
    let count = item_count.max(0) as i64;
    let visible = visible_content_width.max(0) as i64;
    // Attached children may cover only the visible viewport. Estimate the full model
    // extent from the adapter count, accounting for the Library's narrower final slot
    // (slot pitch includes the trailing gap); before first layout use the stock slot fallback.
    let modeled = if visible > 0 && count > 0 && library_width > 0 {
        slot.saturating_mul(count - 1).saturating_add(library_width.max(0) as i64)
    } else {
        slot.saturating_mul(count)
    };
    let content = visible.max(modeled);
    let library = (library_width.max(0) as i64).min(content);
    let apps = content - library;
    let status = status_right.max(0) as i64;
    let inset = edge_inset.max(0) as i64;
    let slider_extra = extra_width as i64;
    // Positive values add literal panel width. Negative values compress the two
    // 24 px side gaps proportionally, down to zero clearance at the clock boundary.
    const GAP: i64 = 24;
    const NEGATIVE_COMPRESSION_MAX: i64 = 2 * GAP;
    let extra = if slider_extra < 0 {
        slider_extra.saturating_mul(NEGATIVE_COMPRESSION_MAX) / 200
    } else {
        slider_extra
    };
    let max_panel = (max_panel_width.max(0) as i64).max(content);
    let base_start = status.saturating_add(inset).saturating_add(GAP);
    let min_start = status.saturating_add(inset);
    let min_panel = apps.saturating_add(2 * min_start);
    let requested = apps.saturating_add(2 * base_start).saturating_add(extra);
    let panel = requested.max(min_panel).min(max_panel.max(min_panel));
    let app_start = (panel - apps) / 2;
    // Where the strip would start when it fills the panel, then where the Library sits.
    let strip_shift = (panel - content) - app_start;
    let library_shift = (panel - inset - library) - (app_start + apps);
    HqbDockLayout {
        content_width: content.min(i32::MAX as i64) as i32,
        panel_width: panel.min(i32::MAX as i64) as i32,
        strip_shift: strip_shift.min(i32::MAX as i64) as i32,
        library_shift: library_shift.max(0).min(i32::MAX as i64) as i32,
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
    fn combined_dock_plan_filters_and_orders_without_intermediate_lists() {
        let packages = [
            sv(b"com.example.pinned"),
            sv(b""),
            sv(b"com.oculus.browser"),
            sv(b"com.example.recent"),
            sv(b""),
            sv(b""),
        ];
        let kinds = [
            sv(b"APP"), sv(b"DIVIDER"), sv(b"APP"),
            sv(b"APP"), sv(b"NAVIGATION_ITEM"), sv(b"LIBRARY"),
        ];
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 1);
        assert_eq!(order, [0, 1, 3, 4, 5]);
    }

    #[test]
    fn expanded_dock_plan_accepts_full_recent_queue_after_pinned_and_divider() {
        let packages = [
            sv(b"com.example.p1"), sv(b"com.example.p2"), sv(b"com.example.p3"),
            sv(b"com.example.p4"), sv(b"com.example.p5"), sv(b"com.example.p6"),
            sv(b"com.example.p7"), sv(b"com.example.p8"), sv(b"com.example.p9"),
            sv(b"com.example.p10"), sv(b"com.example.p11"), sv(b""),
            sv(b"com.example.r1"), sv(b"com.example.r2"), sv(b"com.example.r3"),
            sv(b"com.example.r4"), sv(b"com.example.r5"), sv(b"com.example.r6"),
            sv(b""),
        ];
        let kinds = [
            sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"),
            sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"),
            sv(b"APP"), sv(b"DIVIDER"), sv(b"APP"), sv(b"APP"), sv(b"APP"),
            sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"LIBRARY"),
        ];
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!(pinned, 10);
        assert_eq!(recent, 5);
        assert_eq!(order, [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 16, 18]);
    }

    #[test]
    fn vanilla_dock_plan_preserves_stock_order_and_unlimited_recent_apps() {
        let packages = [
            sv(b"com.example.pin"),
            sv(b""),
            sv(b""),
            sv(b"com.example.r1"),
            sv(b"com.example.r2"),
            sv(b"com.example.r3"),
            sv(b"com.example.r4"),
            sv(b"com.example.r5"),
            sv(b"com.example.r6"),
        ];
        let kinds = [
            sv(b"APP"), sv(b"LIBRARY"), sv(b"DIVIDER"), sv(b"APP"), sv(b"APP"),
            sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"),
        ];
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 0, 10, 5);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 6);
        assert_eq!(order, [0, 1, 2, 3, 4, 5, 6, 7, 8]);
    }

    #[test]
    fn expanded_dock_plan_treats_untyped_a09_queue_records_as_recent_apps() {
        let packages = [
            sv(b"com.example.pin"),
            sv(b""),
            sv(b"com.example.recent1"),
            sv(b"com.example.recent2"),
            sv(b""),
        ];
        // A09 may return raw app records without A0V's Dock-item enum.
        // Unknown kinds after the divider must remain eligible as recent apps.
        let kinds = [
            sv(b"APP"),
            sv(b"DIVIDER"),
            sv(b""),
            sv(b"UNKNOWN_RECENT_RECORD"),
            sv(b"LIBRARY"),
        ];
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 2);
        assert_eq!(order, [0, 1, 2, 3, 4]);
    }

    #[test]
    fn expanded_dock_plan_caps_recent_apps_at_five_and_moves_library_last() {
        let packages = [
            sv(b"com.example.pin"),
            sv(b""),
            sv(b""),
            sv(b"com.example.r1"),
            sv(b"com.example.r2"),
            sv(b"com.example.r3"),
            sv(b"com.example.r4"),
            sv(b"com.example.r5"),
            sv(b"com.example.r6"),
        ];
        let kinds = [
            sv(b"APP"), sv(b"LIBRARY"), sv(b"DIVIDER"), sv(b"APP"), sv(b"APP"),
            sv(b"APP"), sv(b"APP"), sv(b"APP"), sv(b"APP"),
        ];
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!(pinned, 1);
        assert_eq!(recent, 5);
        assert_eq!(order, [0, 2, 3, 4, 5, 6, 7, 1]);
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
    fn dock_layout_centres_app_row_and_pins_library_at_clock_inset() {
        let base = hqb_compute_dock_layout(64, 15, 0, 100, 0, 10, 5, 80, 0, 3600);
        assert_eq!(base.content_width, 960);
        assert_eq!(base.panel_width, 1128);
        assert_eq!(base.strip_shift, 44);
        assert_eq!(base.library_shift, 44);
        // App row (everything except Library) is centred: left margin == right margin.
        let app_start = (base.panel_width - base.content_width) - base.strip_shift;
        assert_eq!(app_start, (base.panel_width - 880) / 2);
        // Library right edge sits `edge_inset` px from the right panel edge.
        assert_eq!(base.panel_width - (app_start + 880 + base.library_shift + 80), 0);

        let wider = hqb_compute_dock_layout(64, 15, 0, 100, 200, 10, 5, 80, 0, 3600);
        assert_eq!(wider.panel_width, 1328);
        assert_eq!(wider.strip_shift, 144);
        assert_eq!(wider.library_shift, 144);
        let narrower = hqb_compute_dock_layout(64, 15, 0, 100, -200, 10, 5, 80, 0, 3600);
        // The negative range compresses both 24 px side gaps to zero without crossing the clock.
        assert_eq!(narrower.panel_width, 1080);
        assert_eq!(narrower.strip_shift, 20);
        assert_eq!(narrower.library_shift, 20);

        let half_compact = hqb_compute_dock_layout(64, 15, 0, 100, -100, 10, 5, 80, 0, 3600);
        assert_eq!(half_compact.panel_width, 1104);
        assert_eq!(half_compact.strip_shift, 32);
        assert_eq!(half_compact.library_shift, 32);

        let inset = hqb_compute_dock_layout(64, 15, 0, 100, 0, 10, 5, 80, 20, 3600);
        assert_eq!(inset.panel_width, 1168);
        assert_eq!(inset.strip_shift, 64);
        let inset_app_start = (inset.panel_width - inset.content_width) - inset.strip_shift;
        assert_eq!(inset_app_start, 144);
        assert_eq!(inset.panel_width - (inset_app_start + 880 + inset.library_shift + 80), 20);
        let compact_inset = hqb_compute_dock_layout(64, 15, 0, 100, -200, 10, 5, 80, 20, 3600);
        assert_eq!(compact_inset.panel_width, 1120);
        assert_eq!(compact_inset.strip_shift, 40);
        assert_eq!(compact_inset.library_shift, 20);
        let compact_app_start = (compact_inset.panel_width - compact_inset.content_width)
                - compact_inset.strip_shift;
        assert_eq!(compact_app_start, 120);
        assert_eq!(compact_app_start, 100 + 20);
    }

    #[test]
    fn dock_layout_uses_measured_extent_for_exact_inset_and_auto_centring() {
        // 11 slots: 10 apps + Library, pitch 63, last tile width 60 -> measured 690.
        let visible = hqb_compute_dock_layout(63, 11, 690, 417, 0, 10, 0, 60, 13, 3600);
        assert_eq!(visible.content_width, 690);
        assert_eq!(visible.panel_width, 1538);
        assert_eq!(visible.strip_shift, 394);
        assert_eq!(visible.library_shift, 381);
        // app_start = 454, apps = 630 -> Library at 1084 + 381 = 1465 .. 1525 = panel - 13.
        assert_eq!(visible.panel_width - 13, 1465 + 60);

        // More icons: the panel grows and the row re-centres automatically.
        let more = hqb_compute_dock_layout(63, 12, 753, 417, 0, 11, 0, 60, 13, 3600);
        assert_eq!(more.panel_width, 1601);
        let more_start = (more.panel_width - more.content_width) - more.strip_shift;
        assert_eq!(more_start, (more.panel_width - 693) / 2);
        assert_eq!(more.panel_width - (more_start + 693 + more.library_shift + 60), 13);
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

    fn particle_scene_fixture(include_second: bool) -> Vec<u8> {
        let first = r#"{"id":1,"name":"particles_group1","localScale":{"x":1.0,"y":1.0,"z":1.0},"localPosition":{"x":0.0,"y":1.0,"z":2.0}}"#;
        let second = r#"{"id":2,"name":"particles_group2","localScale":{"x":1.0,"y":1.0,"z":1.0},"localPosition":{"x":3.0,"y":4.0,"z":5.0}}"#;
        let wind = r#"{"id":3,"name":"wind_group","localScale":{"x":1.0,"y":1.0,"z":1.0},"localPosition":{"x":6.0,"y":7.0,"z":8.0}}"#;
        let mut scene = first.as_bytes().to_vec();
        if include_second {
            scene.extend_from_slice(second.as_bytes());
        }
        scene.extend_from_slice(wind.as_bytes());
        scene.resize(21_583, b' ');
        scene
    }

    #[test]
    fn particle_scene_patch_is_in_place_and_keeps_fixed_width_json() {
        let mut scene = particle_scene_fixture(true);
        let result = unsafe {
            hqb_patch_particle_effects(scene.as_mut_ptr(), scene.len(), 1, 1)
        };
        assert_eq!(result, 0);
        let text = std::str::from_utf8(&scene).unwrap();
        assert_eq!(text.matches(r#""localScale":{"x":0.0,"y":0.0,"z":0.0}"#).count(), 3);
        assert_eq!(text.matches(r#""localPosition":{"x":0.0,"y":0.0,"z":0.0}"#).count(), 3);
    }

    #[test]
    fn particle_scene_patch_validates_all_groups_before_mutating() {
        let mut scene = particle_scene_fixture(false);
        let original = scene.clone();
        let result = unsafe {
            hqb_patch_particle_effects(scene.as_mut_ptr(), scene.len(), 1, 1)
        };
        assert_eq!(result, -3);
        assert_eq!(scene, original);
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

    // ---- Dock layout: Library anchoring -------------------------------------------------
    // Java measures children with getLeft()/getRight(), which ignore translationX, so the same
    // inputs must always produce the same shift no matter how often the dock is re-measured.

    fn layout(content: i32, library: i32, status_right: i32, inset: i32, extra: i32)
        -> HqbDockLayout
    {
        hqb_compute_dock_layout(60, 0, content, status_right, extra, 0, 0, library, inset, 3600)
    }

    #[test]
    fn library_sits_at_the_right_edge_with_the_clock_inset() {
        // Verified on a Quest 3S: apps 438..1021, Library 60 px wide, clock inset 13, panel 1459.
        let l = layout(643, 60, 401, 13, 0);
        assert_eq!(l.panel_width, 1459);
        assert_eq!(l.library_shift, 365);
        let library_left_unshifted = 438 + (643 - 60);
        let library_right = library_left_unshifted + l.library_shift + 60;
        assert_eq!(library_right, l.panel_width - 13);
    }

    #[test]
    fn library_right_edge_equals_panel_minus_inset_for_every_realistic_dock() {
        for items in 1..=24 {
            for status_right in [120, 401, 520] {
                for inset in [0, 8, 13, 24] {
                    for extra in [-40, 0, 64] {
                        let library = 60;
                        let content = items * 60 + library;
                        let l = layout(content, library, status_right, inset, extra);
                        let apps = content - library;
                        let app_start = (l.panel_width - apps) / 2;
                        let library_right = app_start + apps + l.library_shift + library;
                        assert_eq!(
                            library_right, l.panel_width - inset,
                            "items={items} status={status_right} inset={inset} extra={extra}"
                        );
                        // A zero shift is what made the Library look glued to the last app.
                        assert!(l.library_shift > 0, "shift collapsed for items={items}");
                    }
                }
            }
        }
    }

    #[test]
    fn particle_effect_switches_are_independent() {
        let mut snowflakes = particle_scene_fixture(true);
        assert_eq!(
            unsafe { hqb_patch_particle_effects(snowflakes.as_mut_ptr(), snowflakes.len(), 1, 0) },
            0
        );
        let hidden_scale = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
        let stock_scale = b"\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}";
        assert_eq!(snowflakes.windows(hidden_scale.len())
            .filter(|window| *window == hidden_scale).count(), 2);
        assert_eq!(snowflakes.windows(stock_scale.len())
            .filter(|window| *window == stock_scale).count(), 1);

        let mut wind = particle_scene_fixture(true);
        assert_eq!(
            unsafe { hqb_patch_particle_effects(wind.as_mut_ptr(), wind.len(), 0, 1) },
            0
        );
        assert_eq!(wind.windows(hidden_scale.len())
            .filter(|window| *window == hidden_scale).count(), 1);
        assert_eq!(wind.windows(stock_scale.len())
            .filter(|window| *window == stock_scale).count(), 2);
    }

    #[test]
    fn particle_effect_patch_can_disable_all_three_groups_together() {
        let mut scene = particle_scene_fixture(true);
        assert_eq!(
            unsafe { hqb_patch_particle_effects(scene.as_mut_ptr(), scene.len(), 1, 1) },
            0
        );
        let hidden_scale = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
        assert_eq!(scene.windows(hidden_scale.len())
            .filter(|window| *window == hidden_scale).count(), 3);
    }

    #[test]
    fn entry_scene_uses_the_selected_transition_rgb() {
        let mut scene = br#"{"tint":{"x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0},"name":"pathway_light_sky","localScale":{"x":1.0000001192092896,"y":1.0,"z":1.0000001192092896}}"#.to_vec();
        assert_eq!(
            unsafe { hqb_patch_entry_scene(scene.as_mut_ptr(), scene.len(), 0x12, 0x12, 0x14) },
            0
        );
        let patched = core::str::from_utf8(&scene).unwrap();
        assert!(patched.contains("\"x\":0.070588235294118"));
        assert!(patched.contains("\"y\":0.07058823529411765"));
        assert!(patched.contains("\"z\":0.08"));
    }

    #[test]
    fn launcher_visibility_setting_only_exempts_lightning_packages() {
        let launcher = HqbStringView {
            data: b"com.threethan.launcher".as_ptr(),
            len: b"com.threethan.launcher".len(),
        };
        let metastore = HqbStringView {
            data: b"com.threethan.launcher.metastore".as_ptr(),
            len: b"com.threethan.launcher.metastore".len(),
        };
        let browser = HqbStringView {
            data: b"com.oculus.browser".as_ptr(),
            len: b"com.oculus.browser".len(),
        };
        assert!(package_is_hidden_with_launcher_setting(&launcher, false));
        assert!(package_is_hidden_with_launcher_setting(&metastore, false));
        assert!(!package_is_hidden_with_launcher_setting(&launcher, true));
        assert!(!package_is_hidden_with_launcher_setting(&metastore, true));
        assert!(package_is_hidden_with_launcher_setting(&browser, true));
    }

    #[test]
    fn upper_cloud_patch_hides_all_eighteen_mesh_transforms() {
        let mut scene = Vec::new();
        for mesh in 0..9 {
            for copy in 0..2 {
                let name = if mesh == 0 {
                    "\"long_cube1\"".to_string()
                } else {
                    format!("\"long_cube1({mesh})\"")
                };
                let entity = format!(
                    "{{\"id\":{},\"name\":{},\"localScale\":{{\"x\":0.3746824264526367,\"y\":1.006808876991272,\"z\":0.3746824264526367}}}}",
                    mesh * 2 + copy, name
                );
                if !scene.is_empty() { scene.push(b','); }
                scene.extend_from_slice(entity.as_bytes());
            }
        }
        scene.resize(27_208, b' ');
        assert_eq!(unsafe { hqb_patch_upper_clouds_scene(scene.as_mut_ptr(), scene.len()) }, 0);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"x\":0").count(), 18);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"y\":0").count(), 18);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"z\":0").count(), 18);
    }

    #[test]
    fn upper_cloud_patch_rejects_an_incomplete_scene_without_partial_edits() {
        let mut scene = b"{\"id\":0,\"name\":\"long_cube1\",\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}}".to_vec();
        scene.resize(27_208, b' ');
        let original = scene.clone();
        assert_eq!(unsafe { hqb_patch_upper_clouds_scene(scene.as_mut_ptr(), scene.len()) }, -5);
        assert_eq!(scene, original);
    }

    // ---- Recent limit and transition dispatch regression tests ----------------------------

    fn views<'a>(values: &'a [&'a [u8]]) -> Vec<HqbStringView> {
        values.iter().map(|v| HqbStringView { data: v.as_ptr(), len: v.len() }).collect()
    }

    #[test]
    fn recent_limit_counts_visible_apps_after_hidden_packages_are_removed() {
        let packages = views(&[
            b"com.example.pinned", b"", b"com.oculus.browser", b"com.oculus.store",
            b"messenger_system_app", b"com.example.a", b"com.example.b", b"com.example.c",
            b"com.example.d", b"",
        ]);
        let kinds = views(&[
            b"APP", b"DIVIDER", b"APP", b"APP", b"APP", b"APP", b"APP", b"APP", b"APP",
            b"LIBRARY",
        ]);
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 3);
        assert_eq!((pinned, recent), (1, 3));
        assert_eq!(order, vec![0, 1, 5, 6, 7, 9]);
        let (_, recent_five, _) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!(recent_five, 4);
    }

    #[test]
    fn expanded_dock_plan_drops_untyped_empty_records_and_empty_divider() {
        let packages = views(&[b"pinned", b"", b"", b""]);
        let kinds = views(&[b"APP", b"DIVIDER", b"UNKNOWN", b"LIBRARY"]);
        let (pinned, recent, order) = build_dock_plan(&packages, &kinds, 1, 10, 5);
        assert_eq!((pinned, recent), (1, 0));
        assert_eq!(order, vec![0, 3]);
    }

    #[test]
    fn recent_limit_never_trims_pinned_apps_or_vanilla_order() {
        let packages = views(&[
            b"p1", b"p2", b"p3", b"p4", b"p5", b"p6", b"", b"r1", b"r2", b"r3", b"r4", b"",
        ]);
        let kinds = views(&[
            b"APP", b"APP", b"APP", b"APP", b"APP", b"APP", b"DIVIDER", b"APP", b"APP", b"APP",
            b"APP", b"LIBRARY",
        ]);
        let (pinned, recent, _) = build_dock_plan(&packages, &kinds, 1, 10, 3);
        assert_eq!((pinned, recent), (6, 3));
        let (_, vanilla_recent, vanilla) = build_dock_plan(&packages, &kinds, 0, 10, 3);
        assert_eq!(vanilla_recent, 4);
        assert_eq!(vanilla, (0..12).collect::<Vec<i32>>());
        assert_eq!(build_dock_plan(&packages, &kinds, 1, 10, 0).1, 3);
        assert_eq!(build_dock_plan(&packages, &kinds, 1, 10, 99).1, 4);
    }

    fn exit_scene_fixture() -> Vec<u8> {
        let mut scene = br#"{"id":1,"name":"sky_paint_dark","localScale":{"x":1.0,"y":0.9999999403953552,"z":1.0}},{"id":2,"tint":{"x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0},"name":"pathway_light_sky","localScale":{"x":1.0000001192092896,"y":1.0,"z":1.0000001192092896}}"#.to_vec();
        scene.resize(24_377, b' ');
        scene
    }

    #[test]
    fn exit_scene_gets_dome_patch_and_selected_tint() {
        let mut scene = exit_scene_fixture();
        let state = (0x345678u32 << 8) | u32::from(TRANSITION_ANIMATION);
        let flags = unsafe { process_decoded(scene.as_mut_ptr(), scene.len(), state) };
        assert_eq!(flags, PATCH_TRANSITION_SCENE | PATCH_EXIT_TINT);
        let text = core::str::from_utf8(&scene).unwrap();
        assert!(text.contains(r#""localScale":{"x":0.0,"y":0.0000000000000000,"z":0.0}"#));
        assert!(text.contains(r#""x":0.20392156862745"#));
        assert!(!text.contains("0.4000000059604645"));
    }

    #[test]
    fn exit_scene_without_tint_still_hides_dome() {
        let mut scene = exit_scene_fixture();
        let text = core::str::from_utf8(&scene).unwrap().replace(
            r#""tint":{"x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0},"#, "");
        scene = text.into_bytes();
        scene.resize(24_377, b' ');
        let state = (0x345678u32 << 8) | u32::from(TRANSITION_ANIMATION);
        assert_eq!(unsafe { process_decoded(scene.as_mut_ptr(), scene.len(), state) },
                   PATCH_TRANSITION_SCENE);
    }

    #[test]
    fn cloud_switch_dispatches_valid_upper_cloud_scene() {
        let mut scene = Vec::new();
        for mesh in 0..9 {
            for copy in 0..2 {
                let name = if mesh == 0 { "\"long_cube1\"".to_string() }
                    else { format!("\"long_cube1({mesh})\"") };
                let entity = format!(
                    "{{\"id\":{},\"name\":{},\"localScale\":{{\"x\":0.3746824264526367,\"y\":1.006808876991272,\"z\":0.3746824264526367}}}}",
                    mesh * 2 + copy, name
                );
                if !scene.is_empty() { scene.push(b','); }
                scene.extend_from_slice(entity.as_bytes());
            }
        }
        scene.resize(27_208, b' ');
        let original = scene.clone();
        let flags = unsafe { process_decoded(scene.as_mut_ptr(), scene.len(), u32::from(TRANSITION_CLOUDS)) };
        assert_eq!(flags, PATCH_UPPER_CLOUDS);
        assert_ne!(scene, original);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"x\":0").count(), 18);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"y\":0").count(), 18);
        assert_eq!(scene.windows(5).filter(|w| *w == b"\"z\":0").count(), 18);
    }

    #[test]
    fn particle_dispatch_keeps_wind_and_snowflakes_independent() {
        let hidden = b"\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";

        let mut wind = particle_scene_fixture(true);
        assert_eq!(unsafe { process_decoded(wind.as_mut_ptr(), wind.len(),
            u32::from(TRANSITION_WIND)) }, PATCH_PARTICLES);
        assert_eq!(wind.windows(hidden.len()).filter(|w| *w == hidden).count(), 1);

        let mut snowflakes = particle_scene_fixture(true);
        assert_eq!(unsafe { process_decoded(snowflakes.as_mut_ptr(), snowflakes.len(),
            u32::from(TRANSITION_SNOWFLAKES)) }, PATCH_PARTICLES);
        assert_eq!(snowflakes.windows(hidden.len()).filter(|w| *w == hidden).count(), 2);
    }

    #[test]
    fn transition_switches_leave_unselected_resource_types_untouched() {
        let mut particles = particle_scene_fixture(true);
        let before = particles.clone();
        assert_eq!(unsafe { process_decoded(particles.as_mut_ptr(), particles.len(),
            u32::from(TRANSITION_CLOUDS)) }, 0);
        assert_eq!(particles, before);

        let mut clouds = vec![b' '; 27_208];
        let before = clouds.clone();
        assert_eq!(unsafe { process_decoded(clouds.as_mut_ptr(), clouds.len(),
            u32::from(TRANSITION_WIND | TRANSITION_SNOWFLAKES)) }, 0);
        assert_eq!(clouds, before);
    }

    #[test]
    fn layout_is_stable_when_the_same_geometry_is_measured_again() {
        let first = layout(643, 60, 401, 13, 0);
        for _ in 0..8 {
            let again = layout(643, 60, 401, 13, 0);
            assert_eq!(again.panel_width, first.panel_width);
            assert_eq!(again.strip_shift, first.strip_shift);
            assert_eq!(again.library_shift, first.library_shift);
        }
    }

    #[test]
    fn adding_and_removing_icons_moves_only_the_panel_and_keeps_the_inset() {
        let before = layout(643, 60, 401, 13, 0);
        let after = layout(643 + 60, 60, 401, 13, 0);
        assert!(after.panel_width >= before.panel_width);
        for l in [before, after] {
            let apps = l.content_width - 60;
            let app_start = (l.panel_width - apps) / 2;
            assert_eq!(app_start + apps + l.library_shift + 60, l.panel_width - 13);
        }
    }

    #[test]
    fn partial_recycler_viewport_uses_full_adapter_item_count_for_width() {
        let layout = hqb_compute_dock_layout(60, 15, 180, 401, 0, 10, 3, 60, 13, 3600);
        assert_eq!(layout.content_width, 900);
    }

    #[test]
    fn unlaid_out_strip_falls_back_to_slot_count() {
        // Before any child is laid out Java reports 0 visible width.
        let l = hqb_compute_dock_layout(60, 5, 0, 401, 0, 0, 0, 60, 13, 3600);
        assert_eq!(l.content_width, 300);
        assert!(l.library_shift >= 0);
    }
}
