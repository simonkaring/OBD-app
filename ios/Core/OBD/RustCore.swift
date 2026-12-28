import Foundation

/// Plain Swift face of the generated voltlink-core bindings.
///
/// The generated free functions share names with members such as
/// `ISO15765Parser.hexBytes`, which would shadow them, and use UniFFI's own value types.
/// Call Rust through this enum from app code.
enum RustCore {
    static func clean(_ raw: String) -> String {
        cleanElmResponse(raw: raw)
    }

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
