//! Remaining charging-time projection. Port of iOS `ChargingTimeEstimator` and Android
//! `ChargingTimeEstimator`: integrates energy in 1% SOC bands, projecting the power in
//! each band from the session's own curve or a fallback DC taper. AC sessions keep the
//! current rate. All inputs are plain numbers, so callers can test the arithmetic
//! without a live session.

/// Above this rate the session is assumed to be DC, where the pack tapers toward full.
pub const DC_POWER_THRESHOLD_KW: f64 = 22.0;
/// State of charge where a DC session starts tapering in the fallback model.
pub const TAPER_START_SOC: f64 = 80.0;
/// Fraction of the current rate still delivered near 100% in the fallback model.
pub const TAPER_FLOOR_RATIO: f64 = 0.2;
/// How fast the fallback taper decays: after this many percentage points past
/// `TAPER_START_SOC`, the rate has fallen by roughly 63% of the way to its floor.
pub const TAPER_DECAY_SOC: f64 = 6.0;
/// Refuse to show an estimate beyond this horizon; it means the inputs are implausible.
pub const MAXIMUM_ESTIMATE: f64 = 24.0 * 3600.0;

/// A charge-power reading placed on the state-of-charge axis.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ChargingCurvePoint {
    pub soc_pct: f64,
    pub power_kw: f64,
}

/// Seconds needed to charge from `current_soc` to `target_soc`.
///
/// Returns `0` when the target is already reached, and `None` for unusable inputs.
pub fn seconds_to_target(
    current_soc: f64,
    target_soc: f64,
    current_power_kw: f64,
    capacity_kwh: f64,
    observed_curve: &[ChargingCurvePoint],
) -> Option<f64> {
    if !(current_soc.is_finite()
        && target_soc.is_finite()
        && current_power_kw.is_finite()
        && capacity_kwh.is_finite())
    {
        return None;
    }
    if !(0.0..=100.0).contains(&current_soc) || !(0.0..=100.0).contains(&target_soc) {
        return None;
    }
    if capacity_kwh <= 0.0 || current_power_kw <= 0.5 {
        return None;
    }
    if target_soc <= current_soc {
        return Some(0.0);
    }

    let mut seconds = 0.0;
    let mut soc = current_soc;
    while soc < target_soc - 0.0001 {
        let band_end = target_soc.min(soc + 1.0);
        let power = projected_power_kw(
            (soc + band_end) / 2.0,
            current_soc,
            current_power_kw,
            observed_curve,
        );
        if power <= 0.05 || !power.is_finite() {
            return None;
        }
        let energy_kwh = capacity_kwh * (band_end - soc) / 100.0;
        seconds += energy_kwh / power * 3600.0;
        if !seconds.is_finite() || seconds > MAXIMUM_ESTIMATE {
            return None;
        }
        soc = band_end;
    }
    Some(seconds)
}

/// Charge rate expected at a future state of charge.
///
/// AC sessions hold their rate. DC sessions either continue the slope the session has
/// already shown, or, when the curve is too short to fit one, follow a linear taper from
/// 80% to `TAPER_FLOOR_RATIO` of the current rate at 100%.
pub fn projected_power_kw(
    soc: f64,
    current_soc: f64,
    current_power_kw: f64,
    observed_curve: &[ChargingCurvePoint],
) -> f64 {
    if soc.is_nan()
        || current_soc.is_nan()
        || soc <= current_soc
        || current_power_kw.is_nan()
        || current_power_kw <= DC_POWER_THRESHOLD_KW
    {
        return current_power_kw;
    }

    if let Some(slope) = observed_taper_slope(observed_curve) {
        let projected = current_power_kw + slope * (soc - current_soc);
        let floor = f64::max(0.5, current_power_kw * 0.05);
        return f64::min(current_power_kw, f64::max(floor, projected));
    }

    // Real DC curves fall away quickly after 80% rather than in a straight line, so a
    // linear taper over 80...100 systematically overestimates the last 20 points.
    if soc <= TAPER_START_SOC {
        return current_power_kw;
    }
    let ratio = TAPER_FLOOR_RATIO
        + (1.0 - TAPER_FLOOR_RATIO) * (-(soc - TAPER_START_SOC) / TAPER_DECAY_SOC).exp();
    current_power_kw * ratio
}

/// Negative kW-per-percent slope from the newest part of the curve, if it is measurable.
///
/// Uses the last two readings at least half a percent apart so SOC jitter between polls
/// does not produce an absurd slope. A curve that is flat or rising yields `None`, and
/// the fallback taper applies instead.
pub fn observed_taper_slope(curve: &[ChargingCurvePoint]) -> Option<f64> {
    let mut readings: Vec<ChargingCurvePoint> = curve
        .iter()
        .copied()
        .filter(|p| {
            p.soc_pct.is_finite() && p.power_kw.is_finite() && p.soc_pct > 0.0 && p.power_kw > 0.0
        })
        .collect();
    readings.sort_by(|a, b| {
        a.soc_pct
            .partial_cmp(&b.soc_pct)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    let last = readings.last()?;
    let previous = readings
        .iter()
        .rev()
        .find(|p| last.soc_pct - p.soc_pct >= 0.5)?;
    if last.soc_pct <= previous.soc_pct {
        return None;
    }
    let slope = (last.power_kw - previous.power_kw) / (last.soc_pct - previous.soc_pct);
    (slope < 0.0 && slope.is_finite()).then_some(slope)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_non_finite_inputs() {
        let curve = [];
        assert_eq!(seconds_to_target(f64::NAN, 80.0, 50.0, 60.0, &curve), None);
        assert_eq!(
            seconds_to_target(f64::INFINITY, 80.0, 50.0, 60.0, &curve),
            None
        );
        assert!(projected_power_kw(90.0, 80.0, f64::NAN, &curve).is_nan());
        assert_eq!(observed_taper_slope(&[]), None);
    }
}
