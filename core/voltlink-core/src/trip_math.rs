//! Distance and energy integration for the trip recorder. Port of iOS
//! `TripTrackingManager.recordSnapshot` and Android `TripMath`: one interval advances the
//! running totals only from fresh speed and power readings, and stale data marks the energy
//! total incomplete instead of inventing energy or distance.

const MAX_INTERVAL_SECONDS: f64 = 300.0;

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
}
