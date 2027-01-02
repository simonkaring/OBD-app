//! Period summary for recorded trips. Port of iOS and Android
//! `TripHistoryInsights.summarize`: filters to completed trips inside the reporting period,
//! sums distance and net energy, and derives weighted efficiency and electricity cost.
//! Calendar-month boundaries stay in the host apps because they depend on the platform
//! calendar and time zone.

/// One stored trip reduced to just the values the summary needs.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TripHistoryEntry {
    pub start_time_ms: i64,
    pub completed: bool,
    pub energy_complete: bool,
    pub distance_complete: bool,
    pub distance_km: f64,
    pub total_kwh_used: f64,
    pub total_kwh_recovered: Option<f64>,
}

/// Summary values shown on the trip log period card.
#[derive(Debug, Default, Clone, PartialEq, uniffi::Record)]
pub struct TripHistorySummary {
    pub trip_count: u32,
    pub energy_complete: bool,
    pub distance_complete: bool,
    pub distance_km: f64,
    /// Net energy drawn from the pack (used minus recovered), never negative.
    pub energy_kwh: f64,
    pub efficiency_kwh_per_100_km: f64,
    pub cost: f64,
    pub has_cost: bool,
}

/// Summarizes completed trips that start at or after `since_ms`. `price_per_kwh` at or
/// below zero, or non-finite, disables the cost estimate.
pub fn summarize(
    trips: &[TripHistoryEntry],
    since_ms: i64,
    price_per_kwh: f64,
) -> TripHistorySummary {
    let completed = trips.iter().filter(|trip| {
        trip.completed
            && trip.start_time_ms >= since_ms
            && trip.distance_km.is_finite()
            && trip.total_kwh_used.is_finite()
    });
    let mut count: u32 = 0;
    let mut distance = 0.0;
    let mut energy = 0.0;
    let mut energy_complete = true;
    let mut distance_complete = true;
    for trip in completed {
        count += 1;
        energy_complete &= trip.energy_complete;
        distance_complete &= trip.distance_complete;
        distance += trip.distance_km.max(0.0);
        let recovered = trip.total_kwh_recovered.unwrap_or(0.0);
        let recovered_energy = if recovered.is_finite() {
            recovered.max(0.0)
        } else {
            0.0
        };
        energy += (trip.total_kwh_used - recovered_energy).max(0.0);
    }
    if count == 0 {
        return TripHistorySummary::default();
    }
    if !energy_complete || !distance_complete {
        return TripHistorySummary {
            trip_count: count,
            energy_complete,
            distance_complete,
            distance_km: distance,
            ..TripHistorySummary::default()
        };
    }

    let efficiency = if distance > 0.1 {
        (energy / distance) * 100.0
    } else {
        0.0
    };
    let price = if price_per_kwh.is_finite() && price_per_kwh > 0.0 {
        price_per_kwh
    } else {
        0.0
    };
    TripHistorySummary {
        trip_count: count,
        energy_complete,
        distance_complete,
        distance_km: distance,
        energy_kwh: energy,
        efficiency_kwh_per_100_km: efficiency,
        cost: energy * price,
        has_cost: price > 0.0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn trip(distance_km: f64, used: f64, recovered: Option<f64>) -> TripHistoryEntry {
        TripHistoryEntry {
            start_time_ms: 1_000,
            completed: true,
            energy_complete: true,
            distance_complete: true,
            distance_km,
            total_kwh_used: used,
            total_kwh_recovered: recovered,
        }
    }

    #[test]
    fn ignores_non_finite_entries() {
        let summary = summarize(&[trip(f64::NAN, 1.0, None)], 0, 0.4);
        assert_eq!(summary, TripHistorySummary::default());

        let summary = summarize(&[trip(10.0, f64::INFINITY, None)], 0, 0.4);
        assert_eq!(summary, TripHistorySummary::default());

        let summary = summarize(&[trip(10.0, 2.0, Some(f64::NAN))], 0, 0.4);
        assert_eq!(summary.energy_kwh, 2.0);
        assert_eq!(summary.distance_km, 10.0);
    }

    #[test]
    fn non_positive_or_non_finite_price_hides_cost() {
        for price in [0.0, -1.0, f64::NAN, f64::INFINITY] {
            let summary = summarize(&[trip(10.0, 2.0, None)], 0, price);
            assert!(!summary.has_cost);
            assert_eq!(summary.cost, 0.0);
        }
    }

    #[test]
    fn incomplete_distance_keeps_total_but_hides_efficiency() {
        let mut partial = trip(10.0, 2.0, None);
        partial.distance_complete = false;
        let summary = summarize(&[partial], 0, 0.4);
        assert_eq!(summary.distance_km, 10.0);
        assert!(!summary.distance_complete);
        assert_eq!(summary.efficiency_kwh_per_100_km, 0.0);
        assert!(!summary.has_cost);
    }

    #[test]
    fn excludes_active_trips_and_trips_before_the_period() {
        let mut active = trip(10.0, 2.0, None);
        active.completed = false;
        let mut early = trip(10.0, 2.0, None);
        early.start_time_ms = 999;
        let summary = summarize(&[active, early], 1_000, 0.4);
        assert_eq!(summary, TripHistorySummary::default());
    }
}
