import Foundation

/// Community OBD profile for Volkswagen Group MEB platform vehicles:
/// - Volkswagen ID.3, ID.4, ID.5, ID.7, ID.Buzz
/// - Škoda Enyaq iV
/// - Cupra Born, Cupra Tavascan
/// - Audi Q4 e-tron
///
/// Formulas and initialization sequence derived from `iternio/ev-obd-pids` (volkswagen/MEB.json).
public struct VolkswagenMEBProfile: VehicleProfile {
    public let vehicleName = "Volkswagen MEB (ID.3 / ID.4 / ID.Buzz)"
    public let isElectricVehicle = true
    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.volkswagenMeb) }
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }
    public var estimatedFullRangeKm: Double? { configuration.estimatedFullRangeKm }
    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.volkswagenMeb, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
