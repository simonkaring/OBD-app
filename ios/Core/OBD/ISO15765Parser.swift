import Foundation

/// ISO 15765-4 (ISO-TP) response cleaning and frame reassembly.
///
/// The logic lives in the shared Rust core (`voltlink-core`); this type keeps the Swift
/// API the app already uses. A second ECU's First Frame cannot clobber another ECU's
/// in-flight multi-frame message, and an out-of-order Consecutive Frame invalidates only
/// that ECU's bucket.
public final class ISO15765Parser: Sendable {
    public init() {}

    /// Cleans raw response from ELM327 adapter (removes headers, spaces, linefeeds, prompt >)
    public func cleanELMResponse(_ raw: String) -> String {
        RustCore.clean(raw)
    }

    /// Assembles multi-line ISO 15765-4 (ISO-TP) CAN frames into a single payload string,
    /// concatenating every responding ECU's payload in arrival order. Kept for existing
    /// call sites; prefer `assembleISOTPPayloads(_:)` when the source ECU matters (e.g.
    /// merging DTCs from multiple modules).
    public func assembleISOTPPayload(_ rawResponse: String) -> String {
        assembleISOTPPayloads(rawResponse).map(\.payload).joined()
    }

    /// CAN identifier bucket for lines carrying no header at all (e.g. `AT H0`).
    public static let headerlessECU = ""

    /// Parses a compact hex string (whitespace is ignored) into bytes. Odd-length or
    /// non-hex input yields an empty array instead of a partially decoded payload.
    public static func hexBytes(_ hex: String) -> [UInt8] {
        RustCore.bytes(hex: hex)
    }

    /// Assembles multi-line ISO 15765-4 (ISO-TP) CAN frames into one reassembled payload
    /// per responding ECU, keyed by the stripped CAN identifier ("7E8", "18DAF159",
    /// "17FE007B"), or `headerlessECU` for lines carrying no CAN ID.
    public func assembleISOTPPayloads(_ rawResponse: String) -> [(ecu: String, payload: String)] {
        RustCore.payloads(rawResponse)
    }
}

extension String {
    /// Locates `marker` in this (already ISO-TP-assembled) hex string and returns every
    /// whole byte after it. Whitespace is ignored and a trailing odd hex digit (shouldn't
    /// normally occur) is dropped; any other non-hex pair yields no bytes. Shared by every
    /// `VehicleProfile`'s decoder so byte extraction isn't reimplemented per profile.
    func hexBytes(after marker: String) -> [UInt8]? {
        RustCore.bytes(hex: self, after: marker)
    }

    /// Same as `hexBytes(after:)`, but requires (and returns) at least `count` bytes.
    func hexBytes(after marker: String, count: Int) -> [UInt8]? {
        guard let bytes = hexBytes(after: marker), bytes.count >= count else { return nil }
        return Array(bytes.prefix(count))
    }

    /// Single-byte convenience for `hexBytes(after:count:)`.
    func hexByte(after marker: String) -> UInt8? {
        hexBytes(after: marker, count: 1)?.first
    }
}
