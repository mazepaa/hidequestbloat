//! Bounds-checked DEX interface scanner used by the pin-store discovery hook.

fn read_u16(data: &[u8], offset: usize) -> Option<u16> {
    let bytes = data.get(offset..offset.checked_add(2)?)?;
    Some(u16::from_le_bytes([bytes[0], bytes[1]]))
}

fn read_u32(data: &[u8], offset: usize) -> Option<u32> {
    let bytes = data.get(offset..offset.checked_add(4)?)?;
    Some(u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]))
}

fn table_range(data: &[u8], offset: u32, count: u32, entry_size: usize) -> Option<core::ops::Range<usize>> {
    let start = offset as usize;
    let length = (count as usize).checked_mul(entry_size)?;
    let end = start.checked_add(length)?;
    (end <= data.len()).then_some(start..end)
}

fn read_uleb128(data: &[u8], mut offset: usize) -> Option<(u32, usize)> {
    let mut value = 0u32;
    for shift in (0..35).step_by(7) {
        let byte = *data.get(offset)?;
        offset = offset.checked_add(1)?;
        value |= u32::from(byte & 0x7f).checked_shl(shift)?;
        if byte & 0x80 == 0 {
            return Some((value, offset));
        }
    }
    None
}

fn string_data_offset(data: &[u8], string_ids_off: u32, index: u32, string_count: u32) -> Option<usize> {
    if index >= string_count {
        return None;
    }
    let entry = (string_ids_off as usize).checked_add((index as usize).checked_mul(4)?)?;
    Some(read_u32(data, entry)? as usize)
}

fn string_equals(data: &[u8], offset: usize, expected: &[u8]) -> bool {
    let Some((_utf16_size, start)) = read_uleb128(data, offset) else {
        return false;
    };
    let Some(end) = start.checked_add(expected.len()) else {
        return false;
    };
    data.get(start..end) == Some(expected) && data.get(end) == Some(&0)
}

fn read_descriptor(data: &[u8], offset: usize) -> Option<String> {
    let (_utf16_size, start) = read_uleb128(data, offset)?;
    let tail = data.get(start..)?;
    let length = tail.iter().position(|byte| *byte == 0)?;
    let descriptor = core::str::from_utf8(&tail[..length]).ok()?;
    if descriptor.len() < 3 || !descriptor.starts_with('L') || !descriptor.ends_with(';') {
        return None;
    }
    Some(descriptor[1..descriptor.len() - 1].replace('/', "."))
}

/// Return class names implementing the requested DEX type descriptor.
/// Invalid or truncated DEX data yields no matches.
pub fn scan_pin_dex(data: &[u8], target_descriptor: &str) -> Vec<String> {
    if data.len() < 0x70
        || data.get(0..4) != Some(b"dex\n")
        || data.get(7) != Some(&0)
        || !target_descriptor.starts_with('L')
        || !target_descriptor.ends_with(';')
    {
        return Vec::new();
    }

    let Some(string_count) = read_u32(data, 0x38) else { return Vec::new() };
    let Some(string_ids_off) = read_u32(data, 0x3c) else { return Vec::new() };
    let Some(type_count) = read_u32(data, 0x40) else { return Vec::new() };
    let Some(type_ids_off) = read_u32(data, 0x44) else { return Vec::new() };
    let Some(class_count) = read_u32(data, 0x60) else { return Vec::new() };
    let Some(class_defs_off) = read_u32(data, 0x64) else { return Vec::new() };

    if table_range(data, string_ids_off, string_count, 4).is_none()
        || table_range(data, type_ids_off, type_count, 4).is_none()
        || table_range(data, class_defs_off, class_count, 32).is_none()
    {
        return Vec::new();
    }

    let target = target_descriptor.as_bytes();
    let mut target_string = None;
    for index in 0..string_count {
        let Some(offset) = string_data_offset(data, string_ids_off, index, string_count) else {
            return Vec::new();
        };
        if string_equals(data, offset, target) {
            target_string = Some(index);
            break;
        }
    }
    let Some(target_string) = target_string else { return Vec::new() };

    let mut target_type = None;
    for index in 0..type_count {
        if index > u16::MAX as u32 {
            break;
        }
        let entry = (type_ids_off as usize).saturating_add(index as usize * 4);
        if read_u32(data, entry) == Some(target_string) {
            target_type = Some(index as u16);
            break;
        }
    }
    let Some(target_type) = target_type else { return Vec::new() };

    let mut output = Vec::new();
    for index in 0..class_count {
        let definition = (class_defs_off as usize).saturating_add(index as usize * 32);
        let Some(class_type) = read_u32(data, definition) else { break };
        let Some(interfaces_off) = read_u32(data, definition + 12) else { break };
        if interfaces_off == 0 {
            continue;
        }
        let list = interfaces_off as usize;
        let Some(interface_count) = read_u32(data, list) else { continue };
        let Some(entries_start) = list.checked_add(4) else { continue };
        let Some(entries_end) = entries_start.checked_add((interface_count as usize).saturating_mul(2)) else {
            continue;
        };
        if entries_end > data.len() {
            continue;
        }

        let mut implements_target = false;
        for entry_index in 0..interface_count as usize {
            let Some(type_index) = read_u16(data, entries_start + entry_index * 2) else {
                break;
            };
            if type_index == target_type {
                implements_target = true;
                break;
            }
        }
        if !implements_target || class_type >= type_count {
            continue;
        }

        let class_type_entry = (type_ids_off as usize).saturating_add(class_type as usize * 4);
        let Some(descriptor_string) = read_u32(data, class_type_entry) else { continue };
        let Some(descriptor_off) =
            string_data_offset(data, string_ids_off, descriptor_string, string_count)
        else {
            continue;
        };
        if let Some(name) = read_descriptor(data, descriptor_off) {
            output.push(name);
        }
    }
    output
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put_u16(data: &mut [u8], offset: usize, value: u16) {
        data[offset..offset + 2].copy_from_slice(&value.to_le_bytes());
    }

    fn put_u32(data: &mut [u8], offset: usize, value: u32) {
        data[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
    }

    fn append_string(data: &mut Vec<u8>, value: &[u8]) -> u32 {
        let offset = data.len() as u32;
        data.push(value.len() as u8);
        data.extend_from_slice(value);
        data.push(0);
        offset
    }

    fn fixture() -> Vec<u8> {
        let mut data = vec![0u8; 0xb0];
        data[0..8].copy_from_slice(b"dex\n035\0");
        put_u32(&mut data, 0x38, 2);
        put_u32(&mut data, 0x3c, 0x70);
        put_u32(&mut data, 0x40, 2);
        put_u32(&mut data, 0x44, 0x78);
        put_u32(&mut data, 0x60, 1);
        put_u32(&mut data, 0x64, 0x80);

        let interface = append_string(&mut data, b"Lcom/example/Pin;");
        let implementation = append_string(&mut data, b"Lcom/example/Impl;");
        put_u32(&mut data, 0x70, interface);
        put_u32(&mut data, 0x74, implementation);
        put_u32(&mut data, 0x78, 0);
        put_u32(&mut data, 0x7c, 1);

        put_u32(&mut data, 0x80, 1);
        put_u32(&mut data, 0x8c, 0xa0);
        put_u32(&mut data, 0xa0, 1);
        put_u16(&mut data, 0xa4, 0);
        data
    }

    #[test]
    fn finds_classes_implementing_the_requested_interface() {
        let dex = fixture();
        assert_eq!(
            scan_pin_dex(&dex, "Lcom/example/Pin;"),
            vec!["com.example.Impl".to_string()]
        );
    }

    #[test]
    fn ignores_classes_that_do_not_implement_the_requested_interface() {
        let mut dex = fixture();
        put_u16(&mut dex, 0xa4, 1);
        assert!(scan_pin_dex(&dex, "Lcom/example/Pin;").is_empty());
    }

    #[test]
    fn malformed_offsets_and_truncated_data_never_panic() {
        let mut dex = fixture();
        put_u32(&mut dex, 0x3c, u32::MAX);
        assert!(scan_pin_dex(&dex, "Lcom/example/Pin;").is_empty());
        assert!(scan_pin_dex(b"dex\n035\0", "Lcom/example/Pin;").is_empty());
    }

    #[test]
    fn rejects_non_descriptor_targets() {
        let dex = fixture();
        assert!(scan_pin_dex(&dex, "com.example.Pin").is_empty());
    }
}
