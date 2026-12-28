import Foundation

/// Physically plausible bounds per decoded quantity. Several vehicle profiles carry
/// unverified community scaling factors; rejecting out-of-range values here means a
/// wrong decode shows up as *missing* data on the dashboard rather than as garbage.
/// The bounds live in the shared Rust core.
public enum TelemetryPlausibility {
    public static func isPlausible(_ update: TelemetryUpdate) -> Bool {
        RustCore.plausible(check(update))
    }

    private static func check(_ update: TelemetryUpdate) -> TelemetryCheck {
        switch update {
        case .speed(let value): return .speed(value: value)
        case .power(let voltage, let current, let powerKW):
            return .power(voltage: voltage, current: current, powerKw: powerKW)
        case .packVoltage(let value): return .packVoltage(value: value)
        case .packCurrent(let value): return .packCurrent(value: value)
        case .soc(let value): return .soc(value: value)
        case .soh(let value): return .soh(value: value)
        case .batteryTemp(let min, let max, let avg):
            return .batteryTemp(min: min, max: max, avg: avg)
        case .aux12V(let value): return .aux12V(value: value)
        case .motorStats(let rpm, let torque):
            return .motorStats(rpm: rpm, torque: torque)
        case .motorRpm(let value): return .motorRpm(value: value)
        case .motorTorque(let value): return .motorTorque(value: value)
        case .hvacPower(let value): return .hvacPower(value: value)
        case .chargingStats(let kwRate, _):
            return .chargingStats(kwRate: kwRate)
        case .genericPid: return .genericPid
        case .fuelLevel(let value): return .fuelLevel(value: value)
        case .throttlePosition(let value): return .throttlePosition(value: value)
        case .engineLoad(let value): return .engineLoad(value: value)
        case .coolantTemp(let value): return .coolantTemp(value: value)
        case .intakeAirTemp(let value): return .intakeAirTemp(value: value)
        case .ambientAirTemp(let value): return .ambientAirTemp(value: value)
        case .maf(let value): return .maf(value: value)
        case .manifoldPressure(let value): return .manifoldPressure(value: value)
        case .oilTemp(let value): return .oilTemp(value: value)
        case .timingAdvance(let value): return .timingAdvance(value: value)
        case .barometricPressure(let value): return .barometricPressure(value: value)
        case .vehicleRange(let value): return .vehicleRange(value: value)
        case .communityMetric(let metric, let value):
            return .communityMetric(metric: communityMetric(metric), value: value)
        }
    }

    private static func communityMetric(_ metric: TelemetryMetric) -> CommunityMetric {
        switch metric {
        case .frontLeftWheelSpeed: return .frontLeftWheelSpeed
        case .frontRightWheelSpeed: return .frontRightWheelSpeed
        case .rearLeftWheelSpeed: return .rearLeftWheelSpeed
        case .rearRightWheelSpeed: return .rearRightWheelSpeed
        case .longitudinalAcceleration: return .longitudinalAcceleration
        case .lateralAcceleration: return .lateralAcceleration
        case .yawRate: return .yawRate
        case .steeringAngle: return .steeringAngle
        case .brakeCylinderPressure: return .brakeCylinderPressure
        case .vacuumBrakePressure: return .vacuumBrakePressure
        case .aux12VHighDefinition: return .aux12VHighDefinition
        case .converterRequestedVoltage: return .converterRequestedVoltage
        case .serviceDistance: return .serviceDistance
        case .driveUnitTemp: return .driveUnitTemp
        case .motorTemp: return .motorTemp
        default: return .other
        }
    }
}
