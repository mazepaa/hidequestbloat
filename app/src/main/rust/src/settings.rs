//! Pure settings parsing and normalization shared by the Android UI and SystemUX hooks.

/// Parse the same six-digit RGB forms accepted by SettingsActivity.
pub fn parse_colour(input: &[u8]) -> i32 {
    let mut value = input;
    while value.first().is_some_and(|byte| *byte <= 0x20) {
        value = &value[1..];
    }
    while value.last().is_some_and(|byte| *byte <= 0x20) {
        value = &value[..value.len() - 1];
    }
    if value.first() == Some(&b'#') {
        value = &value[1..];
    }
    if value.len() >= 2 && value[0] == b'0' && matches!(value[1], b'x' | b'X') {
        value = &value[2..];
    }
    if value.len() != 6 {
        return -1;
    }
    let Ok(text) = core::str::from_utf8(value) else {
        return -1;
    };
    i32::from_str_radix(text, 16).map(|rgb| rgb & 0x00ff_ffff).unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn hqb_clamp_dock_inset(value: i32) -> i32 {
    value.clamp(0, 40)
}

#[no_mangle]
pub extern "C" fn hqb_normalize_dock_layout_mode(value: i32) -> i32 {
    if value == 1 { 1 } else { 0 }
}

#[no_mangle]
pub extern "C" fn hqb_clamp_dock_pin_limit(value: i32) -> i32 {
    value.clamp(3, 10)
}

#[no_mangle]
pub extern "C" fn hqb_clamp_dock_recent_limit(value: i32) -> i32 {
    value.clamp(3, 5)
}

#[no_mangle]
pub extern "C" fn hqb_clamp_dock_length(value: i32) -> i32 {
    value.clamp(-100, 200)
}

/// Match Java Math.round(float) followed by 25 px quantization and the slider bounds.
#[no_mangle]
pub extern "C" fn hqb_normalize_dock_length_slider(value: i32) -> i32 {
    let scaled = value as f32 / 25.0;
    let rounded = (scaled + 0.5).floor();
    let rounded = if rounded >= i32::MAX as f32 {
        i32::MAX
    } else if rounded <= i32::MIN as f32 {
        i32::MIN
    } else {
        rounded as i32
    };
    hqb_clamp_dock_length(rounded.wrapping_mul(25))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn colour_parser_accepts_existing_forms_and_preserves_rgb() {
        assert_eq!(parse_colour(b"F50010"), 0x00f50010);
        assert_eq!(parse_colour(b"#121214"), 0x00121214);
        assert_eq!(parse_colour(b"0x1e88E5"), 0x001e88e5);
        assert_eq!(parse_colour(b"  #43A047  "), 0x0043a047);
        assert_eq!(parse_colour(b"\t8E24AA\n"), 0x008e24aa);
    }

    #[test]
    fn colour_parser_rejects_invalid_lengths_and_digits() {
        for input in [b"".as_slice(), b"FFF", b"1234567", b"#12GG00", b"##12345", b"0x123"] {
            assert_eq!(parse_colour(input), -1, "input: {input:?}");
        }
    }

    #[test]
    fn inset_and_layout_mode_are_normalized_in_rust() {
        assert_eq!(hqb_clamp_dock_inset(-1), 0);
        assert_eq!(hqb_clamp_dock_inset(10), 10);
        assert_eq!(hqb_clamp_dock_inset(99), 40);
        assert_eq!(hqb_normalize_dock_layout_mode(0), 0);
        assert_eq!(hqb_normalize_dock_layout_mode(1), 1);
        assert_eq!(hqb_normalize_dock_layout_mode(2), 0);
    }

    #[test]
    fn pin_limit_uses_the_same_three_to_ten_bounds() {
        assert_eq!(hqb_clamp_dock_pin_limit(0), 3);
        assert_eq!(hqb_clamp_dock_pin_limit(3), 3);
        assert_eq!(hqb_clamp_dock_pin_limit(8), 8);
        assert_eq!(hqb_clamp_dock_pin_limit(10), 10);
        assert_eq!(hqb_clamp_dock_pin_limit(20), 10);
    }

    #[test]
    fn recent_limit_uses_the_same_three_to_five_bounds() {
        assert_eq!(hqb_clamp_dock_recent_limit(0), 3);
        assert_eq!(hqb_clamp_dock_recent_limit(3), 3);
        assert_eq!(hqb_clamp_dock_recent_limit(5), 5);
        assert_eq!(hqb_clamp_dock_recent_limit(10), 5);
    }

    #[test]
    fn dock_length_clamp_preserves_manual_bounds() {
        assert_eq!(hqb_clamp_dock_length(-500), -100);
        assert_eq!(hqb_clamp_dock_length(-175), -100);
        assert_eq!(hqb_clamp_dock_length(-100), -100);
        assert_eq!(hqb_clamp_dock_length(0), 0);
        assert_eq!(hqb_clamp_dock_length(200), 200);
        assert_eq!(hqb_clamp_dock_length(500), 200);
    }

    #[test]
    fn slider_quantization_matches_java_rounding_for_negative_midpoints() {
        assert_eq!(hqb_normalize_dock_length_slider(-13), -25);
        assert_eq!(hqb_normalize_dock_length_slider(-12), 0);
        assert_eq!(hqb_normalize_dock_length_slider(12), 0);
        assert_eq!(hqb_normalize_dock_length_slider(13), 25);
        assert_eq!(hqb_normalize_dock_length_slider(199), 200);
        assert_eq!(hqb_normalize_dock_length_slider(-199), -100);
    }
}
