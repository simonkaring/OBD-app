import Foundation

/// One fault-memory record read with UDS service `0x19` (ReadDTCInformation).
///
/// A UDS fault is three bytes: the two-byte SAE J2012 code plus a failure-type byte.
/// Mercedes-Benz prints exactly that record in its own bulletins — `P154B00` is
/// `15 4B 00`, `B183301` is `98 33 01` — so rendering the three bytes is enough to
/// reproduce a Mercedes identifier without any proprietary table.
public struct UDSDiagnosticTroubleCode: Sendable, Hashable, Codable {
    /// SAE J2012 notation for the first two bytes, e.g. `P0DE6` or `B1833`.
    public let saeCode: String
    /// Third byte: what failed (short to ground, open circuit, internal failure, ...).
    public let failureType: UInt8
    /// ISO 14229 status byte as reported by the module.
    public let status: UInt8

    /// The identifier as a technician reads it, e.g. `B1833-01`.
    public var code: String { "\(saeCode)-\(String(format: "%02X", failureType))" }

    public init(saeCode: String, failureType: UInt8, status: UInt8) {
        self.saeCode = saeCode
        self.failureType = failureType
        self.status = status
    }
}

/// A module that stores its own fault memory behind UDS `19 02`.
///
/// UDS `19` is physical-addressed: each module needs its own request header and
/// answers on its own response header, unlike the functional Mode 03 broadcast.
public struct DiagnosticModule: Sendable, Hashable, Identifiable {
    public let name: String
    public let requestHeader: String
    public let responseHeader: String

    public var id: String { "\(requestHeader)->\(responseHeader)" }

    public init(name: String, requestHeader: String, responseHeader: String) {
        self.name = name
        self.requestHeader = requestHeader
        self.responseHeader = responseHeader
    }
}

public enum UDSDiagnostics {
    /// `reportDTCByStatusMask` with every status bit set. Some modules reject `FF`
    /// and only accept a narrower mask.
    public static let readDTCByStatusMask = "1902FF"
    /// Confirmed codes only; the fallback when a module rejects the `FF` mask.
    public static let readConfirmedDTCs = "190208"
    /// `reportSupportedDTC`; a positive answer proves the module implements `0x19`.
    public static let supportedDTCs = "190A"

    /// Decodes a `59 02 <availabilityMask> [3-byte DTC + status]...` payload.
    /// Returns `nil` for anything that is not a positive `19 02` response, and an
    /// empty array for a positive response that stores no faults.
    public static func codes(fromPayload payload: String) -> [UDSDiagnosticTroubleCode]? {
        RustCore.udsCodes(payload: payload)?.map {
            UDSDiagnosticTroubleCode(saeCode: $0.saeCode, failureType: $0.failureType, status: $0.status)
        }
    }

    /// The negative response code when the module answered `7F 19 xx`, else `nil`.
    public static func negativeResponseCode(fromPayload payload: String) -> UInt8? {
        RustCore.udsNRC(payload: payload)
    }

    /// Two-byte SAE notation: bits 7-6 pick the letter, the rest are the four digits.
    public static func saeCode(first: UInt8, second: UInt8) -> String {
        RustCore.udsCode(first: first, second: second)
    }

    /// Text for the ISO 14229 / SAE J2012 failure-type byte. Only the values defined by
    /// the standard are translated; Mercedes uses its own high values (`FA`, `FC`, ...),
    /// which stay visibly manufacturer-defined instead of being guessed.
    public static func failureTypeDescription(_ failureType: UInt8) -> String {
        RustCore.udsFailureDescription(failureType)
    }

    /// Names of the status bits that are set, in bit order.
    public static func statusDescriptions(_ status: UInt8) -> [String] {
        RustCore.udsStatusFlags(status)
    }
}
