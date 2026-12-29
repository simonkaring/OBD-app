import Foundation

/// One state-of-health reading reduced to just the values the trend math needs, so the
/// summary is testable without SwiftData or SwiftUI.
public struct BatteryHealthPoint: Sendable, Equatable {
    public let date: Date
    public let sohPct: Double

    public init(date: Date, sohPct: Double) {
        self.date = date
        self.sohPct = sohPct
    }
}

/// Summary of the battery health history shown on the Charging tab.
///
/// `annualizedChangePct` needs at least two weeks of observations before it is reported;
/// extrapolating a multi-year loss rate from a couple of days produces nonsense.
public struct BatteryHealthTrend: Sendable, Equatable {
    public static let minimumAnnualizationDays = RustCore.minimumBatteryHealthAnnualizationDays

    public let sampleCount: Int
    public let firstSohPct: Double
    public let latestSohPct: Double
    public let observedDays: Double
    /// Percentage points gained or lost since the first reading (negative = degradation).
    public let changePct: Double
    /// Percentage points per year, when the history is long enough to extrapolate.
    public let annualizedChangePct: Double?

    public init(
        sampleCount: Int, firstSohPct: Double, latestSohPct: Double, observedDays: Double, changePct: Double,
        annualizedChangePct: Double?
    ) {
        self.sampleCount = sampleCount
        self.firstSohPct = firstSohPct
        self.latestSohPct = latestSohPct
        self.observedDays = observedDays
        self.changePct = changePct
        self.annualizedChangePct = annualizedChangePct
    }

    /// Returns nil until there are at least two usable readings.
    public static func summarize(points: [BatteryHealthPoint]) -> BatteryHealthTrend? {
        let samples = points.map {
            BatteryHealthSample(timestampS: $0.date.timeIntervalSince1970, sohPct: $0.sohPct)
        }
        guard let summary = RustCore.batteryHealthSummary(samples) else { return nil }
        return BatteryHealthTrend(
            sampleCount: Int(summary.sampleCount),
            firstSohPct: summary.firstSohPct,
            latestSohPct: summary.latestSohPct,
            observedDays: summary.observedDays,
            changePct: summary.changePct,
            annualizedChangePct: summary.annualizedChangePct
        )
    }
}
