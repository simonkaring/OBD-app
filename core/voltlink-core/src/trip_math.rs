//! Distance and energy integration for the trip recorder. Port of iOS
//! `TripTrackingManager.recordSnapshot` and Android `TripMath`: one interval advances the
//! running totals only from fresh speed and power readings, and stale data marks the energy
//! total incomplete instead of inventing energy or distance.

const MAX_INTERVAL_SECONDS: f64 = 300.0;

/// GPS is only the distance source when vehicle speed is unavailable.
pub fn use_gps_distance(has_fresh_vehicle_speed: bool, has_gps_distance: bool) -> bool {
    !has_fresh_vehicle_speed && has_gps_distance
}

/// A distance interval is complete only if it is short and has a usable source.
pub fn distance_interval_complete(interval_seconds: f64, has_speed_source: bool) -> bool {
    interval_seconds.is_finite()
        && interval_seconds > 0.0
        && interval_seconds < MAX_INTERVAL_SECONDS
        && has_speed_source
}

/// Great-circle distance between usable fixes, rejecting jumps beyond the location bound.
pub fn gps_distance_meters(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    if !(-90.0..=90.0).contains(&lat1)
        || !(-90.0..=90.0).contains(&lat2)
        || !(-180.0..=180.0).contains(&lon1)
        || !(-180.0..=180.0).contains(&lon2)
    {
        return 0.0;
    }
    let radians = std::f64::consts::PI / 180.0;
    let d_lat = (lat2 - lat1) * radians;
    let d_lon = (lon2 - lon1) * radians;
    let a = (d_lat / 2.0).sin().powi(2)
        + lat1.to_radians().cos() * lat2.to_radians().cos() * (d_lon / 2.0).sin().powi(2);
    let distance = 6_371_000.0 * 2.0 * a.sqrt().atan2((1.0 - a).sqrt());
    if distance.is_finite() && distance < 500.0 {
        distance
    } else {
        0.0
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TripMathProgress {
    pub distance_km: f64,
    pub kwh_used: f64,
    pub kwh_recovered: f64,
    pub energy_complete: bool,
}

/// Adds one interval of travel and energy. A value whose reading is stale is never
/// integrated: a frozen speed would otherwise keep counting kilometres while parked, and
/// a frozen power reading would keep adding energy while parked or charging.
#[allow(clippy::too_many_arguments)]
pub fn advance(
    distance_km: f64,
    kwh_used: f64,
    kwh_recovered: f64,
    energy_complete: bool,
    interval_seconds: f64,
    speed_kmh: f64,
    power_kw: f64,
    has_fresh_speed: bool,
    has_fresh_power: bool,
    has_power_data: bool,
    is_charging: bool,
) -> TripMathProgress {
    if !interval_seconds.is_finite() || interval_seconds <= 0.0 {
        return TripMathProgress {
            distance_km,
            kwh_used,
            kwh_recovered,
            energy_complete,
        };
    }
    if interval_seconds >= MAX_INTERVAL_SECONDS {
        return TripMathProgress {
            distance_km,
            kwh_used,
            kwh_recovered,
            energy_complete: false,
        };
    }

    let hours = interval_seconds / 3600.0;
    let distance = if has_fresh_speed {
        distance_km + speed_kmh * hours
    } else {
        distance_km
    };
    let mut used = kwh_used;
    let mut recovered = kwh_recovered;
    let mut complete = energy_complete;
    if !is_charging {
        if !has_power_data || !has_fresh_power {
            complete = false;
        } else if power_kw > 0.0 {
            used += power_kw * hours;
        } else if power_kw < 0.0 {
            if !has_fresh_speed {
                complete = false;
            } else if speed_kmh >= 1.0 {
                // Regen only counts while the car is actually moving.
                recovered -= power_kw * hours;
            }
        }
    }
    TripMathProgress {
        distance_km: distance,
        kwh_used: used,
        kwh_recovered: recovered,
        energy_complete: complete,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base() -> TripMathProgress {
        TripMathProgress {
            distance_km: 0.0,
            kwh_used: 0.0,
            kwh_recovered: 0.0,
            energy_complete: true,
        }
    }

    #[test]
    fn stale_regen_marks_energy_incomplete() {
        let progress = advance(
            0.0, 0.0, 0.0, true, 60.0, 50.0, -20.0, false, true, true, false,
        );
        assert_eq!(progress.kwh_recovered, 0.0);
        assert!(!progress.energy_complete);
    }

    #[test]
    fn charging_keeps_energy_complete_without_adding() {
        let progress = advance(
            0.0, 0.0, 0.0, true, 60.0, 0.0, 11.0, true, false, false, true,
        );
        assert_eq!(progress, base());
    }

    #[test]
    fn non_finite_interval_is_ignored() {
        let progress = advance(
            1.0,
            2.0,
            3.0,
            true,
            f64::NAN,
            60.0,
            36.0,
            true,
            true,
            true,
            false,
        );
        assert_eq!(
            progress,
            TripMathProgress {
                distance_km: 1.0,
                kwh_used: 2.0,
                kwh_recovered: 3.0,
                energy_complete: true,
            }
        );
    }

    #[test]
    fn fresh_vehicle_speed_wins_over_gps_and_missing_sources_are_incomplete() {
        assert!(!use_gps_distance(true, true));
        assert!(use_gps_distance(false, true));
        assert!(!use_gps_distance(false, false));
        assert!(distance_interval_complete(1.0, true));
        assert!(!distance_interval_complete(1.0, false));
        assert!(!distance_interval_complete(300.0, true));
    }

    #[test]
    fn gps_distance_rejects_invalid_coordinates_and_large_jumps() {
        assert!(gps_distance_meters(52.52, 13.405, 52.521, 13.405) > 100.0);
        assert_eq!(gps_distance_meters(91.0, 0.0, 52.0, 13.0), 0.0);
        assert_eq!(gps_distance_meters(0.0, 0.0, 0.0, 1.0), 0.0);
    }
}
