package com.simonkaring.voltlink.core.vehicles

import com.simonkaring.voltlink.core.obd.DiagnosticModule
import com.simonkaring.voltlink.core.obd.TelemetryUpdate
import uniffi.voltlink_core.VehicleProfileKind
import com.simonkaring.voltlink.core.telemetry.TelemetryMetric

/** A vehicle-specific OBD/UDS definition set. Port of the iOS `VehicleProfile` protocol. */
interface VehicleProfile {
    val vehicleName: String
    val isElectricVehicle: Boolean
    val batteryUsableCapacityKWh: Double
    val initializationCommands: List<String>
    val pollingCommands: List<String>
    val supportedMetrics: Set<TelemetryMetric>

    /** Manufacturer full-charge range (WLTP) used as a conservative estimate basis. */
    val estimatedFullRangeKm: Double?
        get() = null

    /** Whether unverified polling commands are retained for raw capture. */
    val retainUnverifiedPollingCommands: Boolean
        get() = false

    /** Modules whose UDS `19 02` fault memory is read after the Mode 03/07 scan. */
    val diagnosticModules: List<DiagnosticModule>
        get() = emptyList()

    fun parseResponse(command: String, rawResponse: String): TelemetryUpdate?

    /** Like [parseResponse], but a single reply may carry several published signals. */
    fun parseResponses(command: String, rawResponse: String): List<TelemetryUpdate> =
        parseResponse(command, rawResponse)?.let { listOf(it) } ?: emptyList()
}

/** Standard SAE J1979 Mode 01 profile, also the fallback for EVs without a specific profile. */
open class GenericObd2Profile(
    override val vehicleName: String = "Generic SAE J1979 OBD-II",
    override val isElectricVehicle: Boolean = false,
) : VehicleProfile {
    override val batteryUsableCapacityKWh = 0.0

    override val initializationCommands = listOf(
        "AT Z",
        "AT E0",
        "AT L0",
        "AT S1", // Spaces On — required by the space-delimited ISO-TP token parser.
        "AT SP 0", // Auto-detect protocol.
    )

    override val pollingCommands = listOf(
        "010D", // Vehicle speed
        "010C", // Engine RPM
        "0105", // Engine coolant temperature
        "0142", // Control module voltage (12 V)
        "0104", // Calculated engine load
        "010F", // Intake air temperature
        "0111", // Throttle position
        "012F", // Fuel level
        "015B", // Hybrid/EV battery pack remaining life (SAE J1979 EV SoC)
        "0146", // Ambient air temperature
        "0110", // Mass air flow
        "010B", // Intake manifold absolute pressure
        "015C", // Engine oil temperature
        "010E", // Timing advance
        "0133", // Barometric pressure
    )

    override val supportedMetrics = setOf(
        TelemetryMetric.SPEED, TelemetryMetric.MOTOR_RPM, TelemetryMetric.AUX_12V,
        TelemetryMetric.ENGINE_LOAD, TelemetryMetric.COOLANT_TEMP, TelemetryMetric.INTAKE_AIR_TEMP,
        TelemetryMetric.THROTTLE_POSITION, TelemetryMetric.FUEL_LEVEL, TelemetryMetric.SOC,
        TelemetryMetric.AMBIENT_AIR_TEMP, TelemetryMetric.MAF, TelemetryMetric.MANIFOLD_PRESSURE,
        TelemetryMetric.OIL_TEMP, TelemetryMetric.TIMING_ADVANCE, TelemetryMetric.BAROMETRIC_PRESSURE,
    )

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.GENERIC_OBD2, command, rawResponse)
}

/** Generic EV fallback: same SAE J1979 decoding, flagged electric for range/consumption UI. */
class GenericEvProfile : GenericObd2Profile(
    vehicleName = "Generic EV (SAE J1979)",
    isElectricVehicle = true,
)

/** Mercedes-Benz EQA 250 (2021), UDS Service 0x22 on the BMS ECU at 0x59. */
class MercedesEqa250Profile : VehicleProfile {
    override val vehicleName = "Mercedes-Benz EQA 250 (2021)"
    override val isElectricVehicle = true
    override val batteryUsableCapacityKWh = 66.5
    override val estimatedFullRangeKm = 426.0
    override val retainUnverifiedPollingCommands = true

    override val initializationCommands = listOf(
        "AT Z", // Reset ELM327
        "AT E0", // Echo off
        "AT L0", // Linefeed off
        "AT S1", // Spaces on
        "AT H1", // Headers on (CAN ID recognition)
        "AT CAF 1", // CAN auto formatting
        "AT SP 7", // ISO 15765-4 CAN, 29-bit, 500 kbps
        "AT CP 18", // 29-bit CAN priority
        "AT ST FF", // ELM response timeout ~1.02 s
        "ATCRA 18DAF159", // Receive filter for the BMS
        "AT SH 18DA59F1", // Physical addressing: tester (F1) -> BMS (0x59)
        "AT FCSH 18DA59F1",
        "AT FCSD 300000",
        "AT FCSM 1",
    )

    override val pollingCommands = listOf(
        "ATCRA 18DAF159",
        "AT SH 18DA59F1",
        "22010A", // BMS pack voltage, 0.1 V resolution
        "220210", // Raw capture only; DID meaning/scaling unverified
    )

    override val supportedMetrics = setOf(TelemetryMetric.PACK_VOLTAGE)

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.MERCEDES_EQA250, command, rawResponse)
}

/**
 * EQA 250 via the OBDb community signal set (11-bit requests on the 7E2/7E5/624 ECUs).
 * Adaptation of `OBDb/Mercedes-Benz-EQA` (CC BY-SA 4.0); see the iOS profile for provenance.
 */
class MercedesEqaObdbProfile : VehicleProfile {
    override val vehicleName = "Mercedes-Benz EQA 250 (OBDb community)"
    override val isElectricVehicle = true
    override val batteryUsableCapacityKWh = 66.5
    override val estimatedFullRangeKm = 426.0

    override val initializationCommands = listOf(
        "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT CAF 1",
        "AT SP 6", "AT ST FF", "AT CFC 1", "AT FCSM 0",
        "AT CRA 7ED", "AT SH 7E5",
    )

    /** The three modules the community signalset addresses, read with UDS `19 02`. */
    override val diagnosticModules = listOf(
        DiagnosticModule(name = "High-voltage battery", requestHeader = "7E5", responseHeader = "7ED"),
        DiagnosticModule(name = "Chassis / vehicle dynamics", requestHeader = "7E2", responseHeader = "7EA"),
        DiagnosticModule(name = "Drive unit", requestHeader = "624", responseHeader = "5A4"),
    )

    override val pollingCommands = listOf(
        // Wheel speed first, so pack-current charging inference has a stationary reading.
        "AT CRA 7EA", "AT SH 7E2", "222001", "222002",
        "AT CRA 7ED", "AT SH 7E5", "226050", "226075", "226053", "222005", "222526", "226502", "226071", "226504",
        "222525", // Drive-unit temperature (EQB community definition)
        "AT CRA 5A4", "AT SH 624", "220201",
        "220200", "220205", "220207", // Machine temperatures, rpm and torque (EQB definitions)
    )

    override val supportedMetrics = setOf(
        TelemetryMetric.SOC, TelemetryMetric.PACK_VOLTAGE, TelemetryMetric.PACK_CURRENT,
        TelemetryMetric.POWER, TelemetryMetric.SPEED, TelemetryMetric.AUX_12V,
        TelemetryMetric.COOLANT_TEMP, TelemetryMetric.VEHICLE_RANGE,
        TelemetryMetric.MOTOR_RPM, TelemetryMetric.MOTOR_TORQUE,
    ) + TelemetryMetric.EQA_COMMUNITY_METRICS

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.MERCEDES_EQA_OBDB, command, rawResponse)

    override fun parseResponses(command: String, rawResponse: String): List<TelemetryUpdate> =
        ProfileDecoding.parseResponses(VehicleProfileKind.MERCEDES_EQA_OBDB, command, rawResponse)
}

/** Volkswagen Group MEB platform (ID.3/ID.4/ID.5/ID.7/ID.Buzz, Enyaq, Born, Q4 e-tron). */
class VolkswagenMebProfile : VehicleProfile {
    override val vehicleName = "Volkswagen MEB (ID.3 / ID.4 / ID.Buzz)"
    override val isElectricVehicle = true
    override val batteryUsableCapacityKWh = 77.0
    override val estimatedFullRangeKm = 400.0

    override val initializationCommands = listOf(
        "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT SP 7", "AT BI",
        "AT SH FC007B", "AT CP 17", "AT CAF 0", "AT CF 17FE7", "AT CRA 17FE007B",
    )

    override val pollingCommands = listOf(
        "03221E3D55555555", // HV current
        "03221E3B55555555", // HV voltage
        "0322028C55555555", // Display SoC
        "0322744855555555", // Charging status
    )

    // No polled DID reports pack temperature, so .batteryTemp is not advertised.
    override val supportedMetrics = setOf(
        TelemetryMetric.POWER, TelemetryMetric.SOC, TelemetryMetric.PACK_VOLTAGE, TelemetryMetric.PACK_CURRENT,
    )

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.VOLKSWAGEN_MEB, command, rawResponse)
}

/**
 * Community OBD profile for Nissan Leaf ZE1 (62 kWh, 2019+).
 *
 * Poll PIDs and byte offsets are transcribed from the MIT-licensed Open Vehicle Monitoring
 * System 3 `vehicle_nissanleaf` component (github.com/openvehicles/
 * Open-Vehicle-Monitoring-System-3). OVMS reads pack voltage/current by passively sniffing the
 * broadcast CAN frame 0x1DB, which a request/response poll loop can't do, so only the two BMS
 * `OBDIIGROUP` request/response PIDs (SOC, SOH) are exposed here. Validate against the
 * connected vehicle before treating this as a dealer-grade diagnostic profile.
 */
class NissanLeafZe1Profile : VehicleProfile {
    override val vehicleName = "Nissan Leaf 62 kWh (OVMS)"
    override val isElectricVehicle = true
    override val batteryUsableCapacityKWh = 56.0

    /** WLTP-rated full-charge range for the 62 kWh pack, conservative rounding. */
    override val estimatedFullRangeKm = 385.0

    override val initializationCommands = listOf(
        "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT SP 5", "AT SH 79B", "AT CRA 7BB",
    )

    override val pollingCommands = listOf("2101", "2161")

    override val supportedMetrics = setOf(TelemetryMetric.SOC, TelemetryMetric.SOH)

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.NISSAN_LEAF_ZE1, command, rawResponse)
}

/**
 * Community OBD profile for 2022–2024 Hyundai IONIQ 5 and Kia EV6.
 *
 * Commands and byte formulas come from iternio/ev-obd-pids (Apache-2.0), hkmc/Ioniq5.json.
 * Validate against the connected vehicle before treating this as a dealer-grade diagnostic
 * profile.
 */
class HyundaiKiaEgmpProfile : VehicleProfile {
    override val vehicleName = "Hyundai/Kia E-GMP (IONIQ 5 / EV6)"
    override val isElectricVehicle = true
    override val batteryUsableCapacityKWh = 77.4

    /** Conservative WLTP range across IONIQ 5 / EV6 trims. */
    override val estimatedFullRangeKm = 460.0

    override val initializationCommands = listOf(
        "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT ST FF", "AT SP 6",
    )

    override val pollingCommands = listOf("ATCRA7EC", "220101", "220105")

    override val supportedMetrics = setOf(
        // Secondary updates come from the same replies: pack power (V/A/kW) plus the 12 V aux
        // reading from 220101, and SOC plus SOH from 220105. Pack temperature is deliberately
        // not advertised — the only source entries in hkmc_Ioniq5.json for it are
        // underscore-disabled and collide with the pack-voltage bytes used here.
        TelemetryMetric.POWER, TelemetryMetric.PACK_VOLTAGE, TelemetryMetric.PACK_CURRENT,
        TelemetryMetric.SOC, TelemetryMetric.SOH, TelemetryMetric.AUX_12V,
    )

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.HYUNDAI_KIA_EGMP, command, rawResponse)

    override fun parseResponses(command: String, rawResponse: String): List<TelemetryUpdate> =
        ProfileDecoding.parseResponses(VehicleProfileKind.HYUNDAI_KIA_EGMP, command, rawResponse)
}
