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
}
