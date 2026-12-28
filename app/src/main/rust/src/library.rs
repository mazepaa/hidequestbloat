use core::slice;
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

const LIBRARY_DUPLICATE_GUARD_MS: u64 = 85;
const LIBRARY_DOUBLE_TAP_WINDOW_MS: u64 = 360;
const LIBRARY_HOLD_TIMEOUT_MS: u64 = 560;
const LIBRARY_HOLD_DEBOUNCE_MS: u64 = 450;
const LIBRARY_TOUCH_SLOP_MULTIPLIER: f32 = 2.5;
// A controller ray drifts naturally while the user holds the button. Cancel a hold
// only after a deliberate movement of several tiles (~120 dp), not a couple of cm.
const LIBRARY_TOUCH_SLOP_MIN_DP: f32 = 120.0;

#[no_mangle]
pub extern "C" fn hqb_library_double_tap_timeout_ms() -> u64 {
    LIBRARY_DOUBLE_TAP_WINDOW_MS
}

#[no_mangle]
pub extern "C" fn hqb_library_hold_timeout_ms() -> u64 {
    LIBRARY_HOLD_TIMEOUT_MS
}

#[no_mangle]
pub extern "C" fn hqb_library_touch_slop(platform_slop: f32, density: f32) -> f32 {
    if !platform_slop.is_finite() || !density.is_finite() || density <= 0.0 {
        return LIBRARY_TOUCH_SLOP_MIN_DP;
    }
    (platform_slop * LIBRARY_TOUCH_SLOP_MULTIPLIER)
        .max(LIBRARY_TOUCH_SLOP_MIN_DP * density)
}

/// Returns 0 for a duplicate event, 1 for a first tap, 2 for a double tap.
#[no_mangle]
pub extern "C" fn hqb_library_tap_decision(root: u64, now_ms: u64) -> i32 {
    if root == 0 {
        return -1;
    }
    let Ok(mut taps) = library_taps().lock() else {
        return -2;
    };
    if let Some(previous) = taps.get(&root).copied() {
        let elapsed = now_ms.saturating_sub(previous.last_tap_ms);
        if elapsed < LIBRARY_DUPLICATE_GUARD_MS {
            return 0;
        }
        if elapsed <= LIBRARY_DOUBLE_TAP_WINDOW_MS {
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



#[derive(Clone, Copy)]
struct LibraryHoldState {
    started_ms: u64,
    down_x: f32,
    down_y: f32,
    active: bool,
    last_hold_ms: u64,
}

static LIBRARY_HOLDS: OnceLock<Mutex<HashMap<u64, LibraryHoldState>>> = OnceLock::new();

fn library_holds() -> &'static Mutex<HashMap<u64, LibraryHoldState>> {
    LIBRARY_HOLDS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Begin tracking a Library press. Coordinates are raw screen coordinates from MotionEvent.
#[no_mangle]
pub extern "C" fn hqb_library_hold_begin(root: u64, now_ms: u64, x: f32, y: f32) -> i32 {
    if root == 0 || !x.is_finite() || !y.is_finite() { return -1; }
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    let state = holds.entry(root).or_insert(LibraryHoldState {
        started_ms: 0, down_x: 0.0, down_y: 0.0, active: false,
        last_hold_ms: 0,
    });
    state.started_ms = now_ms;
    state.down_x = x;
    state.down_y = y;
    state.active = true;
    1
}

/// Cancel a hold when controller-ray movement exceeds the supplied slop.
#[no_mangle]
pub extern "C" fn hqb_library_hold_move(root: u64, x: f32, y: f32, slop: f32) -> i32 {
    if root == 0 || !x.is_finite() || !y.is_finite() || !slop.is_finite() || slop < 0.0 {
        return -1;
    }
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    let Some(state) = holds.get_mut(&root) else { return 0; };
    if !state.active { return 0; }
    let dx = x - state.down_x;
    let dy = y - state.down_y;
    if dx * dx + dy * dy > slop * slop {
        state.active = false;
        return 0;
    }
    1
}

/// Finish a touch stream without changing the remembered long-press debounce.
#[no_mangle]
pub extern "C" fn hqb_library_hold_end(root: u64) {
    if let Ok(mut holds) = library_holds().lock() {
        if let Some(state) = holds.get_mut(&root) { state.active = false; }
    }
}

/// Return 1 once when the press reaches timeout; subsequent calls return 0.
#[no_mangle]
pub extern "C" fn hqb_library_hold_expired(root: u64, now_ms: u64) -> i32 {
    if root == 0 { return -1; }
    let Ok(mut holds) = library_holds().lock() else { return -2; };
    let Some(state) = holds.get_mut(&root) else { return 0; };
    if !state.active || now_ms.saturating_sub(state.started_ms) < LIBRARY_HOLD_TIMEOUT_MS { return 0; }
    state.active = false;
    if state.last_hold_ms != 0 && now_ms.saturating_sub(state.last_hold_ms) < LIBRARY_HOLD_DEBOUNCE_MS {
        return 0;
    }
    state.last_hold_ms = now_ms;
    if let Ok(mut taps) = library_taps().lock() { taps.remove(&root); }
    1
}

/// Suppress the synthetic click Android may emit immediately after a long press.
#[no_mangle]
pub extern "C" fn hqb_library_was_recently_held(root: u64, now_ms: u64) -> i32 {
    if root == 0 { return 0; }
    let Ok(holds) = library_holds().lock() else { return 0; };
    holds.get(&root).map_or(0, |state|
        if state.last_hold_ms != 0 && now_ms.saturating_sub(state.last_hold_ms) < LIBRARY_HOLD_DEBOUNCE_MS { 1 } else { 0 })
}

/// Library visibility identifiers that must never remain in SystemUX's hidden-item set.
#[no_mangle]
pub unsafe extern "C" fn hqb_is_library_hidden_id(data: *const u8, len: usize) -> i32 {
    if data.is_null() || len == 0 { return 0; }
    let value = unsafe { slice::from_raw_parts(data, len) };
    if value == b"aui_bar_library"
        || value == b"AUI_BAR_LIBRARY"
        || value == b"navigation_button_library" { 1 } else { 0 }
}


#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn library_tap_state_machine_distinguishes_single_double_and_duplicate() {
        hqb_library_tap_reset(77);
        assert_eq!(hqb_library_tap_decision(77, 1000), 1);
        assert_eq!(hqb_library_tap_decision(77, 1050), 0);
        assert_eq!(hqb_library_tap_decision(77, 1200), 2);
        assert_eq!(hqb_library_tap_decision(77, 1300), 1);
        assert_eq!(hqb_library_tap_decision(77, 1700), 1);
        hqb_library_tap_reset(77);
    }

    #[test]
    fn library_hold_state_machine_handles_jitter_timeout_and_click_suppression() {
        let root = 7701;
        hqb_library_hold_end(root);
        assert_eq!(hqb_library_hold_begin(root, 1000, 10.0, 20.0), 1);
        assert_eq!(hqb_library_hold_move(root, 12.0, 22.0, 28.0), 1);
        assert_eq!(hqb_library_hold_expired(root, 1559), 0);
        assert_eq!(hqb_library_hold_expired(root, 1560), 1);
        assert_eq!(hqb_library_was_recently_held(root, 1600), 1);
        assert_eq!(hqb_library_tap_decision(root, 1600), 1);
        assert_eq!(hqb_library_hold_begin(root, 2000, 10.0, 20.0), 1);
        assert_eq!(hqb_library_hold_move(root, 50.0, 20.0, 28.0), 0);
        assert_eq!(hqb_library_hold_expired(root, 2600), 0);
        assert_eq!(hqb_library_was_recently_held(root, 2600), 0);
    }

    #[test]
    fn library_touch_slop_preserves_platform_scaling_and_fallback() {
        assert_eq!(hqb_library_touch_slop(10.0, 2.0), 240.0);
        assert_eq!(hqb_library_touch_slop(f32::NAN, 2.0), 120.0);
        assert_eq!(hqb_library_touch_slop(10.0, 0.0), 120.0);
        // Quest 3S density 1.25: 120 * 1.25 = 150 px, not the tiny platform slop.
        assert_eq!(hqb_library_touch_slop(10.0, 1.25), 150.0);
    }

    #[test]
    fn library_hidden_identifier_match_is_exact() {
        for value in [b"aui_bar_library".as_slice(),
                      b"AUI_BAR_LIBRARY".as_slice(),
                      b"navigation_button_library".as_slice()] {
            assert_eq!(unsafe { hqb_is_library_hidden_id(value.as_ptr(), value.len()) }, 1);
        }
        let other = b"com.threethan.launcher";
        assert_eq!(unsafe { hqb_is_library_hidden_id(other.as_ptr(), other.len()) }, 0);
    }

}
