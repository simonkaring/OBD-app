import Combine
import Foundation

public enum DemoScenario: String, CaseIterable, Identifiable, Sendable {
    case cityDriving = "City Drive (Regen & Stop-and-Go)"
    case highwayCruising = "Highway Fast Cruise (120 km/h)"
    case dcFastCharging = "DC Fast Charging (100 kW Tapering)"
    case faultInjection = "Diagnostic Fault Injection"

    public var id: String { rawValue }

    fileprivate var kind: DemoScenarioKind {
        switch self {
        case .cityDriving: return .cityDriving
        case .highwayCruising: return .highwayCruising
        case .dcFastCharging: return .dcFastCharging
        case .faultInjection: return .faultInjection
        }
    }
}

public final class MockDrivingSimulation: ObservableObject {
    @Published public var scenario: DemoScenario = .cityDriving
    @Published public var userSpeedOverride: Double? = nil
    @Published public var userThrottleOverride: Double? = nil
    @Published public var userRegenOverride: Double? = nil
    @Published public var injectedFaultCode: String? = nil

    @Published public private(set) var telemetry = TelemetrySnapshot()

    private var timer: AnyCancellable?
    private var simulationStep: Double = 0.0

    public init() {
        telemetry.stateOfChargePct = 78.5
        telemetry.stateOfHealthPct = 98.2
        telemetry.voltageV = 368.4
        telemetry.aux12VVolts = 13.8
        telemetry.batteryTempC = 26.5
        telemetry.fuelLevelPct = 62.0
        telemetry.coolantTempC = 88.0
        telemetry.intakeAirTempC = 24.0
    }

    public func start() {
        stop()
        timer = Timer.publish(every: 0.2, on: .main, in: .common)
            .autoconnect()
            .sink { [weak self] _ in
                self?.stepSimulation()
            }
    }

    public func stop() {
        timer?.cancel()
        timer = nil
    }

    func stepSimulation() {
        simulationStep += 0.2
        var nextTelemetry = telemetry
        nextTelemetry.timestamp = .now

        let result = RustCore.demoSimulationStep(
            state: DemoSimulationState(
                speedKmh: telemetry.speedKmH,
                powerKw: telemetry.powerKW,
                currentA: telemetry.currentA,
                voltageV: telemetry.voltageV,
                stateOfChargePct: telemetry.stateOfChargePct,
                motorRpm: telemetry.motorRpm,
                motorTorqueNm: telemetry.motorTorqueNm,
                batteryTempC: telemetry.batteryTempC,
                fuelLevelPct: telemetry.fuelLevelPct,
                coolantTempC: telemetry.coolantTempC,
                intakeAirTempC: telemetry.intakeAirTempC,
                throttlePositionPct: telemetry.throttlePositionPct,
                engineLoadPct: telemetry.engineLoadPct,
                isCharging: telemetry.isCharging,
                chargePowerKw: telemetry.chargePowerKW,
                vehicleRangeKm: telemetry.vehicleRangeKm ?? 0),
            scenario: scenario.kind,
            simulationStep: simulationStep,
            speedOverride: userSpeedOverride,
            throttleOverride: userThrottleOverride,
            regenOverride: userRegenOverride)

        nextTelemetry.speedKmH = result.speedKmh
        nextTelemetry.powerKW = result.powerKw
        nextTelemetry.currentA = result.currentA
        nextTelemetry.voltageV = result.voltageV
        nextTelemetry.stateOfChargePct = result.stateOfChargePct
        nextTelemetry.motorRpm = result.motorRpm
        nextTelemetry.motorTorqueNm = result.motorTorqueNm
        nextTelemetry.batteryTempC = result.batteryTempC
        nextTelemetry.fuelLevelPct = result.fuelLevelPct
        nextTelemetry.coolantTempC = result.coolantTempC
        nextTelemetry.intakeAirTempC = result.intakeAirTempC
        nextTelemetry.throttlePositionPct = result.throttlePositionPct
        nextTelemetry.engineLoadPct = result.engineLoadPct
        nextTelemetry.isCharging = result.isCharging
        nextTelemetry.chargePowerKW = result.chargePowerKw
        nextTelemetry.vehicleRangeKm = result.vehicleRangeKm
        if scenario == .faultInjection {
            injectedFaultCode = "P0A80"
        }

        nextTelemetry.speedUpdatedAt = nextTelemetry.timestamp
        nextTelemetry.powerUpdatedAt = nextTelemetry.timestamp
        nextTelemetry.voltageUpdatedAt = nextTelemetry.timestamp
        nextTelemetry.currentUpdatedAt = nextTelemetry.timestamp
        nextTelemetry.vehicleRangeUpdatedAt = nextTelemetry.timestamp
        telemetry = nextTelemetry
    }
}
