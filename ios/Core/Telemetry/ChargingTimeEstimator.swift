import Foundation

/// A charge-power reading placed on the state-of-charge axis, used to project how long the
/// rest of a session will take.
public struct ChargingCurveSample: Sendable, Equatable {
    public let socPct: Double
    public let powerKW: Double

    public init(socPct: Double, powerKW: Double) {
        self.socPct = socPct
        self.powerKW = powerKW
    }
}

/// Projects remaining charging time by integrating energy band-by-band instead of dividing
/// once by the current rate.
///
/// A single division by the live power is badly wrong on DC chargers because the pack tapers
/// as it fills: an 80 kW session shows a 10-minute estimate for the last 10% that in reality
/// takes 40. The estimator walks 1% SOC bands, projects the power in each band from the
/// session's own curve, and sums the energy needed. AC charging does not taper, so it keeps
/// the current rate. The arithmetic lives in the shared Rust core (`voltlink-core`).
public enum ChargingTimeEstimator {
    /// Above this rate the session is assumed to be DC, where the pack tapers toward full.
    public static let dcPowerThresholdKW = RustCore.dcPowerThresholdKW
    /// State of charge where a DC session starts tapering in the fallback model.
    public static let taperStartSOC = RustCore.taperStartSOC
    /// Fraction of the current rate still delivered near 100% in the fallback model.
    public static let taperFloorRatio = RustCore.taperFloorRatio
    /// How fast the fallback taper decays: after this many percentage points past
    /// `taperStartSOC`, the rate has fallen by roughly 63% of the way to its floor.
    public static let taperDecaySOC = RustCore.taperDecaySOC
    /// Refuse to show an estimate beyond this horizon; it means the inputs are implausible.
    public static let maximumEstimate: TimeInterval = RustCore.maximumEstimate

    /// Seconds needed to charge from `currentSOC` to `targetSOC`.
    ///
    /// - Parameters:
    ///   - observedCurve: Power/SOC readings from the current session. When they show the
    ///     rate falling, their slope projects the next bands; otherwise the DC taper model is
    ///     used above 80%.
    /// - Returns: `0` when the target is already reached, and `nil` for unusable inputs.
    public static func secondsToTarget(
        currentSOC: Double,
        targetSOC: Double,
        currentPowerKW: Double,
        capacityKWh: Double,
        observedCurve: [ChargingCurveSample] = []
    ) -> TimeInterval? {
        RustCore.chargingSeconds(
            currentSOC: currentSOC,
            targetSOC: targetSOC,
            currentPowerKW: currentPowerKW,
            capacityKWh: capacityKWh,
            observedCurve: points(from: observedCurve))
    }

    /// Charge rate expected at a future state of charge.
    ///
    /// AC sessions hold their rate. DC sessions either continue the slope the session has
    /// already shown, or, when the curve is too short to fit one, follow a linear taper from
    /// 80% to `taperFloorRatio` of the current rate at 100%.
    public static func projectedPowerKW(
        atSOC soc: Double,
        currentSOC: Double,
        currentPowerKW: Double,
        observedCurve: [ChargingCurveSample]
    ) -> Double {
        RustCore.chargingPowerKW(
            soc: soc,
            currentSOC: currentSOC,
            currentPowerKW: currentPowerKW,
            observedCurve: points(from: observedCurve))
    }

    /// Negative kW-per-percent slope from the newest part of the curve, if it is measurable.
    ///
    /// Uses the last two readings at least half a percent apart so SOC jitter between polls
    /// does not produce an absurd slope. A curve that is flat or rising yields nil, and the
    /// fallback taper applies instead.
    static func observedTaperSlope(curve: [ChargingCurveSample]) -> Double? {
        RustCore.chargingSlope(observedCurve: points(from: curve))
    }

    private static func points(from curve: [ChargingCurveSample]) -> [ChargingCurvePoint] {
        curve.map { ChargingCurvePoint(socPct: $0.socPct, powerKw: $0.powerKW) }
    }
}
