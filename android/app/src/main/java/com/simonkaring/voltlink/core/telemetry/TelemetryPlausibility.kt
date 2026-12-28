package com.simonkaring.voltlink.core.telemetry

import com.simonkaring.voltlink.core.obd.TelemetryUpdate
import uniffi.voltlink_core.CommunityMetric as BoundCommunityMetric
import uniffi.voltlink_core.TelemetryCheck
import uniffi.voltlink_core.telemetryIsPlausible

/**
 * Physically plausible bounds per decoded quantity. Several profiles carry unverified
 * community scalings; rejecting out-of-range values here makes a wrong decode show up as
 * missing data instead of garbage on the dashboard. The bounds live in the shared Rust core.
 */
object TelemetryPlausibility {
    fun isPlausible(update: TelemetryUpdate): Boolean = telemetryIsPlausible(check(update))

    private fun check(update: TelemetryUpdate): TelemetryCheck = when (update) {
        is TelemetryUpdate.Speed -> TelemetryCheck.Speed(update.kmh)
        is TelemetryUpdate.Power -> TelemetryCheck.Power(update.voltage, update.current, update.powerKW)
        is TelemetryUpdate.PackVoltage -> TelemetryCheck.PackVoltage(update.volts)
        is TelemetryUpdate.PackCurrent -> TelemetryCheck.PackCurrent(update.amps)
        is TelemetryUpdate.Soc -> TelemetryCheck.Soc(update.percent)
        is TelemetryUpdate.Soh -> TelemetryCheck.Soh(update.percent)
        is TelemetryUpdate.BatteryTemp -> TelemetryCheck.BatteryTemp(update.min, update.max, update.avg)
        is TelemetryUpdate.Aux12V -> TelemetryCheck.Aux12V(update.volts)
        is TelemetryUpdate.MotorStats -> TelemetryCheck.MotorStats(update.rpm, update.torqueNm)
        is TelemetryUpdate.MotorRpm -> TelemetryCheck.MotorRpm(update.rpm)
        is TelemetryUpdate.MotorTorque -> TelemetryCheck.MotorTorque(update.torqueNm)
        is TelemetryUpdate.HvacPower -> TelemetryCheck.HvacPower(update.kw)
        is TelemetryUpdate.ChargingStats -> TelemetryCheck.ChargingStats(update.kwRate)
        is TelemetryUpdate.GenericPid -> TelemetryCheck.GenericPid
        is TelemetryUpdate.FuelLevel -> TelemetryCheck.FuelLevel(update.percent)
        is TelemetryUpdate.ThrottlePosition -> TelemetryCheck.ThrottlePosition(update.percent)
        is TelemetryUpdate.EngineLoad -> TelemetryCheck.EngineLoad(update.percent)
        is TelemetryUpdate.CoolantTemp -> TelemetryCheck.CoolantTemp(update.celsius)
        is TelemetryUpdate.IntakeAirTemp -> TelemetryCheck.IntakeAirTemp(update.celsius)
        is TelemetryUpdate.AmbientAirTemp -> TelemetryCheck.AmbientAirTemp(update.celsius)
        is TelemetryUpdate.Maf -> TelemetryCheck.Maf(update.gramsPerSec)
        is TelemetryUpdate.ManifoldPressure -> TelemetryCheck.ManifoldPressure(update.kPa)
        is TelemetryUpdate.OilTemp -> TelemetryCheck.OilTemp(update.celsius)
        is TelemetryUpdate.TimingAdvance -> TelemetryCheck.TimingAdvance(update.degrees)
        is TelemetryUpdate.BarometricPressure -> TelemetryCheck.BarometricPressure(update.kPa)
        is TelemetryUpdate.VehicleRange -> TelemetryCheck.VehicleRange(update.km)
        is TelemetryUpdate.CommunityMetric ->
            TelemetryCheck.CommunityMetric(communityMetric(update.metric), update.value)
    }

    private fun communityMetric(metric: TelemetryMetric): BoundCommunityMetric = when (metric) {
        TelemetryMetric.FRONT_LEFT_WHEEL_SPEED -> BoundCommunityMetric.FRONT_LEFT_WHEEL_SPEED
        TelemetryMetric.FRONT_RIGHT_WHEEL_SPEED -> BoundCommunityMetric.FRONT_RIGHT_WHEEL_SPEED
        TelemetryMetric.REAR_LEFT_WHEEL_SPEED -> BoundCommunityMetric.REAR_LEFT_WHEEL_SPEED
        TelemetryMetric.REAR_RIGHT_WHEEL_SPEED -> BoundCommunityMetric.REAR_RIGHT_WHEEL_SPEED
        TelemetryMetric.LONGITUDINAL_ACCELERATION -> BoundCommunityMetric.LONGITUDINAL_ACCELERATION
        TelemetryMetric.LATERAL_ACCELERATION -> BoundCommunityMetric.LATERAL_ACCELERATION
        TelemetryMetric.YAW_RATE -> BoundCommunityMetric.YAW_RATE
        TelemetryMetric.STEERING_ANGLE -> BoundCommunityMetric.STEERING_ANGLE
        TelemetryMetric.BRAKE_CYLINDER_PRESSURE -> BoundCommunityMetric.BRAKE_CYLINDER_PRESSURE
        TelemetryMetric.VACUUM_BRAKE_PRESSURE -> BoundCommunityMetric.VACUUM_BRAKE_PRESSURE
        TelemetryMetric.AUX_12V_HIGH_DEFINITION -> BoundCommunityMetric.AUX12_V_HIGH_DEFINITION
        TelemetryMetric.CONVERTER_REQUESTED_VOLTAGE -> BoundCommunityMetric.CONVERTER_REQUESTED_VOLTAGE
        TelemetryMetric.SERVICE_DISTANCE -> BoundCommunityMetric.SERVICE_DISTANCE
        TelemetryMetric.DRIVE_UNIT_TEMP -> BoundCommunityMetric.DRIVE_UNIT_TEMP
        TelemetryMetric.MOTOR_TEMP -> BoundCommunityMetric.MOTOR_TEMP
        else -> BoundCommunityMetric.OTHER
    }
}
