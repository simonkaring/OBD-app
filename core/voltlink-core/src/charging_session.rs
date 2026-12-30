//! Charging-session decision rules shared by iOS `ChargingTrackingManager` and Android
//! `ChargingTracker`. Persistence, timers and UI stay native; these functions decide when a
//! charging reading is active, when a candidate session is confirmed, how much energy an
//! interval adds, when the curve takes a sample and which sessions are detection artifacts.

/// Charging must be observed this long before a session is recorded.
pub const START_CONFIRMATION_SECONDS: f64 = 60.0;
/// A session shorter than this that also delivered almost no energy is discarded.
pub const MINIMUM_RETAINED_SESSION_DURATION_SECONDS: f64 = 60.0;
pub const MINIMUM_RETAINED_SESSION_ENERGY_KWH: f64 = 0.5;
/// Curve points stop growing after twelve hours of one-per-minute samples.
pub const MAX_CURVE_SAMPLES: u32 = 720;
/// Gaps at or above this are telemetry dropouts, not charging time.
const MAX_INTEGRATION_INTERVAL_SECONDS: f64 = 300.0;
const MAX_CHARGING_SPEED_KMH: f64 = 1.0;

/// True when the vehicle is charging and is not moving, or its speed reading is stale.
/// A missing speed reading is not movement: the adapter can drop while plugged in.
pub fn is_actively_charging(is_charging: bool, has_fresh_speed: bool, speed_kmh: f64) -> bool {
    is_charging && (!has_fresh_speed || speed_kmh < MAX_CHARGING_SPEED_KMH)
}

/// True when a candidate session has been observed long enough to record. Demo mode
/// confirms immediately.
pub fn confirmation_ready(is_demo: bool, first_seen_ms: i64, now_ms: i64) -> bool {
    if is_demo {
        return true;
    }
    (now_ms - first_seen_ms) as f64 >= START_CONFIRMATION_SECONDS * 1000.0
}

/// Energy added by one polling interval. Invalid, non-positive or long-dropout intervals
/// add nothing, and non-positive power never subtracts from a charge.
pub fn energy_increment_kwh(power_kw: f64, interval_seconds: f64) -> f64 {
    if !power_kw.is_finite()
        || power_kw <= 0.0
        || !interval_seconds.is_finite()
        || interval_seconds <= 0.0
        || interval_seconds >= MAX_INTEGRATION_INTERVAL_SECONDS
    {
        return 0.0;
    }
    power_kw * interval_seconds / 3600.0
}

/// True when the a curve point should be stored: one per percent of SOC or per
/// `min_interval_seconds`, whichever comes first. A zero or non-finite SOC has no curve.
pub fn curve_sample_due(
    last_soc_pct: Option<f64>,
    last_at_ms: Option<i64>,
    soc_pct: f64,
    now_ms: i64,
    min_interval_seconds: f64,
) -> bool {
    if !soc_pct.is_finite() || soc_pct <= 0.0 {
        return false;
    }
    match (last_soc_pct, last_at_ms) {
        (Some(last_soc), Some(last_at)) => {
            (soc_pct - last_soc).abs() >= 1.0
                || (now_ms - last_at) as f64 >= min_interval_seconds * 1000.0
        }
        _ => true,
    }
}

/// A session this short that delivered almost nothing cannot be a real charge.
pub fn is_trivial(duration_seconds: f64, energy_kwh: f64) -> bool {
    duration_seconds < MINIMUM_RETAINED_SESSION_DURATION_SECONDS
        && energy_kwh < MINIMUM_RETAINED_SESSION_ENERGY_KWH
}

/// True when a battery temperature reading is inside the plausible pack range.
pub fn battery_temp_plausible(value: f64) -> bool {
    value.is_finite() && value > -50.0 && value < 100.0
}

/// True when an optional range reading is present, finite and positive.
pub fn range_plausible(value: Option<f64>) -> bool {
    matches!(value, Some(v) if v.is_finite() && v > 0.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn charging_needs_stationary_or_stale_speed() {
        assert!(is_actively_charging(true, true, 0.0));
        assert!(!is_actively_charging(true, true, 5.0));
        assert!(is_actively_charging(true, false, 0.0));
        assert!(!is_actively_charging(false, true, 0.0));
    }

    #[test]
    fn confirmation_boundary_is_inclusive() {
        assert!(!confirmation_ready(false, 0, 59_999));
        assert!(confirmation_ready(false, 0, 60_000));
        assert!(confirmation_ready(true, 0, 0));
    }

    #[test]
    fn long_interval_adds_no_energy() {
        assert_eq!(energy_increment_kwh(36.0, 60.0), 0.6);
        assert_eq!(energy_increment_kwh(36.0, 300.0), 0.0);
        assert_eq!(energy_increment_kwh(36.0, 0.0), 0.0);
        assert_eq!(energy_increment_kwh(-36.0, 60.0), 0.0);
    }

    #[test]
    fn trivial_boundary_is_exclusive() {
        assert!(is_trivial(59.0, 0.4));
        assert!(!is_trivial(60.0, 0.4));
        assert!(!is_trivial(59.0, 0.5));
    }
}
