//! Rust-owned settings policy. Android only reads/writes Settings.System and passes one snapshot.

pub const SETTINGS_COUNT: usize = 27;
const MISSING_SETTING: i32 = i32::MIN;
const DEFAULT_PATHWAY_COLOR: i32 = 0;
const DEFAULT_SPHERICAL_WIPE_COLOR: i32 = 0x000000;
const DEFAULT_GUARDIAN_ROOMSCALE_COLOR: i32 = 0x00FF_FFFF;
const DEFAULT_GUARDIAN_STATIONARY_COLOR: i32 = 0x00FF_FFFF;

#[inline]
fn setting(values: &[i32], index: usize, default: i32) -> i32 {
    values.get(index).copied()
        .filter(|value| *value != MISSING_SETTING)
        .unwrap_or(default)
}

#[inline]
fn enabled(value: i32) -> i32 {
    if value == 1 { 1 } else { 0 }
}

#[inline]
fn clamp_dock_inset(value: i32) -> i32 { value.clamp(0, 40) }

#[inline]
fn normalize_dock_layout_mode(value: i32) -> i32 {
    if value == 1 { 1 } else { 0 }
}

#[inline]
fn clamp_dock_pin_limit(value: i32) -> i32 { value.clamp(5, 8) }

#[inline]
fn clamp_dock_length(value: i32) -> i32 { value.clamp(-100, 200) }

/// Match Java Math.round(float) followed by 25 px quantization and slider bounds.
#[inline]
fn normalize_dock_length_slider(value: i32) -> i32 {
    let scaled = value as f32 / 25.0;
    let rounded = (scaled + 0.5).floor();
    let rounded = if rounded >= i32::MAX as f32 {
        i32::MAX
    } else if rounded <= i32::MIN as f32 {
        i32::MIN
    } else {
        rounded as i32
    };
    clamp_dock_length(rounded.wrapping_mul(25))
}

/// Normalize the complete process-local Settings.System snapshot in one JNI crossing.
///
/// Input/output order:
/// 0 hide profile, 1 hide call bar, 2 Library remap, 3 battery percent,
/// 4 hide battery icon, 5 hide notifications, 6 hide notification badge,
/// 7 hide passthrough, 8 transparent destination card, 9 dock inset,
/// 10 pinned limit, 11 dock layout mode, 12 dock length, 13 show launcher,
/// 14 transition animation, 15 disable snowflakes, 16 disable top clouds,
/// 17 disable wind, 18 transition RGB colour, 19 diagnostic logging,
/// 20 customise launch-pulse colour, 21 launch-pulse RGB colour,
/// 22 disable launch-pulse glow, 23 customise roomscale boundary colour,
/// 24 roomscale boundary RGB colour, 25 customise stationary boundary colour,
/// 26 stationary boundary RGB colour.
pub fn normalize_settings(values: &[i32]) -> [i32; SETTINGS_COUNT] {
    let colour = setting(values, 18, DEFAULT_PATHWAY_COLOR);
    let wipe_colour = setting(values, 21, DEFAULT_SPHERICAL_WIPE_COLOR);
    let roomscale_colour = setting(values, 24, DEFAULT_GUARDIAN_ROOMSCALE_COLOR);
    let stationary_colour = setting(values, 26, DEFAULT_GUARDIAN_STATIONARY_COLOR);
    [
        enabled(setting(values, 0, 1)),
        enabled(setting(values, 1, 1)),
        enabled(setting(values, 2, 1)),
        enabled(setting(values, 3, 1)),
        enabled(setting(values, 4, 0)),
        enabled(setting(values, 5, 0)),
        enabled(setting(values, 6, 1)),
        enabled(setting(values, 7, 1)),
        enabled(setting(values, 8, 1)),
        clamp_dock_inset(setting(values, 9, 10)),
    clamp_dock_pin_limit(setting(values, 10, 8)),
        normalize_dock_layout_mode(setting(values, 11, 1)),
        normalize_dock_length_slider(setting(values, 12, 0)),
        enabled(setting(values, 13, 0)),
        enabled(setting(values, 14, 1)),
        enabled(setting(values, 15, 0)),
        enabled(setting(values, 16, 1)),
        enabled(setting(values, 17, 1)),
        if (0..=0x00ff_ffff).contains(&colour) { colour } else { DEFAULT_PATHWAY_COLOR },
        enabled(setting(values, 19, 0)),
        enabled(setting(values, 20, 1)),
        if (0..=0x00ff_ffff).contains(&wipe_colour) {
            wipe_colour
        } else {
            DEFAULT_SPHERICAL_WIPE_COLOR
        },
        enabled(setting(values, 22, 1)),
        enabled(setting(values, 23, 1)),
        if (0..=0x00ff_ffff).contains(&roomscale_colour) {
            roomscale_colour
        } else {
            DEFAULT_GUARDIAN_ROOMSCALE_COLOR
        },
        enabled(setting(values, 25, 1)),
        if (0..=0x00ff_ffff).contains(&stationary_colour) {
            stationary_colour
        } else {
            DEFAULT_GUARDIAN_STATIONARY_COLOR
        },
    ]
}

/// Return 1 for Russian, 0 for English, and -1 for an unset/unsupported language.
pub fn normalize_language(input: &[u8]) -> i32 {
    let mut value = input;
    while value.first().is_some_and(|byte| byte.is_ascii_whitespace()) {
        value = &value[1..];
    }
    while value.last().is_some_and(|byte| byte.is_ascii_whitespace()) {
        value = &value[..value.len() - 1];
    }
    if value.eq_ignore_ascii_case(b"ru") { 1 }
    else if value.eq_ignore_ascii_case(b"en") { 0 }
    else { -1 }
}

/// Parse the same six-digit RGB forms accepted by SettingsActivity.
pub fn parse_colour(input: &[u8]) -> i32 {
    let mut value = input;
    while value.first().is_some_and(|byte| *byte <= 0x20) {
        value = &value[1..];
    }
    while value.last().is_some_and(|byte| *byte <= 0x20) {
        value = &value[..value.len() - 1];
    }
    if value.first() == Some(&b'#') { value = &value[1..]; }
    if value.len() >= 2 && value[0] == b'0' && matches!(value[1], b'x' | b'X') {
        value = &value[2..];
    }
    if value.len() != 6 { return -1; }
    let Ok(text) = core::str::from_utf8(value) else { return -1; };
    i32::from_str_radix(text, 16).map(|rgb| rgb & 0x00ff_ffff).unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn settings_snapshot_uses_the_existing_defaults() {
        let values = normalize_settings(&[MISSING_SETTING; SETTINGS_COUNT]);
        assert_eq!(values, [
            1, 1, 1, 1, 0, 0, 1, 1, 1, 10, 8, 1, 0, 0, 1, 0, 1, 1,
            DEFAULT_PATHWAY_COLOR, 0, 1, DEFAULT_SPHERICAL_WIPE_COLOR, 1,
            1, DEFAULT_GUARDIAN_ROOMSCALE_COLOR, 1, DEFAULT_GUARDIAN_STATIONARY_COLOR,
        ]);
        assert_eq!(values[23], 1);
        assert_eq!(values[24], 0x00FF_FFFF);
        assert_eq!(values[25], 1);
        assert_eq!(values[26], 0x00FF_FFFF);
    }

    #[test]
    fn settings_snapshot_normalizes_flags_and_dock_ranges() {
        let raw = [0, 2, 0, -1, 1, 1, 0, 0, 0, 99, 1, 2, -199, 2, 0, 2, 0, -1, -1, 2, 2, -2, 2,
            2, -1, 2, -1];
        let values = normalize_settings(&raw);
        assert_eq!(&values[..9], &[0, 0, 0, 0, 1, 1, 0, 0, 0]);
        assert_eq!(values[9], 40);
        assert_eq!(values[10], 5);
        assert_eq!(values[11], 0);
        assert_eq!(values[12], -100);
        assert_eq!(values[13], 0);
        assert_eq!(&values[14..18], &[0, 0, 0, 0]);
        assert_eq!(values[18], DEFAULT_PATHWAY_COLOR);
        assert_eq!(values[19], 0);
        assert_eq!(values[20], 0);
        assert_eq!(values[21], DEFAULT_SPHERICAL_WIPE_COLOR);
        assert_eq!(values[22], 0);
        assert_eq!(values[23], 0);
        assert_eq!(values[24], DEFAULT_GUARDIAN_ROOMSCALE_COLOR);
        assert_eq!(values[25], 0);
        assert_eq!(values[26], DEFAULT_GUARDIAN_STATIONARY_COLOR);
    }

    #[test]
    fn settings_snapshot_preserves_valid_values_and_rgb_colour() {
        let raw = [1, 1, 1, 1, 0, 0, 1, 1, 1, 24, 8, 1, 125, 1, 1, 0, 1, 1, 0x00f5_0010, 1, 1, 0x0012_3456, 1,
            1, 0x00aa_bbcc, 1, 0x0011_2233];
        assert_eq!(normalize_settings(&raw), raw);
    }

    #[test]
    fn language_parser_accepts_only_ru_and_en_case_insensitively() {
        assert_eq!(normalize_language(b"ru"), 1);
        assert_eq!(normalize_language(b"RU"), 1);
        assert_eq!(normalize_language(b" en "), 0);
        assert_eq!(normalize_language(b"EN"), 0);
        assert_eq!(normalize_language(b""), -1);
        assert_eq!(normalize_language(b"fi"), -1);
        assert_eq!(normalize_language(b"russian"), -1);
    }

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
    fn slider_quantization_matches_java_rounding_for_negative_midpoints() {
        assert_eq!(normalize_dock_length_slider(-13), -25);
        assert_eq!(normalize_dock_length_slider(-12), 0);
        assert_eq!(normalize_dock_length_slider(12), 0);
        assert_eq!(normalize_dock_length_slider(13), 25);
        assert_eq!(normalize_dock_length_slider(199), 200);
        assert_eq!(normalize_dock_length_slider(-199), -100);
    }
}
