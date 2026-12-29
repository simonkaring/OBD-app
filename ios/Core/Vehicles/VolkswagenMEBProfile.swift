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
    public let batteryUsableCapacityKWh: Double = 77.0
    /// Conservative WLTP range across the MEB lineup (ID.Buzz is the low end; ID.4/ID.7 go higher).
    public let estimatedFullRangeKm: Double? = 400.0

    public var initializationCommands: [String] {
        [
            "AT Z",
            "AT E0",
            "AT L0",
            "AT S1",
            "AT H1",
            "AT SP 7",
            "AT BI",
            "AT SH FC007B",
            "AT CP 17",
            "AT CAF 0",
            "AT CF 17FE7",
            "AT CRA 17FE007B",
        ]
    }

    public var pollingCommands: [String] {
        [
            "03221E3D55555555",  // HV Current
            "03221E3B55555555",  // HV Voltage
            "0322028C55555555",  // Display SOC
            "0322744855555555",  // Charging status
        ]
    }

    public var supportedMetrics: Set<TelemetryMetric> {
        // No DID in `pollingCommands` reports pack temperature, so `.batteryTemp` is
        // deliberately not advertised.
        [.power, .soc, .packVoltage, .packCurrent]
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.volkswagenMeb, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
