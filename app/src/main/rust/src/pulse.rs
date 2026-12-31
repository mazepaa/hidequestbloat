//! Launch-pulse (SphericalWipeGlow) policy and the byte-level shader template.
//!
//! The actual FBCLAY / Zstandard handling stays in the C++ pathway library; this
//! module owns the settings-independent colour rules and prepares each shader
//! candidate so the native side only has to compress it into the fixed slot.

const BLOCK_LEN: usize = 2256;
const SMOL_OFFSET: usize = 0x1B0;
const VS_SMOL_OFFSET: usize = 0x4E0;
const RED_OFFSET: usize = 0x2E0;
const GREEN_OFFSET: usize = 0x2E8;
const BLUE_OFFSET: usize = 0x26D;
const INTENSITY_OFFSET: usize = 0x2F0;

const MAX_COLOUR: i32 = 0x00FF_FFFF;
const STOCK_COLOUR: i32 = 0x00DEABF2;
/// Same quick-pick palette as the existing transition colour picker.
pub const PRESET_COLOURS: [i32; 5] = [0x00121214, 0x00F50010, 0x001E88E5, 0x0043A047, 0x008E24AA];

struct Edit {
    offset: usize,
    old: u8,
    new: u8,
}

/// Stock shader SMOL bytes -> a template whose RGB constants are configurable.
/// Dead constants are zeroed and the final blue component reads the repurposed
/// constant; all alpha maths instructions and thresholds are left untouched.
const TEMPLATE_EDITS: [Edit; 22] = [
    Edit { offset: 0x26C, old: 0x06, new: 0x72 },
    Edit { offset: 0x26D, old: 0x00, new: 0xF3 },
    Edit { offset: 0x26E, old: 0xAD, new: 0xF2 },
    Edit { offset: 0x26F, old: 0x6E, new: 0x72 },
    Edit { offset: 0x274, old: 0x02, new: 0x69 },
    Edit { offset: 0x275, old: 0xA7, new: 0x00 },
    Edit { offset: 0x276, old: 0x25, new: 0x00 },
    Edit { offset: 0x277, old: 0xB9, new: 0x00 },
    Edit { offset: 0x278, old: 0xBE, new: 0x00 },
    Edit { offset: 0x27D, old: 0x04, new: 0x10 },
    Edit { offset: 0x27E, old: 0x02, new: 0x10 },
    Edit { offset: 0x283, old: 0xA7, new: 0x00 },
    Edit { offset: 0x284, old: 0x25, new: 0x00 },
    Edit { offset: 0x285, old: 0xB9, new: 0x00 },
    Edit { offset: 0x286, old: 0x3E, new: 0x00 },
    Edit { offset: 0x28B, old: 0x02, new: 0x14 },
    Edit { offset: 0x28C, old: 0x08, new: 0x14 },
    Edit { offset: 0x2E0, old: 0x52, new: 0xDF },
    Edit { offset: 0x2E1, old: 0xB8, new: 0xDE },
    Edit { offset: 0x2E8, old: 0x1F, new: 0xAC },
    Edit { offset: 0x2E9, old: 0x85, new: 0xAB },
    Edit { offset: 0x4A9, old: 0x6A, new: 0x74 },
];

fn build(stock: &[u8], rgb: i32, disabled: bool) -> Option<Vec<u8>> {
    if stock.len() != BLOCK_LEN || !(0..=MAX_COLOUR).contains(&rgb) {
        return None;
    }
    if &stock[4..8] != b"SHAD"
        || &stock[SMOL_OFFSET..SMOL_OFFSET + 4] != b"LOMS"
        || &stock[VS_SMOL_OFFSET..VS_SMOL_OFFSET + 4] != b"LOMS"
    {
        return None;
    }
    for edit in &TEMPLATE_EDITS {
        if stock[edit.offset] != edit.old {
            return None;
        }
    }

    let mut out = stock.to_vec();
    for edit in &TEMPLATE_EDITS {
        out[edit.offset] = edit.new;
    }

    let r = ((rgb >> 16) & 0xFF) as f32 / 255.0;
    let g = ((rgb >> 8) & 0xFF) as f32 / 255.0;
    let b = (rgb & 0xFF) as f32 / 255.0;
    out[RED_OFFSET..RED_OFFSET + 4].copy_from_slice(&r.to_le_bytes());
    out[GREEN_OFFSET..GREEN_OFFSET + 4].copy_from_slice(&g.to_le_bytes());
    out[BLUE_OFFSET..BLUE_OFFSET + 4].copy_from_slice(&b.to_le_bytes());
    if disabled {
        out[INTENSITY_OFFSET..INTENSITY_OFFSET + 4].copy_from_slice(&0.0f32.to_le_bytes());
    }
    Some(out)
}

fn adjust_channel(rgb: i32, channel: usize, delta: i32) -> Option<i32> {
    let shift = match channel { 0 => 16, 1 => 8, _ => 0 };
    let current = (rgb >> shift) & 0xFF;
    let next = current + delta;
    if !(0..=0xFF).contains(&next) {
        return None;
    }
    Some((rgb & !(0xFF << shift)) | (next << shift))
}

fn push_unique(values: &mut Vec<i32>, value: i32) {
    if !values.contains(&value) {
        values.push(value);
    }
}

fn candidates(rgb: i32, disabled: bool) -> Vec<i32> {
    let mut values = Vec::new();
    if disabled {
        // The glow is fully transparent, so any packable colour is acceptable.
        // Try a few unaligned centres before their one/two-step neighbours.
        for centre in [0x00FF0000, 0x00FFFFFF, 0x00000000, 0x0000FF00, 0x000000FF, 0x00FF66CC] {
            push_unique(&mut values, centre);
            for delta in 1..=2 {
                for channel in 0..3 {
                    for sign in [1, -1] {
                        if let Some(value) = adjust_channel(centre, channel, sign * delta) {
                            push_unique(&mut values, value);
                        }
                    }
                }
            }
        }
    } else if (0..=MAX_COLOUR).contains(&rgb) {
        push_unique(&mut values, rgb);
        // The shader block has a fixed compressed slot. A 1..4/255 channel
        // adjustment is imperceptible and lets the same colour fit that slot.
        for delta in 1..=4 {
            for channel in 0..3 {
                for sign in [1, -1] {
                    if let Some(value) = adjust_channel(rgb, channel, sign * delta) {
                        push_unique(&mut values, value);
                    }
                }
            }
        }
    }
    values
}

/// Build the recoloured block. `disabled` clears the final alpha through the
/// shader's existing 0.25 intensity constant, leaving every wipe/mask shader
/// and the alpha computation itself in place.
#[no_mangle]
pub unsafe extern "C" fn hqb_pulse_template(
    stock: *const u8,
    len: usize,
    rgb: i32,
    disabled: i32,
    out: *mut u8,
) -> i32 {
    if stock.is_null() || out.is_null() {
        return 0;
    }
    let input = unsafe { std::slice::from_raw_parts(stock, len) };
    match build(input, rgb, disabled != 0) {
        Some(block) => {
            unsafe { std::ptr::copy_nonoverlapping(block.as_ptr(), out, block.len()) };
            1
        }
        None => 0,
    }
}

/// Ordered colour candidates for a requested RGB value. First entry is always
/// the exact requested colour (unless disabled). Writes at most `capacity`
/// entries and returns the number written.
#[no_mangle]
pub unsafe extern "C" fn hqb_pulse_candidates(
    rgb: i32,
    disabled: i32,
    out: *mut i32,
    capacity: i32,
) -> i32 {
    if out.is_null() || capacity <= 0 {
        return 0;
    }
    let list = candidates(rgb, disabled != 0);
    let count = list.len().min(capacity as usize);
    unsafe { std::ptr::copy_nonoverlapping(list.as_ptr(), out, count) };
    count as i32
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stock_block() -> Vec<u8> {
        let mut block = vec![0u8; BLOCK_LEN];
        block[4..8].copy_from_slice(b"SHAD");
        block[SMOL_OFFSET..SMOL_OFFSET + 4].copy_from_slice(b"LOMS");
        block[VS_SMOL_OFFSET..VS_SMOL_OFFSET + 4].copy_from_slice(b"LOMS");
        for edit in &TEMPLATE_EDITS {
            block[edit.offset] = edit.old;
        }
        // The stock shader uses 0.25 for its final intensity multiplier.
        block[INTENSITY_OFFSET..INTENSITY_OFFSET + 4].copy_from_slice(&0.25f32.to_le_bytes());
        block
    }

    #[test]
    fn template_sets_rgb_and_keeps_alpha_until_disabled() {
        let stock = stock_block();
        let rgb = 0x001E88E5;
        let block = build(&stock, rgb, false).unwrap();
        assert_eq!(&block[RED_OFFSET..RED_OFFSET + 4], &(0x1E as f32 / 255.0).to_le_bytes());
        assert_eq!(&block[GREEN_OFFSET..GREEN_OFFSET + 4], &(0x88 as f32 / 255.0).to_le_bytes());
        assert_eq!(&block[BLUE_OFFSET..BLUE_OFFSET + 4], &(0xE5 as f32 / 255.0).to_le_bytes());
        assert_ne!(&block[INTENSITY_OFFSET..INTENSITY_OFFSET + 4], &0.0f32.to_le_bytes());
        let hidden = build(&stock, rgb, true).unwrap();
        assert_eq!(&hidden[INTENSITY_OFFSET..INTENSITY_OFFSET + 4], &0.0f32.to_le_bytes());
    }

    #[test]
    fn template_rejects_unknown_layout_and_invalid_colours() {
        let stock = stock_block();
        assert!(build(&stock, -1, false).is_none());
        let mut changed = stock.clone();
        changed[0x4A9] ^= 0xFF;
        assert!(build(&changed, STOCK_COLOUR, false).is_none());
    }

    #[test]
    fn candidates_are_exact_first_and_stay_only_a_few_levels_away() {
        let values = candidates(0x00808080, false);
        assert_eq!(values[0], 0x00808080);
        assert!(values.iter().all(|c| {
            let c = *c;
            let dr = ((c >> 16 & 0xFF) - 0x80).abs();
            let dg = ((c >> 8 & 0xFF) - 0x80).abs();
            let db = ((c & 0xFF) - 0x80).abs();
            dr <= 4 && dg <= 4 && db <= 4
        }));
        let hidden = candidates(0, true);
        assert!(!hidden.is_empty());
    }
}