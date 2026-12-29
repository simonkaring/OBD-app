//! History summary math shared by iOS (`BatteryHealthTrend`) and Android
//! (`ChargingHistoryInsights`). Both are pure reductions over recorded samples.

/// One state-of-health observation, in seconds since the Unix epoch.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BatteryHealthSample {
    pub timestamp_s: f64,
    pub soh_pct: f64,
}

/// Summary of the battery health history shown on the charging screen.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct BatteryHealthSummary {
    pub sample_count: u32,
    pub first_soh_pct: f64,
    pub latest_soh_pct: f64,
    pub observed_days: f64,
    /// Percentage points gained or lost since the first reading (negative = degradation).
    pub change_pct: f64,
    /// Percentage points per year, when the history is long enough to extrapolate.
    pub annualized_change_pct: Option<f64>,
}

/// Minimum observation span before an annualized loss rate is reported.
pub const MINIMUM_ANNUALIZATION_DAYS: f64 = 14.0;

/// Returns `None` until there are at least two usable readings.
pub fn battery_health_summarize(points: &[BatteryHealthSample]) -> Option<BatteryHealthSummary> {
    let mut readings: Vec<&BatteryHealthSample> = points
        .iter()
        .filter(|point| {
            point.soh_pct.is_finite()
                && (1.0..=100.0).contains(&point.soh_pct)
                && point.timestamp_s.is_finite()
        })
        .collect();
    readings.sort_by(|a, b| a.timestamp_s.total_cmp(&b.timestamp_s));
    let first = *readings.first()?;
    let last = *readings.last()?;
    if readings.len() < 2 {
        return None;
    }

    let observed_days = ((last.timestamp_s - first.timestamp_s) / 86_400.0).max(0.0);
    let change = last.soh_pct - first.soh_pct;
    let annualized =
        (observed_days >= MINIMUM_ANNUALIZATION_DAYS).then(|| (change / observed_days) * 365.0);

    Some(BatteryHealthSummary {
        sample_count: readings.len() as u32,
        first_soh_pct: first.soh_pct,
        latest_soh_pct: last.soh_pct,
        observed_days,
        change_pct: change,
        annualized_change_pct: annualized,
    })
}

/// One recorded charging session, reduced to what the period summary needs.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChargingHistorySession {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub total_kwh_delivered: f64,
    pub is_dc_charging: bool,
}

/// Period summary over completed charging sessions.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChargingHistorySummary {
    pub session_count: u32,
    pub energy_kwh: f64,
    pub cost: f64,
    pub has_cost: bool,
    pub dc_sessions: u32,
    pub ac_sessions: u32,
    /// Delivered energy over elapsed time across the period, not the mean of samples.
    pub average_power_kw: f64,
}

/// Aggregates completed sessions starting at or after `since_ms`.
pub fn charging_history_summarize(
    sessions: &[ChargingHistorySession],
    since_ms: i64,
    price_per_kwh: f64,
) -> ChargingHistorySummary {
    let completed: Vec<&ChargingHistorySession> = sessions
        .iter()
        .filter(|session| {
            session.end_ms.is_some()
                && session.start_ms >= since_ms
                && session.total_kwh_delivered.is_finite()
        })
        .collect();
    if completed.is_empty() {
        return ChargingHistorySummary {
            session_count: 0,
            energy_kwh: 0.0,
            cost: 0.0,
            has_cost: false,
            dc_sessions: 0,
            ac_sessions: 0,
            average_power_kw: 0.0,
        };
    }

    let mut energy = 0.0;
    let mut seconds: i64 = 0;
    let mut dc = 0u32;
    for session in &completed {
        let end = session.end_ms.unwrap_or(session.start_ms);
        energy += session.total_kwh_delivered.max(0.0);
        seconds += (end - session.start_ms).max(0) / 1000;
        if session.is_dc_charging {
            dc += 1;
        }
    }

    let price = if price_per_kwh.is_finite() && price_per_kwh > 0.0 {
        price_per_kwh
    } else {
        0.0
    };
    let count = completed.len() as u32;
    ChargingHistorySummary {
        session_count: count,
        energy_kwh: energy,
        cost: energy * price,
        has_cost: price > 0.0,
        dc_sessions: dc,
        ac_sessions: count - dc,
        average_power_kw: if seconds > 0 {
            energy / (seconds as f64 / 3600.0)
        } else {
            0.0
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn battery_health_needs_two_readings() {
        assert_eq!(
            battery_health_summarize(&[BatteryHealthSample {
                timestamp_s: 0.0,
                soh_pct: 95.0,
            }]),
            None
        );
    }

    #[test]
    fn charging_history_empty_period_is_zero() {
        let summary = charging_history_summarize(&[], 0, 0.3);
        assert_eq!(summary.session_count, 0);
        assert!(!summary.has_cost);
        assert_eq!(summary.average_power_kw, 0.0);
    }
}
