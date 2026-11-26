import Foundation
import os

/// Shadow comparison against the shared Rust core (voltlink-core) during its rollout.
///
/// Debug builds run the Rust implementation next to the Swift one and log any
/// disagreement; the Swift result stays authoritative. Release builds never call Rust.
/// Filter Console.app (or `log stream`) on subsystem `voltlink`, category `core-shadow`,
/// and turn every reported input into a `core/fixtures` case.
/// voltlink-core entry points under names that the native types' own members
/// (`hexBytes`, `evaluate`, ...) cannot shadow, and in plain Swift value types.
enum RustCore {
    static func payloads(_ raw: String) -> [(ecu: String, payload: String)] {
        assembleIsotpPayloads(raw: raw).map { (ecu: $0.ecu, payload: $0.payload) }
    }

    static func bytes(hex: String) -> [UInt8] {
        [UInt8](hexBytes(hex: hex))
    }

    static func bytes(hex: String, after marker: String) -> [UInt8]? {
        hexBytesAfter(hex: hex, marker: marker).map { [UInt8]($0) }
    }

    static func abrp(_ equation: String, bytes: [UInt8]) -> Double? {
        abrpEvaluate(equation: equation, bytes: Data(bytes))
    }
}

enum CoreShadow {
    private static let logger = Logger(subsystem: "voltlink", category: "core-shadow")

    static func compare<T: Equatable>(
        _ name: String, input: @autoclosure () -> String, native: T, rust: () -> T
    ) {
        #if DEBUG
        let shadow = rust()
        guard shadow != native else { return }
        let quoted = input().replacingOccurrences(of: "\r", with: "\\r")
            .replacingOccurrences(of: "\n", with: "\\n")
        let message = "\(name) mismatch input=\"\(quoted)\" native=\(native) rust=\(shadow)"
        logger.error("\(message, privacy: .public)")
        #endif
    }
}
