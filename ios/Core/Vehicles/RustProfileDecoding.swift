import Foundation

/// Maps a Rust `ProfileReading` onto the app's `TelemetryUpdate` cases.
extension ProfileReading {
    var telemetryUpdate: TelemetryUpdate? {
        switch self {
        case let .speed(kmh):
            return .speed(kmh)
        case let .power(voltage, current, powerKw):
            return .power(voltage: voltage, current: current, powerKW: powerKw)
        case let .packVoltage(volts):
            return .packVoltage(volts)
        case let .packCurrent(amps):
            return .packCurrent(amps)
        case let .soc(percent):
            return .soc(percent)
        case let .soh(percent):
            return .soh(percent)
        case let .aux12V(volts):
            return .aux12V(volts)
        case let .motorStats(rpm, torque):
            return .motorStats(rpm: rpm, torque: torque)
        case let .motorRpm(rpm):
            return .motorRpm(rpm)
        case let .motorTorque(torque):
            return .motorTorque(torque)
        case let .chargingStats(kwRate, acOrDc):
            return .chargingStats(kwRate: kwRate, acOrDc: acOrDc)
        case let .fuelLevel(percent):
            return .fuelLevel(percent)
        case let .throttlePosition(percent):
            return .throttlePosition(percent)
        case let .engineLoad(percent):
            return .engineLoad(percent)
        case let .coolantTemp(celsius):
            return .coolantTemp(celsius)
        case let .intakeAirTemp(celsius):
            return .intakeAirTemp(celsius)
        case let .ambientAirTemp(celsius):
            return .ambientAirTemp(celsius)
        case let .maf(gramsPerSec):
            return .maf(gramsPerSec)
        case let .manifoldPressure(kpa):
            return .manifoldPressure(kpa)
        case let .oilTemp(celsius):
            return .oilTemp(celsius)
        case let .timingAdvance(degrees):
            return .timingAdvance(degrees)
        case let .barometricPressure(kpa):
            return .barometricPressure(kpa)
        case let .vehicleRange(km):
            return .vehicleRange(km)
        case let .communityMetric(metric, value):
            guard let metric = Self.communityMetric(metric) else { return nil }
            return .communityMetric(metric, value)
        }
    }

    /// Fixture and Rust names for the EQA OBDb community signals.
    private static func communityMetric(_ name: String) -> TelemetryMetric? {
        switch name {
        case "front_left_wheel_speed": return .frontLeftWheelSpeed
        case "front_right_wheel_speed": return .frontRightWheelSpeed
        case "rear_left_wheel_speed": return .rearLeftWheelSpeed
        case "rear_right_wheel_speed": return .rearRightWheelSpeed
        case "longitudinal_acceleration": return .longitudinalAcceleration
        case "lateral_acceleration": return .lateralAcceleration
        case "yaw_rate": return .yawRate
        case "steering_angle": return .steeringAngle
        case "brake_cylinder_pressure": return .brakeCylinderPressure
        case "vacuum_brake_pressure": return .vacuumBrakePressure
        case "aux_12v_high_definition": return .aux12VHighDefinition
        case "converter_requested_voltage": return .converterRequestedVoltage
        case "service_distance": return .serviceDistance
        case "drive_unit_temp": return .driveUnitTemp
        case "motor_temp": return .motorTemp
        default: return nil
        }
    }
}
