import Foundation

/// Estimates charging power from the SoC slope when the vehicle/profile cannot report
/// pack current or an explicit charge rate. The caller keeps the snapshot and the history
/// window; the window, freshness and plausibility rules live in the shared Rust core.
struct ChargingPowerEstimator {
    private var history: [ChargingPowerSample] = []

    mutating func reset() {
        history.removeAll()
    }

    /// Clears an estimate that has outlived its SoC reading (or that must yield to a
    /// measured pack-power reading).
    mutating func clear(snapshot: inout TelemetrySnapshot) {
        guard snapshot.chargePowerSource == .socEstimate else { return }
        snapshot.isCharging = false
        snapshot.chargePowerKW = 0
        snapshot.chargePowerUpdatedAt = nil
        snapshot.chargePowerSource = nil
    }

    /// Drops the history window and the published estimate. Returns whether the snapshot
    /// changed so callers can decide whether to notify downstream consumers.
    @discardableResult
    mutating func invalidate(snapshot: inout TelemetrySnapshot) -> Bool {
        guard snapshot.chargePowerSource == .socEstimate else { return false }
        clear(snapshot: &snapshot)
        reset()
        return true
    }

    mutating func update(
        soc: Double,
        capacityKWh: Double,
        timestamp: Date,
        chargingPermitted: Bool,
        snapshot: inout TelemetrySnapshot
    ) {
        let measuredAt: Int64? =
            if snapshot.chargePowerSource == .measured {
                snapshot.chargePowerUpdatedAt.map(Self.milliseconds)
            } else {
                nil
            }
        let result = RustCore.chargingPower(
            history: history,
            socPct: soc,
            capacityKWH: capacityKWh,
            timestampMs: Self.milliseconds(timestamp),
            chargingPermitted: chargingPermitted,
            measuredAtMS: measuredAt)
        history = result.samples
        switch result.outcome {
        case .hold:
            break
        case .reset, .clear:
            clear(snapshot: &snapshot)
        case .estimate(let kw):
            snapshot.isCharging = true
            snapshot.chargePowerKW = kw
            snapshot.chargePowerUpdatedAt = timestamp
            snapshot.chargePowerSource = .socEstimate
        }
    }

    private static func milliseconds(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded(.towardZero))
    }
}
