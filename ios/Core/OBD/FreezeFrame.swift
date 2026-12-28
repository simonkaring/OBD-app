import Foundation

/// One SAE J1979 Mode 02 ("freeze frame") signal: the conditions an ECU recorded at the
/// moment it stored a fault code.
///
/// Only the small, widely supported set below is queried. Adapters without Mode 02 support,
/// and ECUs that do not store a frame, simply return no data and the signal is skipped rather
/// than surfacing an error alongside an otherwise successful scan. The metadata, decoding and
/// parsing live in the shared Rust core.
public enum FreezeFrameSignal: String, CaseIterable, Sendable {
    case engineLoad
    case coolantTemp
    case rpm
    case speed
    case intakeAirTemp
    case throttlePosition
    case fuelLevel
    case controlModuleVoltage

    private var kind: FreezeFrameSignalKind {
        switch self {
        case .engineLoad: return .engineLoad
        case .coolantTemp: return .coolantTemp
        case .rpm: return .rpm
        case .speed: return .speed
        case .intakeAirTemp: return .intakeAirTemp
        case .throttlePosition: return .throttlePosition
        case .fuelLevel: return .fuelLevel
        case .controlModuleVoltage: return .controlModuleVoltage
        }
    }

    public var pid: UInt8 { RustCore.freezeFrameSignalPid(kind) }

    public var label: String { RustCore.freezeFrameSignalLabel(kind) }

    public var unit: String? { RustCore.freezeFrameSignalUnit(kind) }

    /// The Mode 02 request for frame 0, e.g. `020D00` for vehicle speed.
    public var command: String { RustCore.freezeFrameSignalCommand(kind) }

    /// Decodes one frame using the SAE J1979 scaling for the PID.
    public func decode(_ bytes: [UInt8]) -> Double? {
        RustCore.freezeFrameSignalDecode(kind, bytes: bytes)
    }

    /// Renders a decoded value for the diagnostic sheet, e.g. `"42 km/h"`.
    public func display(_ value: Double) -> String {
        RustCore.freezeFrameSignalDisplay(kind, value: value)
    }

    /// Extracts this signal from a raw ELM327 Mode 02 response. Returns nil when the ECU
    /// answered with a negative response, `NO DATA`, or a frame other than frame 0.
    public func parse(rawResponse: String) -> Double? {
        RustCore.freezeFrameSignalParse(kind, rawResponse: rawResponse)
    }

    /// Frame values in the stable order the UI renders, labelled by signal.
    public static func orderedValues(from frames: [String: String]) -> [(label: String, value: String)] {
        RustCore.freezeFrameSignalOrderedValues(frames).map { (label: $0.label, value: $0.value) }
    }
}
