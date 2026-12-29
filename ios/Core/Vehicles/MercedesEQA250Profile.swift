import Foundation

public struct MercedesEQA250Profile: VehicleProfile {
    public let vehicleName = "Mercedes-Benz EQA 250 (2021)"
    public let isElectricVehicle = true
    public let batteryUsableCapacityKWh: Double = 66.5
    public let grossCapacityKWh: Double = 69.7
    /// WLTP-rated full-charge range, conservative rounding.
    public let estimatedFullRangeKm: Double? = 426.0
    public let retainUnverifiedPollingCommands: Bool = true

    public var initializationCommands: [String] {
        [
            "AT Z",  // Reset ELM327
            "AT E0",  // Echo Off
            "AT L0",  // Linefeed Off
            "AT S1",  // Spaces On (required by the space-delimited ISO-TP token parser)
            "AT H1",  // Headers On (for CAN ID recognition)
            "AT CAF 1",  // CAN Auto Formatting
            "AT SP 7",  // Force ISO 15765-4 CAN (29-bit ID, 500 kbps)
            "AT CP 18",  // 29-bit CAN Priority
            "AT ST FF",  // ELM response timeout ~1.02s
            "ATCRA 18DAF159",  // CAN Receive filter for BMS
            "AT SH 18DA59F1",  // Physical addressing: tester (F1) -> BMS ECU (0x59)
            "AT FCSH 18DA59F1",
            "AT FCSD 300000",
            "AT FCSM 1",
        ]
    }

    public var pollingCommands: [String] {
        [
            "ATCRA 18DAF159",
            "AT SH 18DA59F1",
            "22010A",  // BMS pack voltage (0.1V resolution)
            "220210",  // Raw capture only; DID meaning/scaling unverified
        ]
    }

    public var supportedMetrics: Set<TelemetryMetric> {
        [.packVoltage]
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.mercedesEqa250, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
