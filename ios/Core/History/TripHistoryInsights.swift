import Foundation

/// Aggregates completed trips into the period summary shown on the Log tab.
///
/// Kept as a value type outside the view so the arithmetic (net energy, weighted
/// efficiency, cost) is testable without SwiftUI or a live manager. The filtering and
/// arithmetic live in the shared Rust core; only the calendar month stays in Swift.
public struct TripHistoryInsights: Sendable, Equatable {
    public let tripCount: Int
    public let distanceKm: Double
    /// Net energy drawn from the pack (used minus recovered), never negative.
    public let energyKWh: Double
    public let efficiencyKWhPer100Km: Double
    public let cost: Double
    public let hasCost: Bool
    public let energyComplete: Bool
    public let distanceComplete: Bool

    public init(
        tripCount: Int, distanceKm: Double, energyKWh: Double, efficiencyKWhPer100Km: Double, cost: Double, hasCost: Bool,
        energyComplete: Bool = false, distanceComplete: Bool = false
    ) {
        self.tripCount = tripCount
        self.distanceKm = distanceKm
        self.energyKWh = energyKWh
        self.efficiencyKWhPer100Km = efficiencyKWhPer100Km
        self.cost = cost
        self.hasCost = hasCost
        self.energyComplete = energyComplete
        self.distanceComplete = distanceComplete
    }

    public static let empty = TripHistoryInsights(
        tripCount: 0, distanceKm: 0, energyKWh: 0, efficiencyKWhPer100Km: 0, cost: 0, hasCost: false)

    /// - Parameters:
    ///   - trips: All recorded trips; incomplete (active) trips are ignored.
    ///   - since: Inclusive start of the reporting period.
    ///   - pricePerKWh: User's electricity price; `0` disables the cost estimate.
    public static func summarize(trips: [TripModel], since: Date, pricePerKWh: Double = 0) -> TripHistoryInsights {
        let entries = trips.map { trip in
            TripHistoryEntry(
                startTimeMs: milliseconds(trip.startTime),
                completed: trip.endTime != nil,
                energyComplete: trip.energyComplete,
                distanceComplete: trip.distanceComplete,
                distanceKm: trip.distanceKm,
                totalKwhUsed: trip.totalKWhUsed,
                totalKwhRecovered: trip.totalKWhRecovered)
        }
        let summary = RustCore.tripHistorySummary(
            entries, sinceMs: milliseconds(since), pricePerKwh: pricePerKWh)
        return TripHistoryInsights(
            tripCount: Int(summary.tripCount),
            distanceKm: summary.distanceKm,
            energyKWh: summary.energyKwh,
            efficiencyKWhPer100Km: summary.efficiencyKwhPer100Km,
            cost: summary.cost,
            hasCost: summary.hasCost,
            energyComplete: summary.energyComplete,
            distanceComplete: summary.distanceComplete)
    }

    /// Start of the current calendar month, used as the default reporting period.
    public static func startOfMonth(containing date: Date = .now, calendar: Calendar = .current) -> Date {
        calendar.date(from: calendar.dateComponents([.year, .month], from: date)) ?? date
    }

    private static func milliseconds(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded(.towardZero))
    }
}
