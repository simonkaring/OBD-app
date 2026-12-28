//! Charging-session mean power shared by iOS `ChargingSessionSummary` and Android
//! `ChargingSessionMath`. A session needs positive finite energy and more than 36 seconds of
//! elapsed time before the ratio is meaningful; short samples would otherwise show a wild
//! power spike while the first SOC update settles.

const MINIMUM_AVERAGE_INTERVAL_HOURS: f64 = 0.01;

/// Delivered energy over elapsed time, in kilowatts. `None` when the inputs are not usable
/// or the session is too short to average.
pub fn average_power_kw(energy_kwh: f64, elapsed_seconds: f64) -> Option<f64> {
    if !energy_kwh.is_finite() || energy_kwh <= 0.0 || !elapsed_seconds.is_finite() {
        return None;
    }
    let hours = elapsed_seconds / 3600.0;
    if hours <= MINIMUM_AVERAGE_INTERVAL_HOURS {
        return None;
    }
    let average = energy_kwh / hours;
    average.is_finite().then_some(average)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn thirty_six_second_boundary_is_exclusive() {
        assert_eq!(average_power_kw(10.0, 36.0), None);
        let value = average_power_kw(10.0, 37.0).unwrap();
        assert!((value - 972.9729729729729).abs() < 1e-9);
    }

    #[test]
    fn non_positive_and_non_finite_values_are_rejected() {
        assert_eq!(average_power_kw(0.0, 600.0), None);
        assert_eq!(average_power_kw(-1.0, 600.0), None);
        assert_eq!(average_power_kw(f64::NAN, 600.0), None);
        assert_eq!(average_power_kw(10.0, f64::NAN), None);
        assert_eq!(average_power_kw(10.0, f64::INFINITY), None);
        assert_eq!(average_power_kw(f64::INFINITY, 600.0), None);
    }
}
