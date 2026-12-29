import Foundation

/// Community OBD profile for 2022–2024 Hyundai IONIQ 5 and Kia EV6.
/// Commands and byte formulas are from iternio/ev-obd-pids (Apache-2.0),
/// hkmc/Ioniq5.json. Validate against the connected vehicle before treating
/// this as a dealer-grade diagnostic profile.
public struct HyundaiKiaEGMPProfile: VehicleProfile {
    public let vehicleName = "Hyundai/Kia E-GMP"
    public let isElectricVehicle = true
    public let batteryUsableCapacityKWh: Double = 77.4
    /// Conservative WLTP range across IONIQ 5 / EV6 trims.
    public let estimatedFullRangeKm: Double? = 460.0

    public var initializationCommands: [String] {
        ["AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT ST FF", "AT SP 6"]
    }

    public var pollingCommands: [String] {
        ["ATCRA7EC", "220101", "220105"]
    }

    public var supportedMetrics: Set<TelemetryMetric> {
        // `parseResponses` emits multiple updates per reply: pack power (V/A/kW) plus the
        // 12 V aux reading from 220101, and SOC plus SOH from 220105. Pack temperature is
        // deliberately not emitted — the only source entries in hkmc_Ioniq5.json for it are
        // underscore-disabled (`_Bat_Min_Temp`/`_Bat_Max_Temp`) and collide with the
        // pack-voltage bytes used here, so it can't be cross-checked against a bundled JSON.
        [.power, .packVoltage, .packCurrent, .soc, .soh, .aux12V]
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.hyundaiKiaEgmp, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }

    public func parseResponses(command: String, rawResponse: String) -> [TelemetryUpdate] {
        RustCore.profileReadings(.hyundaiKiaEgmp, command: command, rawResponse: rawResponse)
            .compactMap(\.telemetryUpdate)
    }
}
