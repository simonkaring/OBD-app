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
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.GENERIC_OBD2)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val initializationCommands get() = config.initializationCommands
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.GENERIC_OBD2)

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
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.MERCEDES_EQA250)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val estimatedFullRangeKm get() = config.estimatedFullRangeKm
    override val retainUnverifiedPollingCommands get() = config.retainUnverifiedPollingCommands
    override val initializationCommands get() = config.initializationCommands
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.MERCEDES_EQA250)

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
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.MERCEDES_EQA_OBDB)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val estimatedFullRangeKm get() = config.estimatedFullRangeKm
    override val initializationCommands get() = config.initializationCommands
    override val diagnosticModules get() = BuiltInProfileConfiguration.diagnosticModules(VehicleProfileKind.MERCEDES_EQA_OBDB)
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.MERCEDES_EQA_OBDB)

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.MERCEDES_EQA_OBDB, command, rawResponse)

    override fun parseResponses(command: String, rawResponse: String): List<TelemetryUpdate> =
        ProfileDecoding.parseResponses(VehicleProfileKind.MERCEDES_EQA_OBDB, command, rawResponse)
}

/** Volkswagen Group MEB platform (ID.3/ID.4/ID.5/ID.7/ID.Buzz, Enyaq, Born, Q4 e-tron). */
class VolkswagenMebProfile : VehicleProfile {
    override val vehicleName = "Volkswagen MEB (ID.3 / ID.4 / ID.Buzz)"
    override val isElectricVehicle = true
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.VOLKSWAGEN_MEB)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val estimatedFullRangeKm get() = config.estimatedFullRangeKm
    override val initializationCommands get() = config.initializationCommands
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.VOLKSWAGEN_MEB)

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
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.NISSAN_LEAF_ZE1)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val estimatedFullRangeKm get() = config.estimatedFullRangeKm
    override val initializationCommands get() = config.initializationCommands
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.NISSAN_LEAF_ZE1)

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
    private val config get() = BuiltInProfileConfiguration.get(VehicleProfileKind.HYUNDAI_KIA_EGMP)
    override val batteryUsableCapacityKWh get() = config.batteryUsableCapacityKwh
    override val estimatedFullRangeKm get() = config.estimatedFullRangeKm
    override val initializationCommands get() = config.initializationCommands
    override val pollingCommands get() = config.pollingCommands
    override val supportedMetrics get() = BuiltInProfileConfiguration.supported(VehicleProfileKind.HYUNDAI_KIA_EGMP)

    override fun parseResponse(command: String, rawResponse: String): TelemetryUpdate? =
        ProfileDecoding.parseResponse(VehicleProfileKind.HYUNDAI_KIA_EGMP, command, rawResponse)

    override fun parseResponses(command: String, rawResponse: String): List<TelemetryUpdate> =
        ProfileDecoding.parseResponses(VehicleProfileKind.HYUNDAI_KIA_EGMP, command, rawResponse)
}
