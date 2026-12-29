package com.simonkaring.voltlink.core.vehicles

import com.simonkaring.voltlink.core.obd.TelemetryUpdate
import com.simonkaring.voltlink.core.telemetry.TelemetryMetric
import uniffi.voltlink_core.ProfileReading
import uniffi.voltlink_core.VehicleProfileKind
import uniffi.voltlink_core.profileParseResponse
import uniffi.voltlink_core.profileParseResponses

/** Kotlin face of the shared Rust vehicle-profile decoders. */
object ProfileDecoding {
    fun parseResponse(
        kind: VehicleProfileKind,
        command: String,
        rawResponse: String,
    ): TelemetryUpdate? = profileParseResponse(kind, command, rawResponse)?.toTelemetryUpdate()

    fun parseResponses(
        kind: VehicleProfileKind,
        command: String,
        rawResponse: String,
    ): List<TelemetryUpdate> =
        profileParseResponses(kind, command, rawResponse).mapNotNull { it.toTelemetryUpdate() }

    private fun ProfileReading.toTelemetryUpdate(): TelemetryUpdate? = when (this) {
        is ProfileReading.Speed -> TelemetryUpdate.Speed(kmh)
        is ProfileReading.Power -> TelemetryUpdate.Power(voltage, current, powerKw)
        is ProfileReading.PackVoltage -> TelemetryUpdate.PackVoltage(volts)
        is ProfileReading.PackCurrent -> TelemetryUpdate.PackCurrent(amps)
        is ProfileReading.Soc -> TelemetryUpdate.Soc(percent)
        is ProfileReading.Soh -> TelemetryUpdate.Soh(percent)
        is ProfileReading.Aux12V -> TelemetryUpdate.Aux12V(volts)
        is ProfileReading.MotorStats -> TelemetryUpdate.MotorStats(rpm, torque)
        is ProfileReading.MotorRpm -> TelemetryUpdate.MotorRpm(rpm)
        is ProfileReading.MotorTorque -> TelemetryUpdate.MotorTorque(torque)
        is ProfileReading.ChargingStats -> TelemetryUpdate.ChargingStats(kwRate, acOrDc)
        is ProfileReading.FuelLevel -> TelemetryUpdate.FuelLevel(percent)
        is ProfileReading.ThrottlePosition -> TelemetryUpdate.ThrottlePosition(percent)
        is ProfileReading.EngineLoad -> TelemetryUpdate.EngineLoad(percent)
        is ProfileReading.CoolantTemp -> TelemetryUpdate.CoolantTemp(celsius)
        is ProfileReading.IntakeAirTemp -> TelemetryUpdate.IntakeAirTemp(celsius)
        is ProfileReading.AmbientAirTemp -> TelemetryUpdate.AmbientAirTemp(celsius)
        is ProfileReading.Maf -> TelemetryUpdate.Maf(gramsPerSec)
        is ProfileReading.ManifoldPressure -> TelemetryUpdate.ManifoldPressure(kpa)
        is ProfileReading.OilTemp -> TelemetryUpdate.OilTemp(celsius)
        is ProfileReading.TimingAdvance -> TelemetryUpdate.TimingAdvance(degrees)
        is ProfileReading.BarometricPressure -> TelemetryUpdate.BarometricPressure(kpa)
        is ProfileReading.VehicleRange -> TelemetryUpdate.VehicleRange(km)
        is ProfileReading.CommunityMetric ->
            communityMetric(metric)?.let { TelemetryUpdate.CommunityMetric(it, value) }
    }

    /** Metrics published only by the EQA OBDb community signal set. */
    private fun communityMetric(name: String): TelemetryMetric? = when (name) {
        "front_left_wheel_speed" -> TelemetryMetric.FRONT_LEFT_WHEEL_SPEED
        "front_right_wheel_speed" -> TelemetryMetric.FRONT_RIGHT_WHEEL_SPEED
        "rear_left_wheel_speed" -> TelemetryMetric.REAR_LEFT_WHEEL_SPEED
        "rear_right_wheel_speed" -> TelemetryMetric.REAR_RIGHT_WHEEL_SPEED
        "longitudinal_acceleration" -> TelemetryMetric.LONGITUDINAL_ACCELERATION
        "lateral_acceleration" -> TelemetryMetric.LATERAL_ACCELERATION
        "yaw_rate" -> TelemetryMetric.YAW_RATE
        "steering_angle" -> TelemetryMetric.STEERING_ANGLE
        "brake_cylinder_pressure" -> TelemetryMetric.BRAKE_CYLINDER_PRESSURE
        "vacuum_brake_pressure" -> TelemetryMetric.VACUUM_BRAKE_PRESSURE
        "aux_12v_high_definition" -> TelemetryMetric.AUX_12V_HIGH_DEFINITION
        "converter_requested_voltage" -> TelemetryMetric.CONVERTER_REQUESTED_VOLTAGE
        "service_distance" -> TelemetryMetric.SERVICE_DISTANCE
        "drive_unit_temp" -> TelemetryMetric.DRIVE_UNIT_TEMP
        "motor_temp" -> TelemetryMetric.MOTOR_TEMP
        else -> null
    }
}
