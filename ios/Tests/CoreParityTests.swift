import Foundation
import XCTest

@testable import VoltLinkEngine

/// Runs the shared `core/fixtures` corpus against the app-facing parser and evaluator
/// (which delegate to the Rust core). Each failure names the case.
final class CoreParityTests: XCTestCase {
    private struct Payload: Decodable {
        let ecu: String
        let payload: String
    }

    private struct ISOTPCase: Decodable {
        let name: String
        let raw: String
        let expected: [Payload]
    }

    private struct CleanCase: Decodable {
        let name: String
        let raw: String
        let expected: String
    }

    private struct HexCase: Decodable {
        let name: String
        let hex: String
        let expected: [UInt8]
    }

    private struct HexAfterCase: Decodable {
        let name: String
        let hex: String
        let marker: String
        let expected: [UInt8]?
    }

    private struct ABRPCase: Decodable {
        let name: String
        let equation: String
        let bytes: [UInt8]
        let expected: Double?
    }

    private struct ChargingCurvePointFixture: Decodable {
        let socPct: Double
        let powerKw: Double

        enum CodingKeys: String, CodingKey {
            case socPct = "soc_pct"
            case powerKw = "power_kw"
        }
    }

    private struct SecondsToTargetCase: Decodable {
        let name: String
        let currentSoc: Double
        let targetSoc: Double
        let currentPowerKw: Double
        let capacityKwh: Double
        let observedCurve: [ChargingCurvePointFixture]
        let expected: Double?

        enum CodingKeys: String, CodingKey {
            case name, expected
            case currentSoc = "current_soc"
            case targetSoc = "target_soc"
            case currentPowerKw = "current_power_kw"
            case capacityKwh = "capacity_kwh"
            case observedCurve = "observed_curve"
        }
    }

    private struct ProjectedPowerCase: Decodable {
        let name: String
        let soc: Double
        let currentSoc: Double
        let currentPowerKw: Double
        let observedCurve: [ChargingCurvePointFixture]
        let expected: Double

        enum CodingKeys: String, CodingKey {
            case name, soc, expected
            case currentSoc = "current_soc"
            case currentPowerKw = "current_power_kw"
            case observedCurve = "observed_curve"
        }
    }

    private struct TaperSlopeCase: Decodable {
        let name: String
        let observedCurve: [ChargingCurvePointFixture]
        let expected: Double?

        enum CodingKeys: String, CodingKey {
            case name, expected
            case observedCurve = "observed_curve"
        }
    }

    private struct ChargingTimeFixture: Decodable {
        let secondsToTarget: [SecondsToTargetCase]
        let projectedPower: [ProjectedPowerCase]
        let observedTaperSlope: [TaperSlopeCase]

        enum CodingKeys: String, CodingKey {
            case secondsToTarget = "seconds_to_target"
            case projectedPower = "projected_power"
            case observedTaperSlope = "observed_taper_slope"
        }
    }

    private func fixture<T: Decodable>(_ file: String) throws -> T {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/\(file)")
        return try JSONDecoder().decode(T.self, from: Data(contentsOf: url))
    }

    private func cases<T: Decodable>(_ file: String) throws -> [T] {
        try fixture(file)
    }

    func testCoreLoads() {
        XCTAssertFalse(coreVersion().isEmpty)
    }

    func testCleanELMResponse() throws {
        let parser = ISO15765Parser()
        for test in try cases("clean_elm_response.json") as [CleanCase] {
            XCTAssertEqual(parser.cleanELMResponse(test.raw), test.expected, test.name)
        }
    }

    func testISOTP() throws {
        let parser = ISO15765Parser()
        for test in try cases("isotp.json") as [ISOTPCase] {
            let expected = test.expected.map { "\($0.ecu)=\($0.payload)" }
            XCTAssertEqual(parser.assembleISOTPPayloads(test.raw).map { "\($0.ecu)=\($0.payload)" }, expected, test.name)
        }
    }

    func testHexBytes() throws {
        for test in try cases("hex_bytes.json") as [HexCase] {
            XCTAssertEqual(ISO15765Parser.hexBytes(test.hex), test.expected, test.name)
        }
    }

    func testHexBytesAfter() throws {
        for test in try cases("hex_bytes_after.json") as [HexAfterCase] {
            XCTAssertEqual(test.hex.hexBytes(after: test.marker), test.expected, test.name)
        }
    }

    func testABRPEvaluate() throws {
        for test in try cases("abrp_expr.json") as [ABRPCase] {
            let actual = ABRPGenericVehicleProfile.evaluate(equation: test.equation, bytes: test.bytes)
            if let expected = test.expected, let actual {
                XCTAssertEqual(actual, expected, accuracy: 1e-9, test.name)
            } else {
                XCTAssertEqual(actual, test.expected, test.name)
            }
        }
    }

    func testChargingTimeEstimator() throws {
        let fixture: ChargingTimeFixture = try fixture("charging_time_estimator.json")

        for test in fixture.secondsToTarget {
            let actual = ChargingTimeEstimator.secondsToTarget(
                currentSOC: test.currentSoc,
                targetSOC: test.targetSoc,
                currentPowerKW: test.currentPowerKw,
                capacityKWh: test.capacityKwh,
                observedCurve: samples(test.observedCurve))
            if let expected = test.expected, let actual {
                XCTAssertEqual(actual, expected, accuracy: 1e-6, test.name)
            } else {
                XCTAssertEqual(actual, test.expected, test.name)
            }
        }

        for test in fixture.projectedPower {
            let actual = ChargingTimeEstimator.projectedPowerKW(
                atSOC: test.soc,
                currentSOC: test.currentSoc,
                currentPowerKW: test.currentPowerKw,
                observedCurve: samples(test.observedCurve))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }

        for test in fixture.observedTaperSlope {
            let actual = ChargingTimeEstimator.observedTaperSlope(curve: samples(test.observedCurve))
            if let expected = test.expected, let actual {
                XCTAssertEqual(actual, expected, accuracy: 1e-9, test.name)
            } else {
                XCTAssertEqual(actual, test.expected, test.name)
            }
        }
    }

    private func samples(_ points: [ChargingCurvePointFixture]) -> [ChargingCurveSample] {
        points.map { ChargingCurveSample(socPct: $0.socPct, powerKW: $0.powerKw) }
    }

    private enum PlausibilityValue: Decodable {
        case number(Double)
        case null

        init(from decoder: Decoder) throws {
            let container = try decoder.singleValueContainer()
            if container.decodeNil() {
                self = .null
                return
            }
            if let number = try? container.decode(Double.self) {
                self = .number(number)
                return
            }
            switch try container.decode(String.self) {
            case "NaN": self = .number(.nan)
            case "Infinity": self = .number(.infinity)
            case "-Infinity": self = .number(-.infinity)
            default:
                throw DecodingError.dataCorruptedError(
                    in: container, debugDescription: "Unexpected number text")
            }
        }

        var value: Double? {
            if case .number(let number) = self { return number }
            return nil
        }
    }

    private struct PlausibilityCase: Decodable {
        let name: String
        let update: String
        let values: [PlausibilityValue]
        let metric: String?
        let acOrDc: String?
        let expected: Bool

        enum CodingKeys: String, CodingKey {
            case name, update, values, metric, expected
            case acOrDc = "acOrDc"
        }
    }

    private func plausibilityUpdate(_ test: PlausibilityCase) -> TelemetryUpdate? {
        func number(_ index: Int) -> Double {
            guard let value = test.values[index].value else {
                XCTFail("\(test.name): missing number at \(index)")
                return .nan
            }
            return value
        }
        switch test.update {
        case "speed": return .speed(number(0))
        case "power": return .power(voltage: number(0), current: number(1), powerKW: number(2))
        case "packVoltage": return .packVoltage(number(0))
        case "packCurrent": return .packCurrent(number(0))
        case "soc": return .soc(number(0))
        case "soh": return .soh(number(0))
        case "batteryTemp": return .batteryTemp(min: number(0), max: number(1), avg: number(2))
        case "aux12V": return .aux12V(number(0))
        case "motorStats": return .motorStats(rpm: number(0), torque: number(1))
        case "motorRpm": return .motorRpm(number(0))
        case "motorTorque": return .motorTorque(number(0))
        case "hvacPower": return .hvacPower(number(0))
        case "chargingStats": return .chargingStats(kwRate: test.values[0].value, acOrDc: test.acOrDc ?? "AC")
        case "genericPid": return .genericPid(mode: "01", pid: "0C", rawValue: "1AF8")
        case "fuelLevel": return .fuelLevel(number(0))
        case "throttlePosition": return .throttlePosition(number(0))
        case "engineLoad": return .engineLoad(number(0))
        case "coolantTemp": return .coolantTemp(number(0))
        case "intakeAirTemp": return .intakeAirTemp(number(0))
        case "ambientAirTemp": return .ambientAirTemp(number(0))
        case "maf": return .maf(number(0))
        case "manifoldPressure": return .manifoldPressure(number(0))
        case "oilTemp": return .oilTemp(number(0))
        case "timingAdvance": return .timingAdvance(number(0))
        case "barometricPressure": return .barometricPressure(number(0))
        case "vehicleRange": return .vehicleRange(number(0))
        case "communityMetric":
            guard let metric = test.metric.flatMap(plausibilityMetric) else {
                XCTFail("\(test.name): unknown metric \(test.metric ?? "nil")")
                return nil
            }
            return .communityMetric(metric, number(0))
        default:
            XCTFail("\(test.name): unknown update \(test.update)")
            return nil
        }
    }

    private func plausibilityMetric(_ name: String) -> TelemetryMetric? {
        switch name {
        case "frontLeftWheelSpeed": return .frontLeftWheelSpeed
        case "frontRightWheelSpeed": return .frontRightWheelSpeed
        case "rearLeftWheelSpeed": return .rearLeftWheelSpeed
        case "rearRightWheelSpeed": return .rearRightWheelSpeed
        case "longitudinalAcceleration": return .longitudinalAcceleration
        case "lateralAcceleration": return .lateralAcceleration
        case "yawRate": return .yawRate
        case "steeringAngle": return .steeringAngle
        case "brakeCylinderPressure": return .brakeCylinderPressure
        case "vacuumBrakePressure": return .vacuumBrakePressure
        case "aux12VHighDefinition": return .aux12VHighDefinition
        case "converterRequestedVoltage": return .converterRequestedVoltage
        case "serviceDistance": return .serviceDistance
        case "driveUnitTemp": return .driveUnitTemp
        case "motorTemp": return .motorTemp
        case "instantEfficiency": return .instantEfficiency
        case "speed": return .speed
        default: return nil
        }
    }

    func testTelemetryPlausibility() throws {
        for test in try cases("telemetry_plausibility.json") as [PlausibilityCase] {
            guard let update = plausibilityUpdate(test) else { continue }
            XCTAssertEqual(TelemetryPlausibility.isPlausible(update), test.expected, test.name)
        }
    }

    private struct ChargingPowerSnapshotFixture: Decodable {
        let source: String?
        let updatedAtMs: Int64?
        let isCharging: Bool
        let powerKw: Double

        enum CodingKeys: String, CodingKey {
            case source
            case updatedAtMs = "updated_at_ms"
            case isCharging = "is_charging"
            case powerKw = "power_kw"
        }
    }

    private struct ChargingPowerStepFixture: Decodable {
        let timestampMs: Int64
        let socPct: Double
        let capacityKwh: Double
        let chargingPermitted: Bool
        let expected: ChargingPowerSnapshotFixture

        enum CodingKeys: String, CodingKey {
            case timestampMs = "timestamp_ms"
            case socPct = "soc_pct"
            case capacityKwh = "capacity_kwh"
            case chargingPermitted = "charging_permitted"
            case expected
        }
    }

    private struct ChargingPowerCaseFixture: Decodable {
        let name: String
        let initial: ChargingPowerSnapshotFixture
        let steps: [ChargingPowerStepFixture]
    }

    func testChargingPowerEstimator() throws {
        for test in try cases("charging_power_estimator.json") as [ChargingPowerCaseFixture] {
            var estimator = ChargingPowerEstimator()
            var snapshot = TelemetrySnapshot()
            snapshot.isCharging = test.initial.isCharging
            snapshot.chargePowerKW = test.initial.powerKw
            snapshot.chargePowerSource = test.initial.source.flatMap(ChargePowerSource.init(rawValue:))
            snapshot.chargePowerUpdatedAt = test.initial.updatedAtMs.map {
                Date(timeIntervalSince1970: Double($0) / 1000)
            }
            for (index, step) in test.steps.enumerated() {
                estimator.update(
                    soc: step.socPct,
                    capacityKWh: step.capacityKwh,
                    timestamp: Date(timeIntervalSince1970: Double(step.timestampMs) / 1000),
                    chargingPermitted: step.chargingPermitted,
                    snapshot: &snapshot)
                let label = "\(test.name) step \(index)"
                XCTAssertEqual(snapshot.chargePowerSource?.rawValue, step.expected.source, label)
                XCTAssertEqual(
                    snapshot.chargePowerUpdatedAt.map { Int64(($0.timeIntervalSince1970 * 1000).rounded()) },
                    step.expected.updatedAtMs, label)
                XCTAssertEqual(snapshot.isCharging, step.expected.isCharging, label)
                XCTAssertEqual(snapshot.chargePowerKW, step.expected.powerKw, accuracy: 1e-6, label)
            }
        }
    }

    private struct TripExportSampleFixture: Decodable {
        let timestampMs: Int64
        let latitude: Double
        let longitude: Double
        let speedKmh: Double
        let powerKw: Double
        let socPct: Double
        let batteryTempC: Double

        enum CodingKeys: String, CodingKey {
            case latitude, longitude
            case timestampMs = "timestamp_ms"
            case speedKmh = "speed_kmh"
            case powerKw = "power_kw"
            case socPct = "soc_pct"
            case batteryTempC = "battery_temp_c"
        }
    }

    private struct TripExportTripFixture: Decodable {
        let vehicleName: String
        let startTimeMs: Int64
        let samples: [TripExportSampleFixture]

        enum CodingKeys: String, CodingKey {
            case samples
            case vehicleName = "vehicle_name"
            case startTimeMs = "start_time_ms"
        }
    }

    private struct ChargingSessionFixture: Decodable {
        let startTimeMs: Int64
        let endTimeMs: Int64?
        let startSocPct: Double
        let endSocPct: Double
        let totalKwhDelivered: Double
        let peakPowerKw: Double
        let averagePowerKw: Double
        let locationName: String
        let latitude: Double?
        let longitude: Double?

        enum CodingKeys: String, CodingKey {
            case latitude, longitude
            case startTimeMs = "start_time_ms"
            case endTimeMs = "end_time_ms"
            case startSocPct = "start_soc_pct"
            case endSocPct = "end_soc_pct"
            case totalKwhDelivered = "total_kwh_delivered"
            case peakPowerKw = "peak_power_kw"
            case averagePowerKw = "average_power_kw"
            case locationName = "location_name"
        }
    }

    private struct TripExportTextFixture: Decodable {
        let name: String
        let trip: TripExportTripFixture?
        let session: ChargingSessionFixture?
        let utcOffsetMinutes: Int?
        let expected: String

        enum CodingKeys: String, CodingKey {
            case name, trip, session, expected
            case utcOffsetMinutes = "utc_offset_minutes"
        }
    }

    private struct TripExportFilenameFixture: Decodable {
        let name: String
        let kind: String
        let startTimeMs: Int64
        let utcOffsetMinutes: Int
        let fileExtension: String
        let expected: String

        enum CodingKeys: String, CodingKey {
            case name, kind, expected
            case startTimeMs = "start_time_ms"
            case utcOffsetMinutes = "utc_offset_minutes"
            case fileExtension = "extension"
        }
    }

    private struct TripExportFixture: Decodable {
        let tripCsv: [TripExportTextFixture]
        let tripGpx: [TripExportTextFixture]
        let chargingCsv: [TripExportTextFixture]
        let filenames: [TripExportFilenameFixture]

        enum CodingKeys: String, CodingKey {
            case filenames
            case tripCsv = "trip_csv"
            case tripGpx = "trip_gpx"
            case chargingCsv = "charging_csv"
        }
    }

    private func tripModel(_ trip: TripExportTripFixture) -> TripModel {
        let model = TripModel(
            startTime: Date(timeIntervalSince1970: Double(trip.startTimeMs) / 1000),
            vehicleName: trip.vehicleName)
        model.samples = trip.samples.map { sample in
            TelemetryPointModel(
                timestamp: Date(timeIntervalSince1970: Double(sample.timestampMs) / 1000),
                latitude: sample.latitude, longitude: sample.longitude,
                speedKmH: sample.speedKmh, powerKW: sample.powerKw,
                socPct: sample.socPct, batteryTempC: sample.batteryTempC)
        }
        return model
    }

    private func sessionModel(_ session: ChargingSessionFixture) -> ChargingSessionModel {
        let model = ChargingSessionModel(
            startTime: Date(timeIntervalSince1970: Double(session.startTimeMs) / 1000),
            startSocPct: session.startSocPct,
            locationName: session.locationName,
            latitude: session.latitude,
            longitude: session.longitude)
        model.endTime = session.endTimeMs.map { Date(timeIntervalSince1970: Double($0) / 1000) }
        model.endSocPct = session.endSocPct
        model.totalKWhDelivered = session.totalKwhDelivered
        model.peakPowerKW = session.peakPowerKw
        model.averagePowerKW = session.averagePowerKw
        return model
    }

    @MainActor
    func testTripExport() throws {
        let fixture: TripExportFixture = try fixture("trip_export.json")
        for test in fixture.tripCsv {
            guard let trip = test.trip else {
                XCTFail("\(test.name): missing trip")
                continue
            }
            XCTAssertEqual(TripExport.csv(for: tripModel(trip)), test.expected, test.name)
        }
        for test in fixture.tripGpx {
            guard let trip = test.trip else {
                XCTFail("\(test.name): missing trip")
                continue
            }
            let timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: (test.utcOffsetMinutes ?? 0) * 60))
            XCTAssertEqual(TripExport.gpx(for: tripModel(trip), timeZone: timeZone), test.expected, test.name)
        }
        for test in fixture.chargingCsv {
            guard let session = test.session else {
                XCTFail("\(test.name): missing session")
                continue
            }
            XCTAssertEqual(TripExport.chargingCSV(for: sessionModel(session)), test.expected, test.name)
        }
        for test in fixture.filenames {
            let start = Date(timeIntervalSince1970: Double(test.startTimeMs) / 1000)
            let timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: test.utcOffsetMinutes * 60))
            let actual: String
            switch test.kind {
            case "trip":
                actual = TripExport.filename(
                    for: TripModel(startTime: start),
                    extension: test.fileExtension,
                    timeZone: timeZone)
            case "charging":
                actual = TripExport.filename(
                    for: ChargingSessionModel(startTime: start),
                    extension: test.fileExtension,
                    timeZone: timeZone)
            default:
                XCTFail("\(test.name): unknown kind \(test.kind)")
                continue
            }
            XCTAssertEqual(actual, test.expected, test.name)
        }
    }

    private struct TripHistoryTripFixture: Decodable {
        let energyComplete: Bool?
        let startTimeMs: Int64
        let completed: Bool
        let distanceKm: Double
        let totalKwhUsed: Double
        let totalKwhRecovered: Double?

        enum CodingKeys: String, CodingKey {
            case completed
            case energyComplete = "energy_complete"
            case startTimeMs = "start_time_ms"
            case distanceKm = "distance_km"
            case totalKwhUsed = "total_kwh_used"
            case totalKwhRecovered = "total_kwh_recovered"
        }
    }

    private struct TripHistoryExpectedFixture: Decodable {
        let energyComplete: Bool?
        let tripCount: Int
        let distanceKm: Double
        let energyKwh: Double
        let efficiencyKwhPer100Km: Double
        let cost: Double
        let hasCost: Bool

        enum CodingKeys: String, CodingKey {
            case cost
            case tripCount = "trip_count"
            case energyComplete = "energy_complete"
            case distanceKm = "distance_km"
            case energyKwh = "energy_kwh"
            case efficiencyKwhPer100Km = "efficiency_kwh_per_100_km"
            case hasCost = "has_cost"
        }
    }

    private struct TripHistoryCaseFixture: Decodable {
        let name: String
        let sinceMs: Int64
        let pricePerKwh: Double
        let trips: [TripHistoryTripFixture]
        let expected: TripHistoryExpectedFixture

        enum CodingKeys: String, CodingKey {
            case name, trips, expected
            case sinceMs = "since_ms"
            case pricePerKwh = "price_per_kwh"
        }
    }

    @MainActor
    func testTripHistoryInsights() throws {
        for test in try cases("trip_history_insights.json") as [TripHistoryCaseFixture] {
            let models = test.trips.map { input -> TripModel in
                let start = Date(timeIntervalSince1970: Double(input.startTimeMs) / 1000)
                let trip = TripModel(startTime: start, distanceKm: input.distanceKm, startSocPct: 80)
                trip.endTime = input.completed ? start.addingTimeInterval(600) : nil
                trip.totalKWhUsed = input.totalKwhUsed
                trip.energyComplete = input.energyComplete ?? true
                trip.totalKWhRecovered = input.totalKwhRecovered
                return trip
            }
            let since = Date(timeIntervalSince1970: Double(test.sinceMs) / 1000)
            let actual = TripHistoryInsights.summarize(
                trips: models, since: since, pricePerKWh: test.pricePerKwh)
            let expected = test.expected
            XCTAssertEqual(actual.tripCount, expected.tripCount, test.name)
            XCTAssertEqual(actual.energyComplete, expected.energyComplete ?? (expected.tripCount > 0), test.name)
            XCTAssertEqual(actual.hasCost, expected.hasCost, test.name)
            XCTAssertEqual(actual.distanceKm, expected.distanceKm, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.energyKWh, expected.energyKwh, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.efficiencyKWhPer100Km, expected.efficiencyKwhPer100Km, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.cost, expected.cost, accuracy: 1e-9, test.name)
        }
    }

    private struct FixtureDouble: Decodable {
        let value: Double

        init(from decoder: Decoder) throws {
            let container = try decoder.singleValueContainer()
            if let number = try? container.decode(Double.self) {
                value = number
                return
            }
            switch try container.decode(String.self) {
            case "NaN": value = .nan
            case "Infinity": value = .infinity
            case "-Infinity": value = -.infinity
            case let other:
                throw DecodingError.dataCorruptedError(
                    in: container, debugDescription: "unknown number text \(other)")
            }
        }
    }

    private struct FreezeFrameSignalFixture: Decodable {
        let signal: String
        let pid: Int
        let label: String
        let unit: String
        let command: String
        let byteCount: Int

        enum CodingKeys: String, CodingKey {
            case signal, pid, label, unit, command
            case byteCount = "byte_count"
        }
    }

    private struct FreezeFrameDecodeFixture: Decodable {
        let name: String
        let signal: String
        let bytes: [UInt8]
        let expected: Double?
    }

    private struct FreezeFrameParseFixture: Decodable {
        let name: String
        let signal: String
        let raw: String
        let expected: Double?
    }

    private struct FreezeFrameDisplayFixture: Decodable {
        let signal: String
        let value: FixtureDouble
        let expected: String
    }

    private struct FreezeFrameOrderedItemFixture: Decodable {
        let label: String
        let value: String
    }

    private struct FreezeFrameOrderedFixture: Decodable {
        let name: String
        let frames: [String: String]
        let expected: [FreezeFrameOrderedItemFixture]
    }

    private struct FreezeFrameFixture: Decodable {
        let signals: [FreezeFrameSignalFixture]
        let decode: [FreezeFrameDecodeFixture]
        let parse: [FreezeFrameParseFixture]
        let display: [FreezeFrameDisplayFixture]
        let ordered: [FreezeFrameOrderedFixture]
    }

    func testFreezeFrame() throws {
        let fixture: FreezeFrameFixture = try fixture("freeze_frame.json")
        for test in fixture.signals {
            let signal = try XCTUnwrap(FreezeFrameSignal(rawValue: test.signal), test.signal)
            XCTAssertEqual(Int(signal.pid), test.pid, test.signal)
            XCTAssertEqual(signal.label, test.label, test.signal)
            XCTAssertEqual(signal.unit, test.unit, test.signal)
            XCTAssertEqual(signal.command, test.command, test.signal)
        }
        for test in fixture.decode {
            let signal = try XCTUnwrap(FreezeFrameSignal(rawValue: test.signal), test.signal)
            let actual = signal.decode(test.bytes)
            if let actual, let expected = test.expected {
                XCTAssertEqual(actual, expected, accuracy: 1e-9, test.name)
            } else {
                XCTAssertNil(actual, test.name)
                XCTAssertNil(test.expected, test.name)
            }
        }
        for test in fixture.parse {
            let signal = try XCTUnwrap(FreezeFrameSignal(rawValue: test.signal), test.signal)
            let actual = signal.parse(rawResponse: test.raw)
            if let actual, let expected = test.expected {
                XCTAssertEqual(actual, expected, accuracy: 1e-9, test.name)
            } else {
                XCTAssertNil(actual, test.name)
                XCTAssertNil(test.expected, test.name)
            }
        }
        for test in fixture.display {
            let signal = try XCTUnwrap(FreezeFrameSignal(rawValue: test.signal), test.signal)
            XCTAssertEqual(signal.display(test.value.value), test.expected, test.signal)
        }
        for test in fixture.ordered {
            let actual = FreezeFrameSignal.orderedValues(from: test.frames)
            XCTAssertEqual(actual.map(\.label), test.expected.map(\.label), test.name)
            XCTAssertEqual(actual.map(\.value), test.expected.map(\.value), test.name)
        }
    }

    private struct TripMathInputFixture: Decodable {
        let distanceKm: Double
        let kwhUsed: Double
        let kwhRecovered: Double
        let energyComplete: Bool
        let intervalSeconds: Double
        let speedKmh: Double
        let powerKw: Double
        let hasFreshSpeed: Bool
        let hasFreshPower: Bool
        let hasPowerData: Bool
        let isCharging: Bool

        enum CodingKeys: String, CodingKey {
            case isCharging = "is_charging"
            case distanceKm = "distance_km"
            case kwhUsed = "kwh_used"
            case kwhRecovered = "kwh_recovered"
            case energyComplete = "energy_complete"
            case intervalSeconds = "interval_seconds"
            case speedKmh = "speed_kmh"
            case powerKw = "power_kw"
            case hasFreshSpeed = "has_fresh_speed"
            case hasFreshPower = "has_fresh_power"
            case hasPowerData = "has_power_data"
        }
    }

    private struct TripMathExpectedFixture: Decodable {
        let distanceKm: Double
        let kwhUsed: Double
        let kwhRecovered: Double
        let energyComplete: Bool

        enum CodingKeys: String, CodingKey {
            case distanceKm = "distance_km"
            case kwhUsed = "kwh_used"
            case kwhRecovered = "kwh_recovered"
            case energyComplete = "energy_complete"
        }
    }

    private struct TripMathCaseFixture: Decodable {
        let name: String
        let input: TripMathInputFixture
        let expected: TripMathExpectedFixture
    }

    func testTripMath() throws {
        for test in try cases("trip_math.json") as [TripMathCaseFixture] {
            let input = test.input
            let actual = TripMath.advance(
                distanceKm: input.distanceKm,
                kWhUsed: input.kwhUsed,
                kWhRecovered: input.kwhRecovered,
                energyComplete: input.energyComplete,
                intervalSeconds: input.intervalSeconds,
                speedKmH: input.speedKmh,
                powerKW: input.powerKw,
                hasFreshSpeed: input.hasFreshSpeed,
                hasFreshPower: input.hasFreshPower,
                hasPowerData: input.hasPowerData,
                isCharging: input.isCharging)
            let expected = test.expected
            XCTAssertEqual(actual.distanceKm, expected.distanceKm, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.kWhUsed, expected.kwhUsed, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.kWhRecovered, expected.kwhRecovered, accuracy: 1e-9, test.name)
            XCTAssertEqual(actual.energyComplete, expected.energyComplete, test.name)
        }
    }

    private struct ServiceReminderCaseFixture: Decodable {
        let name: String
        let remainingKm: FixtureDouble
        let thresholdKm: FixtureDouble
        let lastNotifiedAtMs: Int64?
        let enabled: Bool
        let atMs: Int64
        let expected: Bool

        enum CodingKeys: String, CodingKey {
            case name, enabled, expected
            case remainingKm = "remaining_km"
            case thresholdKm = "threshold_km"
            case lastNotifiedAtMs = "last_notified_at_ms"
            case atMs = "at_ms"
        }
    }

    @MainActor
    func testServiceReminder() throws {
        for test in try cases("service_reminder.json") as [ServiceReminderCaseFixture] {
            let lastNotified = test.lastNotifiedAtMs.map { Date(timeIntervalSince1970: Double($0) / 1000) }
            let at = Date(timeIntervalSince1970: Double(test.atMs) / 1000)
            let actual = ServiceReminderMonitor.shouldRemind(
                remainingKm: test.remainingKm.value,
                thresholdKm: test.thresholdKm.value,
                lastNotifiedAt: lastNotified,
                enabled: test.enabled,
                at: at)
            XCTAssertEqual(actual, test.expected, test.name)
        }
    }

    private struct ChargingAverageCaseFixture: Decodable {
        let name: String
        let energyKwh: FixtureDouble
        let elapsedSeconds: FixtureDouble
        let expected: Double?

        enum CodingKeys: String, CodingKey {
            case name, expected
            case energyKwh = "energy_kwh"
            case elapsedSeconds = "elapsed_seconds"
        }
    }

    func testChargingSessionAveragePower() throws {
        for test in try cases("charging_session_math.json") as [ChargingAverageCaseFixture] {
            let actual = ChargingSessionSummary.averagePowerKW(
                energyKWh: test.energyKwh.value, over: test.elapsedSeconds.value)
            if let actual, let expected = test.expected {
                XCTAssertEqual(actual, expected, accuracy: 1e-9, test.name)
            } else {
                XCTAssertNil(actual, test.name)
                XCTAssertNil(test.expected, test.name)
            }
        }
    }

    private struct UnitDistanceCase: Decodable {
        let name: String
        let kilometers: Double
        let unit: String
        let expected: Double
    }

    private struct UnitSpeedCase: Decodable {
        let name: String
        let kilometersPerHour: Double
        let unit: String
        let expected: Double

        enum CodingKeys: String, CodingKey {
            case name, unit, expected
            case kilometersPerHour = "kilometers_per_hour"
        }
    }

    private struct UnitTemperatureCase: Decodable {
        let name: String
        let celsius: Double
        let unit: String
        let expected: Double
    }

    private struct UnitPowerCase: Decodable {
        let name: String
        let kilowatts: Double
        let unit: String
        let expected: Double
    }

    private struct UnitEfficiencyCase: Decodable {
        let name: String
        let kilowattHoursPer100Kilometers: Double
        let unit: String
        let expected: Double

        enum CodingKeys: String, CodingKey {
            case name, unit, expected
            case kilowattHoursPer100Kilometers = "kilowatt_hours_per_100_kilometers"
        }
    }

    private struct UnitSymbolsCase: Decodable {
        let name: String
        let distanceUnit: String
        let temperatureUnit: String
        let powerUnit: String
        let distance: String
        let speed: String
        let temperature: String
        let power: String
        let efficiency: String

        enum CodingKeys: String, CodingKey {
            case name, distance, speed, temperature, power, efficiency
            case distanceUnit = "distance_unit"
            case temperatureUnit = "temperature_unit"
            case powerUnit = "power_unit"
        }
    }

    private struct UnitsFixture: Decodable {
        let distance: [UnitDistanceCase]
        let speed: [UnitSpeedCase]
        let temperature: [UnitTemperatureCase]
        let power: [UnitPowerCase]
        let efficiency: [UnitEfficiencyCase]
        let symbols: [UnitSymbolsCase]
    }

    private func distanceSystem(_ name: String) -> DistanceSystem {
        name == "miles" ? .miles : .kilometers
    }

    private func temperatureScale(_ name: String) -> TemperatureScale {
        name == "fahrenheit" ? .fahrenheit : .celsius
    }

    private func powerScale(_ name: String) -> PowerScale {
        name == "horsepower" ? .horsepower : .kilowatts
    }

    func testUnits() throws {
        let fixture: UnitsFixture = try fixture("units.json")
        for test in fixture.distance {
            let actual = UnitConversion.distance(kilometers: test.kilometers, unit: distanceSystem(test.unit))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }
        for test in fixture.speed {
            let actual = UnitConversion.speed(
                kilometersPerHour: test.kilometersPerHour,
                unit: distanceSystem(test.unit))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }
        for test in fixture.temperature {
            let actual = UnitConversion.temperature(celsius: test.celsius, unit: temperatureScale(test.unit))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }
        for test in fixture.power {
            let actual = UnitConversion.power(kilowatts: test.kilowatts, unit: powerScale(test.unit))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }
        for test in fixture.efficiency {
            let actual = UnitConversion.efficiency(
                kilowattHoursPer100Kilometers: test.kilowattHoursPer100Kilometers,
                unit: distanceSystem(test.unit))
            XCTAssertEqual(actual, test.expected, accuracy: 1e-9, test.name)
        }
        for test in fixture.symbols {
            let distance = distanceSystem(test.distanceUnit)
            XCTAssertEqual(UnitConversion.distanceSymbol(distance), test.distance, test.name)
            XCTAssertEqual(UnitConversion.speedSymbol(distance), test.speed, test.name)
            XCTAssertEqual(
                UnitConversion.temperatureSymbol(temperatureScale(test.temperatureUnit)),
                test.temperature, test.name)
            XCTAssertEqual(UnitConversion.powerSymbol(powerScale(test.powerUnit)), test.power, test.name)
            XCTAssertEqual(UnitConversion.efficiencySymbol(distance), test.efficiency, test.name)
        }
    }

    private struct CommunityFilenameFixture: Decodable {
        let name: String
        let vehicleName: String
        let expected: String

        enum CodingKeys: String, CodingKey {
            case name, expected
            case vehicleName = "vehicle_name"
        }
    }

    private struct CommunityBoolFixture: Decodable {
        let name: String
        let raw: String
        let expected: Bool
    }

    private struct CommunityCleanFixture: Decodable {
        let name: String
        let raw: String
        let expected: String
    }

    private struct CommunityMetricFixture: Decodable {
        let name: String
        let unit: String
        let value: Double
    }

    private struct CommunityEntryFixture: Decodable {
        let command: String
        let response: String
        let observations: Int
        let metrics: [CommunityMetricFixture]
    }

    private struct CommunityJsonFixture: Decodable {
        let name: String
        let vehicleName: String
        let profileId: String
        let appVersion: String
        let generatedAtMs: Int64
        let notes: String
        let entries: [CommunityEntryFixture]
        let expected: String

        enum CodingKeys: String, CodingKey {
            case name, notes, entries, expected
            case vehicleName = "vehicle_name"
            case profileId = "profile_id"
            case appVersion = "app_version"
            case generatedAtMs = "generated_at_ms"
        }
    }

    private struct CommunityFixture: Decodable {
        let filenames: [CommunityFilenameFixture]
        let failures: [CommunityBoolFixture]
        let cleaned: [CommunityCleanFixture]
        let json: [CommunityJsonFixture]
    }

    func testCommunityContribution() throws {
        let fixture: CommunityFixture = try fixture("community_contribution.json")
        XCTAssertEqual(CommunityPIDContribution.currentSchemaVersion, 1)
        XCTAssertEqual(CommunityContributionBuilder.maximumResponseLength, 4_000)
        for test in fixture.filenames {
            let contribution = CommunityPIDContribution(
                vehicleName: test.vehicleName,
                profileID: "p",
                appVersion: "1",
                generatedAt: Date(timeIntervalSince1970: 0),
                entries: [])
            XCTAssertEqual(contribution.suggestedFilename, test.expected, test.name)
        }
        for test in fixture.failures {
            XCTAssertEqual(
                RustCore.isContributionFailure(test.raw),
                test.expected, test.name)
        }
        for test in fixture.cleaned {
            XCTAssertEqual(
                RustCore.cleanedContributionResponse(test.raw),
                test.expected, test.name)
        }
        for test in fixture.json {
            let contribution = CommunityPIDContribution(
                vehicleName: test.vehicleName,
                profileID: test.profileId,
                appVersion: test.appVersion,
                generatedAt: Date(timeIntervalSince1970: Double(test.generatedAtMs) / 1000),
                notes: test.notes,
                entries: test.entries.map { entry in
                    CommunityPIDContribution.Entry(
                        command: entry.command,
                        response: entry.response,
                        observations: entry.observations,
                        metrics: entry.metrics.map {
                            CommunityPIDContribution.Metric(name: $0.name, unit: $0.unit, value: $0.value)
                        })
                })
            XCTAssertEqual(contribution.json(), test.expected, test.name)
        }
    }

    private struct DemoStateFixture: Decodable {
        let speedKmh: Double
        let powerKw: Double
        let currentA: Double
        let voltageV: Double
        let stateOfChargePct: Double
        let motorRpm: Double
        let motorTorqueNm: Double
        let batteryTempC: Double
        let fuelLevelPct: Double
        let coolantTempC: Double
        let intakeAirTempC: Double
        let throttlePositionPct: Double
        let engineLoadPct: Double
        let isCharging: Bool
        let chargePowerKw: Double

        enum CodingKeys: String, CodingKey {
            case speedKmh = "speed_kmh"
            case powerKw = "power_kw"
            case currentA = "current_a"
            case voltageV = "voltage_v"
            case stateOfChargePct = "state_of_charge_pct"
            case motorRpm = "motor_rpm"
            case motorTorqueNm = "motor_torque_nm"
            case batteryTempC = "battery_temp_c"
            case fuelLevelPct = "fuel_level_pct"
            case coolantTempC = "coolant_temp_c"
            case intakeAirTempC = "intake_air_temp_c"
            case throttlePositionPct = "throttle_position_pct"
            case engineLoadPct = "engine_load_pct"
            case isCharging = "is_charging"
            case chargePowerKw = "charge_power_kw"
        }
    }

    private struct DemoExpectedFixture: Decodable {
        let speedKmh: Double
        let powerKw: Double
        let currentA: Double
        let voltageV: Double
        let stateOfChargePct: Double
        let motorRpm: Double
        let motorTorqueNm: Double
        let batteryTempC: Double
        let fuelLevelPct: Double
        let coolantTempC: Double
        let intakeAirTempC: Double
        let throttlePositionPct: Double
        let engineLoadPct: Double
        let isCharging: Bool
        let chargePowerKw: Double
        let vehicleRangeKm: Double

        enum CodingKeys: String, CodingKey {
            case speedKmh = "speed_kmh"
            case powerKw = "power_kw"
            case currentA = "current_a"
            case voltageV = "voltage_v"
            case stateOfChargePct = "state_of_charge_pct"
            case motorRpm = "motor_rpm"
            case motorTorqueNm = "motor_torque_nm"
            case batteryTempC = "battery_temp_c"
            case fuelLevelPct = "fuel_level_pct"
            case coolantTempC = "coolant_temp_c"
            case intakeAirTempC = "intake_air_temp_c"
            case throttlePositionPct = "throttle_position_pct"
            case engineLoadPct = "engine_load_pct"
            case isCharging = "is_charging"
            case chargePowerKw = "charge_power_kw"
            case vehicleRangeKm = "vehicle_range_km"
        }
    }

    private struct DemoSimulationFixtureCase: Decodable {
        let name: String
        let scenario: String
        let simulationStep: Double
        let state: DemoStateFixture
        let speedOverride: Double?
        let throttleOverride: Double?
        let regenOverride: Double?
        let expected: DemoExpectedFixture

        enum CodingKeys: String, CodingKey {
            case name, scenario, state, expected
            case simulationStep = "simulation_step"
            case speedOverride = "speed_override"
            case throttleOverride = "throttle_override"
            case regenOverride = "regen_override"
        }
    }

    private func demoScenario(_ name: String) -> DemoScenarioKind {
        switch name {
        case "cityDriving": return .cityDriving
        case "highwayCruising": return .highwayCruising
        case "dcFastCharging": return .dcFastCharging
        case "faultInjection": return .faultInjection
        default: fatalError("unknown demo scenario \(name)")
        }
    }

    func testDemoSimulation() throws {
        for test in try cases("demo_simulation.json") as [DemoSimulationFixtureCase] {
            let input = test.state
            let actual = RustCore.demoSimulationStep(
                state: DemoSimulationState(
                    speedKmh: input.speedKmh,
                    powerKw: input.powerKw,
                    currentA: input.currentA,
                    voltageV: input.voltageV,
                    stateOfChargePct: input.stateOfChargePct,
                    motorRpm: input.motorRpm,
                    motorTorqueNm: input.motorTorqueNm,
                    batteryTempC: input.batteryTempC,
                    fuelLevelPct: input.fuelLevelPct,
                    coolantTempC: input.coolantTempC,
                    intakeAirTempC: input.intakeAirTempC,
                    throttlePositionPct: input.throttlePositionPct,
                    engineLoadPct: input.engineLoadPct,
                    isCharging: input.isCharging,
                    chargePowerKw: input.chargePowerKw,
                    vehicleRangeKm: 0),
                scenario: demoScenario(test.scenario),
                simulationStep: test.simulationStep,
                speedOverride: test.speedOverride,
                throttleOverride: test.throttleOverride,
                regenOverride: test.regenOverride)
            let expected = test.expected
            let pairs: [(Double, Double, String)] = [
                (actual.speedKmh, expected.speedKmh, "speed_kmh"),
                (actual.powerKw, expected.powerKw, "power_kw"),
                (actual.currentA, expected.currentA, "current_a"),
                (actual.voltageV, expected.voltageV, "voltage_v"),
                (actual.stateOfChargePct, expected.stateOfChargePct, "state_of_charge_pct"),
                (actual.motorRpm, expected.motorRpm, "motor_rpm"),
                (actual.motorTorqueNm, expected.motorTorqueNm, "motor_torque_nm"),
                (actual.batteryTempC, expected.batteryTempC, "battery_temp_c"),
                (actual.fuelLevelPct, expected.fuelLevelPct, "fuel_level_pct"),
                (actual.coolantTempC, expected.coolantTempC, "coolant_temp_c"),
                (actual.intakeAirTempC, expected.intakeAirTempC, "intake_air_temp_c"),
                (actual.throttlePositionPct, expected.throttlePositionPct, "throttle_position_pct"),
                (actual.engineLoadPct, expected.engineLoadPct, "engine_load_pct"),
                (actual.chargePowerKw, expected.chargePowerKw, "charge_power_kw"),
                (actual.vehicleRangeKm, expected.vehicleRangeKm, "vehicle_range_km"),
            ]
            for (value, expectedValue, field) in pairs {
                XCTAssertEqual(value, expectedValue, accuracy: 1e-9, "\(test.name): \(field)")
            }
            XCTAssertEqual(actual.isCharging, expected.isCharging, test.name)
        }
    }

    private struct CatalogModelFixture: Decodable {
        let id: String
        let brandName: String
        let modelName: String
        let years: String
        let powertrain: String
        let batteryCapacityKwh: Double
        let profileId: String
        let telemetrySupport: String
        let estimatedRangeKm: Double?
        let notes: String?
        let modelFamilyId: String?
        let modelFamilyName: String?
        let variantDisplayName: String?
    }

    private struct CatalogYearFixtureCase: Decodable {
        let name: String
        let label: String
        let latestYear: Int
        let expected: [Int]
    }

    private struct CatalogQueryFixtureCase: Decodable {
        let name: String
        let model: String
        let query: String
        let latestYear: Int
        let expected: Bool
    }

    private struct CatalogExpectedFamilyFixture: Decodable {
        let id: String
        let name: String
        let variantIds: [String]
        let modelYears: [Int]
    }

    private struct CatalogFamilyFixtureCase: Decodable {
        let name: String
        let models: [CatalogModelFixture]
        let latestYear: Int
        let expected: [CatalogExpectedFamilyFixture]
    }

    private struct CatalogProfileOptionFixtureCase: Decodable {
        let name: String
        let models: [CatalogModelFixture]
        let selectedModelId: String?
        let currentProfileId: String
        let expectedIds: [String]
    }

    private struct CatalogAlternativesFixtureCase: Decodable {
        let name: String
        let profileId: String
        let expected: [String]
    }

    private struct CatalogParseFixtureCase: Decodable {
        let name: String
        let json: String
        let expectedBrandIds: [String]
        let expectedModelIds: [String]
    }

    private struct CatalogDefaultsFixture: Decodable {
        let defaultModel: CatalogModelFixture
        let eqaObdbModel: CatalogModelFixture
        let genericEvModel: CatalogModelFixture
    }

    private struct VehicleCatalogFixture: Decodable {
        let years: [CatalogYearFixtureCase]
        let models: [String: CatalogModelFixture]
        let queries: [CatalogQueryFixtureCase]
        let defaults: CatalogDefaultsFixture
        let parse: [CatalogParseFixtureCase]
        let families: [CatalogFamilyFixtureCase]
        let profileOptions: [CatalogProfileOptionFixtureCase]
        let profileAlternatives: [CatalogAlternativesFixtureCase]
    }

    private func catalogFixture() throws -> VehicleCatalogFixture {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/vehicle_catalog.json")
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(VehicleCatalogFixture.self, from: Data(contentsOf: url))
    }

    private func catalogEntry(_ fixture: CatalogModelFixture) -> VehicleModelEntry {
        VehicleModelEntry(
            id: fixture.id,
            brandName: fixture.brandName,
            modelName: fixture.modelName,
            years: fixture.years,
            powertrain: {
                switch fixture.powertrain {
                case "ev": return .ev
                case "phev": return .phev
                default: return .ice
                }
            }(),
            batteryCapacityKWh: fixture.batteryCapacityKwh,
            profileID: VehicleProfileID(rawValue: fixture.profileId) ?? .genericEV,
            telemetrySupport: {
                switch fixture.telemetrySupport {
                case "verified": return .verified
                case "community": return .community
                default: return .generic
                }
            }(),
            estimatedRangeKm: fixture.estimatedRangeKm,
            notes: fixture.notes,
            modelFamilyID: fixture.modelFamilyId,
            modelFamilyName: fixture.modelFamilyName,
            variantDisplayName: fixture.variantDisplayName)
    }

    private func catalogRustModel(_ fixture: CatalogModelFixture) -> VehicleCatalogModel {
        let entry = catalogEntry(fixture)
        return VehicleCatalogModel(
            id: entry.id,
            brandName: entry.brandName,
            modelName: entry.modelName,
            years: entry.years,
            powertrain: {
                switch entry.powertrain {
                case .ev: return .ev
                case .phev: return .phev
                case .ice: return .ice
                }
            }(),
            batteryCapacityKwh: entry.batteryCapacityKWh,
            profileId: entry.profileID.rawValue,
            telemetrySupport: {
                switch entry.telemetrySupport {
                case .verified: return .verified
                case .community: return .community
                case .generic: return .generic
                }
            }(),
            estimatedRangeKm: entry.estimatedRangeKm,
            notes: entry.notes,
            modelFamilyId: entry.modelFamilyID,
            modelFamilyName: entry.modelFamilyName,
            variantDisplayName: entry.variantDisplayName)
    }

    func testVehicleCatalog() throws {
        let fixture = try catalogFixture()

        XCTAssertEqual(VehicleCatalog.defaultModel, catalogEntry(fixture.defaults.defaultModel))
        XCTAssertEqual(VehicleCatalog.eqaOBDbModel, catalogEntry(fixture.defaults.eqaObdbModel))
        XCTAssertEqual(VehicleCatalog.genericEVModel, catalogEntry(fixture.defaults.genericEvModel))

        for test in fixture.years {
            let entry = VehicleModelEntry(
                id: "test",
                brandName: "Test",
                modelName: "Test",
                years: test.label,
                powertrain: .ev,
                batteryCapacityKWh: 0,
                profileID: .genericEV)
            XCTAssertEqual(entry.modelYears(through: test.latestYear), test.expected, test.name)
        }

        for test in fixture.queries {
            guard let model = fixture.models[test.model] else {
                XCTFail("\(test.name): unknown model \(test.model)")
                continue
            }
            XCTAssertEqual(
                catalogEntry(model).matchesCatalogQuery(test.query),
                test.expected,
                test.name)
        }

        for test in fixture.parse {
            let brands = RustCore.catalogParse(test.json)
            XCTAssertEqual(brands.map(\.id), test.expectedBrandIds, test.name)
            let models = brands.flatMap(\.models)
            XCTAssertEqual(models.map(\.id), test.expectedModelIds, test.name)
            XCTAssertEqual(
                models.first { $0.id == RustCore.catalogGenericEvModel().id },
                RustCore.catalogGenericEvModel(),
                test.name)
        }

        for test in fixture.families {
            let families = VehicleCatalog.modelFamilies(for: test.models.map(catalogEntry))
            XCTAssertEqual(families.map(\.id), test.expected.map(\.id), test.name)
            for (family, expected) in zip(families, test.expected) {
                XCTAssertEqual(family.name, expected.name, test.name)
                XCTAssertEqual(family.variants.map(\.id), expected.variantIds, test.name)
                XCTAssertEqual(family.modelYears, expected.modelYears, test.name)
            }
        }

        for test in fixture.profileOptions {
            let options = RustCore.catalogProfileOptions(
                models: test.models.map(catalogRustModel),
                selectedModelID: test.selectedModelId,
                currentProfileID: test.currentProfileId)
            XCTAssertEqual(options.map(\.id), test.expectedIds, test.name)
        }

        for test in fixture.profileAlternatives {
            let profile = try XCTUnwrap(VehicleProfileID(rawValue: test.profileId), test.name)
            XCTAssertEqual(
                VehicleCatalog.profileAlternatives(for: profile).map(\.rawValue),
                test.expected,
                test.name)
        }
    }

    func testDTC() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/dtc.json")
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])

        for test in try XCTUnwrap(root["parse_response"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let hex = try XCTUnwrap(test["hex"] as? String)
            let service = UInt8(try XCTUnwrap(test["service_byte"] as? Int))
            XCTAssertEqual(
                RustCore.dtcCodes(hex: hex, serviceByte: service),
                test["expected"] as? [String], name)
        }
        for test in try XCTUnwrap(root["buckets_valid"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let hex = try XCTUnwrap(test["hex"] as? String)
            let service = UInt8(try XCTUnwrap(test["service_byte"] as? Int))
            XCTAssertEqual(
                RustCore.dtcBucketsOk(hex: hex, serviceByte: service),
                test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["failure_responses"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let raw = try XCTUnwrap(test["raw"] as? String)
            XCTAssertEqual(RustCore.dtcFailureResponse(raw), test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["uds_codes"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let payload = try XCTUnwrap(test["payload"] as? String)
            let actual = UDSDiagnostics.codes(fromPayload: payload)?.map {
                ["sae_code": $0.saeCode, "failure_type": Int($0.failureType), "status": Int($0.status)]
            }
            if test["expected"] is NSNull {
                XCTAssertNil(actual, name)
            } else {
                let expected = try XCTUnwrap(test["expected"] as? [[String: Any]])
                XCTAssertEqual(
                    actual?.map { "\($0["sae_code"] ?? "")-\($0["failure_type"] ?? 0)-\($0["status"] ?? 0)" },
                    expected.map { "\($0["sae_code"] ?? "")-\($0["failure_type"] ?? 0)-\($0["status"] ?? 0)" },
                    name)
            }
        }
        for test in try XCTUnwrap(root["uds_negative_response"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let payload = try XCTUnwrap(test["payload"] as? String)
            let expected = test["expected"] as? Int
            XCTAssertEqual(
                UDSDiagnostics.negativeResponseCode(fromPayload: payload).map(Int.init),
                expected, name)
        }
        for test in try XCTUnwrap(root["uds_sae_code"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let first = UInt8(try XCTUnwrap(test["first"] as? Int))
            let second = UInt8(try XCTUnwrap(test["second"] as? Int))
            XCTAssertEqual(UDSDiagnostics.saeCode(first: first, second: second), test["expected"] as? String, name)
        }
        for test in try XCTUnwrap(root["uds_failure_type"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let value = UInt8(try XCTUnwrap(test["failure_type"] as? Int))
            XCTAssertEqual(
                UDSDiagnostics.failureTypeDescription(value), test["expected"] as? String, name)
        }
        for test in try XCTUnwrap(root["uds_status"] as? [[String: Any]]) {
            let name = try XCTUnwrap(test["name"] as? String)
            let value = UInt8(try XCTUnwrap(test["status"] as? Int))
            XCTAssertEqual(UDSDiagnostics.statusDescriptions(value), test["expected"] as? [String], name)
        }
    }

    private func profileReadingJSON(_ update: TelemetryUpdate) -> [String: Any] {
        switch update {
        case .speed(let kmh): return ["kind": "speed", "kmh": kmh]
        case .power(let voltage, let current, let powerKW):
            return ["kind": "power", "voltage": voltage, "current": current, "power_kw": powerKW]
        case .packVoltage(let volts): return ["kind": "pack_voltage", "volts": volts]
        case .packCurrent(let amps): return ["kind": "pack_current", "amps": amps]
        case .soc(let percent): return ["kind": "soc", "percent": percent]
        case .soh(let percent): return ["kind": "soh", "percent": percent]
        case .aux12V(let volts): return ["kind": "aux12_v", "volts": volts]
        case .motorStats(let rpm, let torque): return ["kind": "motor_stats", "rpm": rpm, "torque": torque]
        case .motorRpm(let rpm): return ["kind": "motor_rpm", "rpm": rpm]
        case .motorTorque(let torque): return ["kind": "motor_torque", "torque": torque]
        case .chargingStats(let kwRate, let acOrDc):
            return ["kind": "charging_stats", "kw_rate": kwRate as Any, "ac_or_dc": acOrDc]
        case .fuelLevel(let percent): return ["kind": "fuel_level", "percent": percent]
        case .throttlePosition(let percent): return ["kind": "throttle_position", "percent": percent]
        case .engineLoad(let percent): return ["kind": "engine_load", "percent": percent]
        case .coolantTemp(let celsius): return ["kind": "coolant_temp", "celsius": celsius]
        case .intakeAirTemp(let celsius): return ["kind": "intake_air_temp", "celsius": celsius]
        case .ambientAirTemp(let celsius): return ["kind": "ambient_air_temp", "celsius": celsius]
        case .maf(let value): return ["kind": "maf", "grams_per_sec": value]
        case .manifoldPressure(let kpa): return ["kind": "manifold_pressure", "kpa": kpa]
        case .oilTemp(let celsius): return ["kind": "oil_temp", "celsius": celsius]
        case .timingAdvance(let degrees): return ["kind": "timing_advance", "degrees": degrees]
        case .barometricPressure(let kpa): return ["kind": "barometric_pressure", "kpa": kpa]
        case .vehicleRange(let km): return ["kind": "vehicle_range", "km": km]
        case .communityMetric(let metric, let value):
            return ["kind": "community_metric", "metric": fixtureMetricName(metric), "value": value]
        default: return ["kind": "unexpected"]
        }
    }

    private func fixtureMetricName(_ metric: TelemetryMetric) -> String {
        switch metric {
        case .frontLeftWheelSpeed: return "front_left_wheel_speed"
        case .frontRightWheelSpeed: return "front_right_wheel_speed"
        case .rearLeftWheelSpeed: return "rear_left_wheel_speed"
        case .rearRightWheelSpeed: return "rear_right_wheel_speed"
        case .longitudinalAcceleration: return "longitudinal_acceleration"
        case .lateralAcceleration: return "lateral_acceleration"
        case .yawRate: return "yaw_rate"
        case .steeringAngle: return "steering_angle"
        case .brakeCylinderPressure: return "brake_cylinder_pressure"
        case .vacuumBrakePressure: return "vacuum_brake_pressure"
        case .aux12VHighDefinition: return "aux_12v_high_definition"
        case .converterRequestedVoltage: return "converter_requested_voltage"
        case .serviceDistance: return "service_distance"
        case .driveUnitTemp: return "drive_unit_temp"
        case .motorTemp: return "motor_temp"
        default: return metric.rawValue
        }
    }

    private func profile(named name: String) -> (any VehicleProfile)? {
        switch name {
        case "generic_obd2": return GenericOBD2Profile()
        case "mercedes_eqa250": return MercedesEQA250Profile()
        case "mercedes_eqa_obdb": return MercedesEQAOBDbProfile()
        case "volkswagen_meb": return VolkswagenMEBProfile()
        case "hyundai_kia_egmp": return HyundaiKiaEGMPProfile()
        case "nissan_leaf_ze1": return NissanLeafZE1Profile()
        default: return nil
        }
    }

    private func profileReadingClose(_ actual: Any?, _ expected: Any, _ context: String) {
        if let expected = expected as? [String: Any] {
            guard let actual = actual as? [String: Any] else {
                XCTFail("\(context): not an object")
                return
            }
            XCTAssertEqual(actual.count, expected.count, context)
            for (key, value) in expected {
                profileReadingClose(actual[key], value, "\(context).\(key)")
            }
        } else if let expected = expected as? Int {
            guard let actual = actual as? Double else {
                XCTFail("\(context): \(String(describing: actual)) is not a number")
                return
            }
            XCTAssertEqual(actual, Double(expected), accuracy: 1e-9 * max(1, abs(Double(expected))), context)
        } else {
            XCTAssertEqual(actual as? String, expected as? String, context)
        }
    }

    func testHistorySummaries() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/history_summaries.json")
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try XCTUnwrap(root["battery_health"] as? [[String: Any]])
        for test in cases {
            let name = try XCTUnwrap(test["name"] as? String)
            let points = (test["points"] as? [[String: Any]] ?? []).map {
                BatteryHealthPoint(
                    date: Date(timeIntervalSince1970: $0["timestamp_s"] as? Double ?? 0),
                    sohPct: $0["soh_pct"] as? Double ?? 0)
            }
            let actual = BatteryHealthTrend.summarize(points: points)
            guard let expected = test["expected"] as? [String: Any] else {
                XCTAssertNil(actual, name)
                continue
            }
            guard let trend = actual else {
                XCTFail("\(name): expected a trend")
                continue
            }
            XCTAssertEqual(trend.sampleCount, expected["sample_count"] as? Int, name)
            XCTAssertEqual(trend.firstSohPct, expected["first_soh_pct"] as? Double ?? 0, accuracy: 1e-9, name)
            XCTAssertEqual(trend.latestSohPct, expected["latest_soh_pct"] as? Double ?? 0, accuracy: 1e-9, name)
            XCTAssertEqual(trend.observedDays, expected["observed_days"] as? Double ?? 0, accuracy: 1e-9, name)
            XCTAssertEqual(trend.changePct, expected["change_pct"] as? Double ?? 0, accuracy: 1e-9, name)
            if let annualized = expected["annualized_change_pct"] as? Double {
                XCTAssertEqual(trend.annualizedChangePct ?? .nan, annualized, accuracy: 1e-9, name)
            } else {
                XCTAssertNil(trend.annualizedChangePct, name)
            }
        }
        XCTAssertEqual(BatteryHealthTrend.minimumAnnualizationDays, 14.0)
    }

    func testVehicleProfiles() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/vehicle_profiles.json")
        let cases = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [[String: Any]])
        for test in cases {
            let name = try XCTUnwrap(test["name"] as? String)
            let profileName = try XCTUnwrap(test["profile"] as? String)
            let command = try XCTUnwrap(test["command"] as? String)
            let raw = try XCTUnwrap(test["raw_response"] as? String)
            let expected = try XCTUnwrap(test["expected"] as? [Any])
            guard let profile = profile(named: profileName) else {
                XCTFail("\(name): unknown profile \(profileName)")
                continue
            }
            let actual = profile.parseResponses(command: command, rawResponse: raw).map(profileReadingJSON)
            XCTAssertEqual(actual.count, expected.count, "\(name): count")
            for (index, (actualReading, expectedReading)) in zip(actual, expected).enumerated() {
                profileReadingClose(actualReading, expectedReading, "\(name)[\(index)]")
            }
        }
    }

    func testBuiltInProfileMetadataMatchesNativeBaselineFixture() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/vehicle_profile_metadata.json")
        let cases = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [[String: Any]])
        let profiles: [String: (VehicleProfileKind, VehicleProfile)] = [
            "generic_obd2": (.genericObd2, GenericOBD2Profile()),
            "mercedes_eqa250": (.mercedesEqa250, MercedesEQA250Profile()),
            "mercedes_eqa_obdb": (.mercedesEqaObdb, MercedesEQAOBDbProfile()),
            "volkswagen_meb": (.volkswagenMeb, VolkswagenMEBProfile()),
            "hyundai_kia_egmp": (.hyundaiKiaEgmp, HyundaiKiaEGMPProfile()),
            "nissan_leaf_ze1": (.nissanLeafZe1, NissanLeafZE1Profile()),
        ]
        XCTAssertEqual(cases.count, profiles.count)
        for expected in cases {
            let name = try XCTUnwrap(expected["profile"] as? String)
            let (kind, profile) = try XCTUnwrap(profiles[name])
            let config = RustCore.builtInConfiguration(kind)
            let initialization = try XCTUnwrap(expected["initialization_commands"] as? [String])
            let polling = try XCTUnwrap(expected["polling_commands"] as? [String])
            let metricNames = try XCTUnwrap(expected["supported_metrics"] as? [String])
            let expectedMetrics = metricNames.compactMap(TelemetryMetric.init(rawValue:))
            XCTAssertEqual(expectedMetrics.count, metricNames.count, "\(name): unknown expected metric")
            XCTAssertEqual(profile.initializationCommands, initialization, "\(name): initialization")
            XCTAssertEqual(profile.pollingCommands, polling, "\(name): polling")
            XCTAssertEqual(profile.supportedMetrics, Set(expectedMetrics), "\(name): metrics")
            XCTAssertEqual(profile.supportedMetrics.count, metricNames.count, "\(name): dropped metric")
            XCTAssertEqual(profile.batteryUsableCapacityKWh, expected["battery_usable_capacity_kwh"] as? Double, "\(name): usable capacity")
            XCTAssertEqual(profile.estimatedFullRangeKm, expected["estimated_full_range_km"] as? Double, "\(name): range")
            XCTAssertEqual(profile.retainUnverifiedPollingCommands, expected["retain_unverified_polling_commands"] as? Bool, "\(name): retention")
            XCTAssertEqual(config.batteryGrossCapacityKwh, expected["battery_gross_capacity_kwh"] as? Double, "\(name): gross capacity")
            let modules = try XCTUnwrap(expected["diagnostic_modules"] as? [[String: String]])
            XCTAssertEqual(profile.diagnosticModules.count, modules.count, "\(name): module count")
            for (actual, expectedModule) in zip(profile.diagnosticModules, modules) {
                XCTAssertEqual(actual.name, expectedModule["name"])
                XCTAssertEqual(actual.requestHeader, expectedModule["request_header"])
                XCTAssertEqual(actual.responseHeader, expectedModule["response_header"])
            }
            XCTAssertEqual(config.supportedMetrics, metricNames, "\(name): Rust metric baseline")
        }
    }

    func testChargingSessionRules() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/charging_session.json")
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])

        for test in try XCTUnwrap(root["active"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.activeCharging(
                isCharging: test["is_charging"] as? Bool ?? false,
                hasFreshSpeed: test["has_fresh_speed"] as? Bool ?? false,
                speedKmh: test["speed_kmh"] as? Double ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["confirmation"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.chargeStartConfirmed(
                isDemo: test["is_demo"] as? Bool ?? false,
                firstSeenMs: (test["first_seen_ms"] as? NSNumber)?.int64Value ?? 0,
                nowMs: (test["now_ms"] as? NSNumber)?.int64Value ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["energy_increment"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.chargingEnergyIncrement(
                powerKW: test["power_kw"] as? Double ?? 0,
                intervalSeconds: test["interval_seconds"] as? Double ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Double ?? 0, accuracy: 1e-9, name)
        }
        for test in try XCTUnwrap(root["curve_sample"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.curveSampleDue(
                lastSOC: test["last_soc_pct"] as? Double,
                lastAtMs: (test["last_at_ms"] as? NSNumber)?.int64Value,
                soc: test["soc_pct"] as? Double ?? 0,
                nowMs: (test["now_ms"] as? NSNumber)?.int64Value ?? 0,
                minIntervalSeconds: test["min_interval_seconds"] as? Double ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["trivial"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.sessionIsTrivial(
                durationSeconds: test["duration_seconds"] as? Double ?? 0,
                energyKWh: test["energy_kwh"] as? Double ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["battery_temp"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.batteryTempPlausible(test["value"] as? Double ?? .nan)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["range"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.rangePlausible(test["value"] as? Double)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        XCTAssertEqual(RustCore.maxChargingCurveSamples, 720)
    }

    func testTripSessionRules() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/trip_session.json")
        let root = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])

        for test in try XCTUnwrap(root["auto_start"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.tripAutoStart(
                hasFreshSpeed: test["has_fresh_speed"] as? Bool ?? false,
                speedKmh: test["speed_kmh"] as? Double ?? 0,
                hasPowerData: test["has_power_data"] as? Bool ?? false,
                requiresPowerForAutoStart: test["requires_power_for_auto_start"] as? Bool ?? false)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["stationary"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.tripStationary(
                isCharging: test["is_charging"] as? Bool ?? false,
                hasFreshSpeed: test["has_fresh_speed"] as? Bool ?? false,
                speedKmh: test["speed_kmh"] as? Double ?? 0)
            XCTAssertEqual(actual, test["expected"] as? Bool, name)
        }
        for test in try XCTUnwrap(root["countdown"] as? [[String: Any]]) {
            let name = test["name"] as? String ?? ""
            let actual = RustCore.tripCountdownRemaining(
                delaySeconds: (test["delay_seconds"] as? NSNumber)?.intValue ?? 0,
                elapsedSeconds: (test["elapsed_seconds"] as? NSNumber)?.intValue ?? 0)
            XCTAssertEqual(actual, (test["expected"] as? NSNumber)?.intValue, name)
        }
    }
}
