import Foundation

/// Community OBD profile for Nissan Leaf ZE1 (62 kWh, 2019+).
/// Poll PIDs and byte offsets are transcribed from the MIT-licensed
/// Open Vehicle Monitoring System 3 `vehicle_nissanleaf` component
/// (github.com/openvehicles/Open-Vehicle-Monitoring-System-3).
///
/// OVMS reads pack voltage/current by passively sniffing broadcast CAN
/// frame 0x1DB, which this app's request/response poll loop can't do —
/// only the two BMS "OBDIIGROUP" request/response PIDs (SOC, SOH) are
/// exposed here. Validate against the connected vehicle before treating
/// this as a dealer-grade diagnostic profile.
public struct NissanLeafZE1Profile: VehicleProfile {
    public let vehicleName = "Nissan Leaf (62 kWh, ZE1)"
    public let isElectricVehicle = true
    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.nissanLeafZe1) }
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }
    public var estimatedFullRangeKm: Double? { configuration.estimatedFullRangeKm }
    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.nissanLeafZe1, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
