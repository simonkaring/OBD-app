//! Trip auto-start and auto-stop decision rules shared by iOS `TripTrackingManager` and
//! Android `TripTracker`. Timers, location and persistence stay native; these functions
//! decide when a trip starts, when the car counts as stationary and how much of the
//! stationary countdown is left.

/// Auto-start needs a fresh speed reading at or above this.
pub const AUTO_START_SPEED_KMH: f64 = 5.0;
/// Below this fresh speed the car counts as stationary.
pub const STATIONARY_SPEED_KMH: f64 = 1.0;

/// True when an idle tracker should open a trip from this snapshot. EV profiles can require
/// power data before auto-start so a speed-only snapshot never opens an empty trip.
pub fn should_auto_start(
    has_fresh_speed: bool,
    speed_kmh: f64,
    has_power_data: bool,
    requires_power_for_auto_start: bool,
) -> bool {
    has_fresh_speed
        && speed_kmh >= AUTO_START_SPEED_KMH
        && (has_power_data || !requires_power_for_auto_start)
}

/// True when a recording trip should arm or keep the stationary countdown. Charging counts
/// as stationary; a missing speed reading does not, so an unarmed countdown does not start
/// on a Bluetooth drop.
pub fn is_stationary(is_charging: bool, has_fresh_speed: bool, speed_kmh: f64) -> bool {
    is_charging || (has_fresh_speed && speed_kmh < STATIONARY_SPEED_KMH)
}

/// Seconds left on the stationary countdown, floored at zero.
pub fn stationary_seconds_remaining(delay_seconds: i64, elapsed_seconds: i64) -> i64 {
    (delay_seconds - elapsed_seconds).max(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn auto_start_needs_fresh_speed_and_power_when_required() {
        assert!(should_auto_start(true, 5.0, true, true));
        assert!(!should_auto_start(false, 20.0, true, true));
        assert!(!should_auto_start(true, 4.9, true, true));
        assert!(!should_auto_start(true, 20.0, false, true));
        assert!(should_auto_start(true, 20.0, false, false));
    }

    #[test]
    fn stale_speed_is_not_stationary() {
        assert!(!is_stationary(false, false, 0.0));
        assert!(is_stationary(true, false, 0.0));
        assert!(is_stationary(false, true, 0.5));
        assert!(!is_stationary(false, true, 1.0));
    }

    #[test]
    fn countdown_floors_at_zero() {
        assert_eq!(stationary_seconds_remaining(120, 30), 90);
        assert_eq!(stationary_seconds_remaining(120, 120), 0);
        assert_eq!(stationary_seconds_remaining(120, 200), 0);
    }
}
