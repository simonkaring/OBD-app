import Foundation

/// Generic SAE J1979 Mode 01 profile — the fallback used both for plain ICE/hybrid vehicles
/// (`GenericOBD2Profile`) and as the EV fallback (`GenericEVProfile`, a thin wrapper around
/// this same implementation) when no vehicle-specific profile is available. The PID set and
/// decode math are identical for both; only the catalog name and `isElectricVehicle` flag differ.
public struct GenericOBD2Profile: VehicleProfile {
    public let vehicleName: String
    public let isElectricVehicle: Bool
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }

    public init() {
        self.vehicleName = "Generic SAE J1979 OBD-II"
        self.isElectricVehicle = false
    }

    init(vehicleName: String, isElectricVehicle: Bool) {
        self.vehicleName = vehicleName
        self.isElectricVehicle = isElectricVehicle
    }

    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.genericObd2) }
    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.genericObd2, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
