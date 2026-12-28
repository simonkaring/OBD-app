import Foundation
import os

/// Shadow comparison against the shared Rust core (voltlink-core) during its rollout.
///
/// Debug builds run the Rust implementation next to the Swift one and log any
/// disagreement; the Swift result stays authoritative. Release builds never call Rust.
/// Filter Console.app (or `log stream`) on subsystem `voltlink`, category `core-shadow`,
/// and turn every reported input into a `core/fixtures` case.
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
