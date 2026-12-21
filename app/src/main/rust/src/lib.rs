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
    let marker = format!("\\"name\\":\\"{}\\"", group_name);
    let Some(group) = find_unique(data, marker.as_bytes()) else { return false; };
    let entity_start = group + marker.len();
    let entity_end = find_bytes(data, b"{\\"id\\":", entity_start).unwrap_or(data.len());

    let original_scale = b"\\"localScale\\":{\\"x\\":1.0,\\"y\\":1.0,\\"z\\":1.0}";
    let hidden_scale = b"\\"localScale\\":{\\"x\\":0.0,\\"y\\":0.0,\\"z\\":0.0}";
    let Some(scale) = find_bytes(data, original_scale, group) else { return false; };
    if scale >= entity_end || find_bytes(data, original_scale, scale + original_scale.len())
        .is_some_and(|next| next < entity_end) || original_scale.len() != hidden_scale.len() {
        return false;
    }

    let position_marker = b"\\"localPosition\\":{\\"x\\":";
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
        key.extend_from_slice(b"\\":");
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

    let original_tint = b"\\"x\\":0.4000000059604645,\\"y\\":0.10000000149011612,\\"z\\":0.5,\\"w\\":0.0";
    let replacement_tint = b"\\"x\\":1.0000000000000000,\\"y\\":0.0000000000000000,\\"z\\":0.00,\\"w\\":0.0";
    if original_tint.len() != replacement_tint.len() { return -2; }
    let Some(tint) = find_unique(&working, original_tint) else { return -3; };
    working[tint..tint + replacement_tint.len()].copy_from_slice(replacement_tint);

    let sky_marker = b"\\"name\\":\\"pathway_light_sky\\"";
    let Some(sky) = find_unique(&working, sky_marker) else { return -4; };
    let original_scale = b"\\"localScale\\":{\\"x\\":1.0000001192092896,\\"y\\":1.0,\\"z\\":1.0000001192092896}";
    let normalized_scale = b"\\"localScale\\":{\\"x\\":1.0000000000000000,\\"y\\":1.0,\\"z\\":1.0000000000000000}";
    if original_scale.len() != normalized_scale.len() { return -5; }
    let entity_end = find_bytes(&working, b"{\\"id\\":", sky + sky_marker.len()).unwrap_or(working.len());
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
    let marker = b"\\"name\\":\\"sky_paint_dark\\"";
    let Some(entity) = find_unique(&working, marker) else { return -2; };
    let original = b"\\"localScale\\":{\\"x\\":1.0,\\"y\\":0.9999999403953552,\\"z\\":1.0}";
    let hidden = b"\\"localScale\\":{\\"x\\":0.0,\\"y\\":0.0000000000000000,\\"z\\":0.0}";
    if original.len() != hidden.len() { return -3; }
    let Some(scale) = find_bytes(&working, original, entity) else { return -4; };
    let entity_end = find_bytes(&working, b"{\\"id\\":", entity + marker.len()).unwrap_or(working.len());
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
    snowflakes_disabled: bool,
    wind_disabled: bool,
) -> i32 {
    if data.is_null() || len != 21583 { return -1; }
    if !snowflakes_disabled && !wind_disabled { return -2; }
    let bytes = unsafe { slice::from_raw_parts_mut(data, len) };
    let mut working = bytes.to_vec();

    if snowflakes_disabled
        && (!patch_named_group_scale(&mut working, "particles_group1")
            || !patch_named_group_scale(&mut working, "particles_group2")) {
        return -3;
    }
    if wind_disabled && !patch_named_group_scale(&mut working, "wind_group") {
        return -4;
    }

    bytes.copy_from_slice(&working);
    0
}


#[cfg(test)]
mod tests {
    use super::*;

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
