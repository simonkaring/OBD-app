package com.simonkaring.voltlink.core.demo

import com.simonkaring.voltlink.core.telemetry.ChargePowerSource
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.voltlink_core.DemoScenarioKind
import uniffi.voltlink_core.DemoSimulationState
import uniffi.voltlink_core.demoSimulateStep

enum class DemoScenario(val label: String) {
    CITY_DRIVING("City Drive (Regen & Stop-and-Go)"),
    HIGHWAY_CRUISING("Highway Fast Cruise (120 km/h)"),
    DC_FAST_CHARGING("DC Fast Charging (100 kW Tapering)"),
    FAULT_INJECTION("Diagnostic Fault Injection"),
    ;

    internal val kind: DemoScenarioKind
        get() = when (this) {
            CITY_DRIVING -> DemoScenarioKind.CITY_DRIVING
            HIGHWAY_CRUISING -> DemoScenarioKind.HIGHWAY_CRUISING
            DC_FAST_CHARGING -> DemoScenarioKind.DC_FAST_CHARGING
            FAULT_INJECTION -> DemoScenarioKind.FAULT_INJECTION
        }
}

/**
 * Physics-ish driving simulation behind Demo Mode. Port of the iOS
 * `MockDrivingSimulation`: a 5 Hz tick produces a full telemetry snapshot, and manual
 * speed/throttle/regen overrides are honoured by the city cycle. The tick math lives in
 * the shared Rust core; the coroutine timer and flows stay here.
 */
class MockDrivingSimulation(private val scope: CoroutineScope) {
    private val _scenario = MutableStateFlow(DemoScenario.CITY_DRIVING)
    var scenario: DemoScenario
        get() = _scenario.value
        set(value) {
            _scenario.value = value
            if (value == DemoScenario.FAULT_INJECTION) _injectedFaultCode.value = "P0A80"
        }

    var userSpeedOverride: Double? = null
    var userThrottleOverride: Double? = null
    var userRegenOverride: Double? = null

    private val _injectedFaultCode = MutableStateFlow<String?>(null)
    val injectedFaultCode: StateFlow<String?> = _injectedFaultCode.asStateFlow()

    private val _telemetry = MutableStateFlow(
        TelemetrySnapshot(
            stateOfChargePct = 78.5,
            stateOfHealthPct = 98.2,
            voltageV = 368.4,
            aux12VVolts = 13.8,
            batteryTempC = 26.5,
            fuelLevelPct = 62.0,
            coolantTempC = 88.0,
            intakeAirTempC = 24.0,
        ),
    )
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private var job: Job? = null
    private var simulationStep = 0.0

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Default) {
            while (isActive) {
                stepSimulation()
                delay(200)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun clearInjectedFault() {
        _injectedFaultCode.value = null
        if (scenario == DemoScenario.FAULT_INJECTION) scenario = DemoScenario.CITY_DRIVING
    }

    private fun stepSimulation() {
        simulationStep += 0.2
        val current = _telemetry.value
        val now = Instant.now()
        val result = demoSimulateStep(
            state = DemoSimulationState(
                speedKmh = current.speedKmH,
                powerKw = current.powerKW,
                currentA = current.currentA,
                voltageV = current.voltageV,
                stateOfChargePct = current.stateOfChargePct,
                motorRpm = current.motorRpm,
                motorTorqueNm = current.motorTorqueNm,
                batteryTempC = current.batteryTempC,
                fuelLevelPct = current.fuelLevelPct,
                coolantTempC = current.coolantTempC,
                intakeAirTempC = current.intakeAirTempC,
                throttlePositionPct = current.throttlePositionPct,
                engineLoadPct = current.engineLoadPct,
                isCharging = current.isCharging,
                chargePowerKw = current.chargePowerKW,
                vehicleRangeKm = current.vehicleRangeKm ?: 0.0,
            ),
            scenario = scenario.kind,
            simulationStep = simulationStep,
            speedOverride = userSpeedOverride,
            throttleOverride = userThrottleOverride,
            regenOverride = userRegenOverride,
        )
        if (scenario == DemoScenario.FAULT_INJECTION) _injectedFaultCode.value = "P0A80"

        val charging = scenario == DemoScenario.DC_FAST_CHARGING
        _telemetry.value = current.copy(
            timestamp = now,
            speedKmH = result.speedKmh,
            powerKW = result.powerKw,
            currentA = result.currentA,
            voltageV = result.voltageV,
            stateOfChargePct = result.stateOfChargePct,
            motorRpm = result.motorRpm,
            motorTorqueNm = result.motorTorqueNm,
            batteryTempC = result.batteryTempC,
            fuelLevelPct = result.fuelLevelPct,
            coolantTempC = result.coolantTempC,
            intakeAirTempC = result.intakeAirTempC,
            throttlePositionPct = result.throttlePositionPct,
            engineLoadPct = result.engineLoadPct,
            isCharging = result.isCharging,
            chargePowerKW = result.chargePowerKw,
            vehicleRangeKm = result.vehicleRangeKm,
            chargePowerSource = if (charging) ChargePowerSource.MEASURED else current.chargePowerSource,
            chargePowerUpdatedAt = if (charging) now else current.chargePowerUpdatedAt,
            speedUpdatedAt = now,
            powerUpdatedAt = now,
            voltageUpdatedAt = now,
            currentUpdatedAt = now,
            vehicleRangeUpdatedAt = now,
            sohUpdatedAt = now,
            batteryTempUpdatedAt = now,
            coolantTempUpdatedAt = now,
            intakeAirTempUpdatedAt = now,
        )
    }
}
