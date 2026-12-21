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
