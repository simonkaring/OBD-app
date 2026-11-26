import Foundation
import XCTest

@testable import VoltLinkEngine

/// Runs the shared `core/fixtures` corpus against both the Swift implementation and the
/// Rust core (voltlink-core). Each case must give the expected value on both, so a
/// failure names the case and the side that drifted.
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

    private func cases<T: Decodable>(_ file: String) throws -> [T] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("../core/fixtures/\(file)")
        return try JSONDecoder().decode([T].self, from: Data(contentsOf: url))
    }

    func testCoreLoads() {
        XCTAssertFalse(coreVersion().isEmpty)
    }

    func testISOTP() throws {
        let parser = ISO15765Parser()
        for test in try cases("isotp.json") as [ISOTPCase] {
            let expected = test.expected.map { "\($0.ecu)=\($0.payload)" }
            XCTAssertEqual(parser.assembleISOTPPayloads(test.raw).map { "\($0.ecu)=\($0.payload)" }, expected, "swift: \(test.name)")
            XCTAssertEqual(RustCore.payloads(test.raw).map { "\($0.ecu)=\($0.payload)" }, expected, "rust: \(test.name)")
        }
    }

    func testHexBytes() throws {
        for test in try cases("hex_bytes.json") as [HexCase] {
            XCTAssertEqual(ISO15765Parser.hexBytes(test.hex), test.expected, "swift: \(test.name)")
            XCTAssertEqual(RustCore.bytes(hex: test.hex), test.expected, "rust: \(test.name)")
        }
    }

    func testHexBytesAfter() throws {
        for test in try cases("hex_bytes_after.json") as [HexAfterCase] {
            XCTAssertEqual(test.hex.hexBytes(after: test.marker), test.expected, "swift: \(test.name)")
            XCTAssertEqual(RustCore.bytes(hex: test.hex, after: test.marker), test.expected, "rust: \(test.name)")
        }
    }

    func testABRPEvaluate() throws {
        for test in try cases("abrp_expr.json") as [ABRPCase] {
            let results = [
                ("swift", ABRPGenericVehicleProfile.nativeEvaluate(equation: test.equation, bytes: test.bytes)),
                ("rust", RustCore.abrp(test.equation, bytes: test.bytes)),
            ]
            for (side, actual) in results {
                if let expected = test.expected, let actual {
                    XCTAssertEqual(actual, expected, accuracy: 1e-9, "\(side): \(test.name)")
                } else {
                    XCTAssertEqual(actual, test.expected, "\(side): \(test.name)")
                }
            }
        }
    }
}
