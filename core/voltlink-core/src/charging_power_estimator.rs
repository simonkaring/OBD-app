//! Charging-rate estimate from the state-of-charge slope. Port of iOS and Android
//! `ChargingPowerEstimator`: used when a profile cannot report pack current or an explicit
//! charge rate. The caller owns the snapshot and the history list; this module owns the
//! window, freshness and plausibility rules and the energy arithmetic.

/// Samples older than this are dropped from the history window.
const WINDOW_MS: i64 = 90_000;
/// The slope needs at least this much time between the oldest sample and now.
const MINIMUM_SPAN_MS: i64 = 30_000;
/// A measured charge-power reading suppresses the estimate while it is this fresh.
const MEASURED_FRESH_MS: i64 = 10_000;
/// Plausible charging-rate bounds in kW.
const MINIMUM_POWER_KW: f64 = 0.5;
const MAXIMUM_POWER_KW: f64 = 200.0;

/// A state-of-charge reading placed on the timeline.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ChargingPowerSample {
    pub timestamp_ms: i64,
    pub soc_pct: f64,
}

/// What the caller should do with the snapshot after one telemetry update.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ChargingPowerOutcome {
    /// Leave the snapshot as it is.
    Hold,
    /// The inputs were unusable: the history window is cleared and the estimate dropped.
    Reset,
    /// The slope is flat, falling or implausible: drop the estimate but keep the history.
    Clear,
    /// A plausible charging rate was estimated.
    Estimate { kw: f64 },
}

/// The updated history window and the action for the snapshot.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChargingPowerResult {
    pub samples: Vec<ChargingPowerSample>,
    pub outcome: ChargingPowerOutcome,
}

/// Applies one state-of-charge reading and returns the new history window plus the
/// snapshot action. `measured_at_ms` is set when a measured charge-power reading is in
/// effect; while it is less than 10 s old, the slope estimate yields to it.
pub fn update_charging_power(
    history: Vec<ChargingPowerSample>,
    soc_pct: f64,
    capacity_kwh: f64,
    timestamp_ms: i64,
    charging_permitted: bool,
    measured_at_ms: Option<i64>,
) -> ChargingPowerResult {
    // A profile that reports pack current has better information than an SoC slope.
    // Keep its reading until it is stale.
    if let Some(measured_at) = measured_at_ms
        && timestamp_ms.saturating_sub(measured_at) < MEASURED_FRESH_MS
    {
        return ChargingPowerResult {
            samples: history,
            outcome: ChargingPowerOutcome::Hold,
        };
    }

    if !capacity_kwh.is_finite() || capacity_kwh <= 0.0 || !charging_permitted {
        return ChargingPowerResult {
            samples: Vec::new(),
            outcome: ChargingPowerOutcome::Reset,
        };
    }

    let mut samples = history;
    samples.push(ChargingPowerSample {
        timestamp_ms,
        soc_pct,
    });
    let cutoff = timestamp_ms.saturating_sub(WINDOW_MS);
    samples.retain(|sample| sample.timestamp_ms >= cutoff);

    let Some(oldest) = samples.first().copied() else {
        return ChargingPowerResult {
            samples,
            outcome: ChargingPowerOutcome::Hold,
        };
    };
    let duration_ms = timestamp_ms.saturating_sub(oldest.timestamp_ms);
    let delta = soc_pct - oldest.soc_pct;
    if duration_ms < MINIMUM_SPAN_MS {
        return ChargingPowerResult {
            samples,
            outcome: ChargingPowerOutcome::Hold,
        };
    }
    if delta <= 0.0 {
        return ChargingPowerResult {
            samples,
            outcome: ChargingPowerOutcome::Clear,
        };
    }

    let kw = (delta / 100.0 * capacity_kwh) / (duration_ms as f64 / 1000.0 / 3600.0);
    if !kw.is_finite() || !(MINIMUM_POWER_KW..=MAXIMUM_POWER_KW).contains(&kw) {
        return ChargingPowerResult {
            samples,
            outcome: ChargingPowerOutcome::Clear,
        };
    }

    ChargingPowerResult {
        samples,
        outcome: ChargingPowerOutcome::Estimate { kw },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_non_finite_capacity_and_soc() {
        let result = update_charging_power(Vec::new(), 50.0, f64::NAN, 0, true, None);
        assert_eq!(result.outcome, ChargingPowerOutcome::Reset);
        assert!(result.samples.is_empty());

        let first = update_charging_power(Vec::new(), 50.0, 60.0, 0, true, None);
        let second = update_charging_power(first.samples, f64::INFINITY, 60.0, 30_000, true, None);
        assert_eq!(second.outcome, ChargingPowerOutcome::Clear);
        assert_eq!(second.samples.len(), 2);
    }

    #[test]
    fn holds_while_measured_power_is_fresh() {
        let result = update_charging_power(Vec::new(), 60.0, 66.5, 5_000, true, Some(0));
        assert_eq!(result.outcome, ChargingPowerOutcome::Hold);
        assert!(result.samples.is_empty());
    }
}
