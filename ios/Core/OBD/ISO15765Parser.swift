import Foundation

public final class ISO15765Parser: Sendable {
    public init() {}

    /// Cleans raw response from ELM327 adapter (removes headers, spaces, linefeeds, prompt >)
    public func cleanELMResponse(_ raw: String) -> String {
        let text = raw.replacingOccurrences(of: ">", with: "")
            .replacingOccurrences(of: "\r", with: "\n")
            .replacingOccurrences(of: "SEARCHING...", with: "")
            .replacingOccurrences(of: "BUS INIT...", with: "")
            .replacingOccurrences(of: "STOPPED", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        let lines = text.components(separatedBy: .newlines).filter { !$0.isEmpty }
        return lines.joined(separator: "\n")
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
        let result = nativeHexBytes(hex)
        CoreShadow.compare("hexBytes", input: hex, native: result) { RustCore.bytes(hex: hex) }
        return result
    }

    fileprivate static func nativeHexBytes(_ hex: String) -> [UInt8] {
        let clean = hex.replacingOccurrences(of: " ", with: "")
            .replacingOccurrences(of: "\r", with: "")
            .replacingOccurrences(of: "\n", with: "")
        guard clean.count % 2 == 0 else { return [] }

        var bytes: [UInt8] = []
        var index = clean.startIndex
        while index < clean.endIndex {
            let nextIndex = clean.index(index, offsetBy: 2)
            guard let byte = UInt8(clean[index..<nextIndex], radix: 16) else { return [] }
            bytes.append(byte)
            index = nextIndex
        }
        return bytes
    }

    private struct Bucket {
        var payloadHex = ""
        var multiFrameStart: Int?
        var multiFrameHexLength: Int?
        var expectedSeq: Int?
        var isInvalid = false
    }

    /// Assembles multi-line ISO 15765-4 (ISO-TP) CAN frames into one reassembled payload
    /// per responding ECU, keyed by the stripped CAN identifier ("7E8", "18DAF159",
    /// "17FE007B"), or `headerlessECU` for lines carrying no CAN ID. A second ECU's First
    /// Frame no longer clobbers another ECU's in-flight multi-frame message, and an
    /// out-of-order Consecutive Frame invalidates only that ECU's bucket.
    public func assembleISOTPPayloads(_ rawResponse: String) -> [(ecu: String, payload: String)] {
        let result = nativeAssembleISOTPPayloads(rawResponse)
        CoreShadow.compare("assembleISOTPPayloads", input: rawResponse, native: result.map { "\($0.ecu)=\($0.payload)" }) {
            RustCore.payloads(rawResponse).map { "\($0.ecu)=\($0.payload)" }
        }
        return result
    }

    private func nativeAssembleISOTPPayloads(_ rawResponse: String) -> [(ecu: String, payload: String)] {
        let cleanText = cleanELMResponse(rawResponse)
        let lines = cleanText.components(separatedBy: .newlines)

        var buckets: [String: Bucket] = [:]
        var order: [String] = []

        for line in lines {
            let tokens = line.split(whereSeparator: \.isWhitespace).map(String.init)
            guard !tokens.isEmpty else { continue }

            // Check if headers are included, either 11-bit (e.g. 7E8 06 41 0D ...) or
            // 29-bit ISO 15765-4 extended addressing (e.g. 18 DA F1 59 05 62 01 0A ...,
            // used by the Mercedes UDS gateway's physical/functional addressing).
            var hexTokens = tokens
            var ecuKey = Self.headerlessECU
            if tokens.count >= 4, ["18", "19"].contains(tokens[0].uppercased()),
                tokens[1...3].allSatisfy({ $0.count == 2 && Int($0, radix: 16) != nil })
            {
                hexTokens = Array(tokens.dropFirst(4))
                ecuKey = tokens[0...3].joined().uppercased()
            } else if let first = tokens.first, first.count == 3 || first.count == 8,
                Int(first, radix: 16) != nil
            {
                // 3 hex chars = 11-bit CAN ID (7E8); 8 hex chars = a 29-bit ID printed as one
                // token, which is what `AT CAF 0` yields (e.g. VW MEB's 17FE007B).
                hexTokens = Array(tokens.dropFirst())
                ecuKey = first.uppercased()
            }

            // Headerless non-hex lines are adapter chatter, not CAN frames.
            if ecuKey == Self.headerlessECU,
                let first = hexTokens.first, UInt8(first, radix: 16) == nil
            {
                continue
            }

            if buckets[ecuKey] == nil {
                buckets[ecuKey] = Bucket()
                order.append(ecuKey)
            }

            guard !buckets[ecuKey]!.isInvalid else { continue }
            guard !hexTokens.isEmpty,
                hexTokens.allSatisfy({ token in
                    token.utf8.count == 2
                        && token.utf8.allSatisfy {
                            (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0)
                        }
                }),
                let firstByte = UInt8(hexTokens[0], radix: 16)
            else {
                buckets[ecuKey]!.isInvalid = true
                continue
            }

            let frameType = (firstByte & 0xF0) >> 4
            // Only CFs (or payload-free flow control) may follow an unfinished FF.
            guard buckets[ecuKey]!.expectedSeq == nil || frameType == 2 || frameType == 3 else {
                buckets[ecuKey]!.isInvalid = true
                continue
            }

            switch frameType {
            case 0:  // Single Frame (0x0N length)
                let length = Int(firstByte & 0x0F)
                guard (1...7).contains(length), hexTokens.count >= 1 + length else {
                    buckets[ecuKey]!.isInvalid = true
                    continue
                }
                buckets[ecuKey]!.payloadHex += hexTokens[1...length].joined()

            case 1:  // First Frame (0x1N NN) — 12-bit total message length
                guard hexTokens.count > 2, let lowLength = UInt8(hexTokens[1], radix: 16) else {
                    buckets[ecuKey]!.isInvalid = true
                    continue
                }
                let totalLength = (Int(firstByte & 0x0F) << 8) | Int(lowLength)
                guard totalLength > hexTokens.count - 2 else {
                    buckets[ecuKey]!.isInvalid = true
                    continue
                }
                buckets[ecuKey]!.multiFrameStart = buckets[ecuKey]!.payloadHex.count
                buckets[ecuKey]!.multiFrameHexLength = totalLength * 2
                buckets[ecuKey]!.expectedSeq = 1
                buckets[ecuKey]!.payloadHex += hexTokens.dropFirst(2).joined()

            case 2:  // Consecutive Frame (0x2N sequence index)
                guard let expected = buckets[ecuKey]!.expectedSeq,
                    let start = buckets[ecuKey]!.multiFrameStart,
                    let length = buckets[ecuKey]!.multiFrameHexLength,
                    Int(firstByte & 0x0F) == expected & 0x0F,
                    hexTokens.count > 1
                else {
                    buckets[ecuKey]!.isInvalid = true
                    continue
                }
                buckets[ecuKey]!.expectedSeq = expected + 1
                buckets[ecuKey]!.payloadHex += hexTokens.dropFirst(1).joined()
                if buckets[ecuKey]!.payloadHex.count >= start + length {
                    // Trim final-frame padding now, so a later message cannot fill a gap.
                    buckets[ecuKey]!.payloadHex = String(buckets[ecuKey]!.payloadHex.prefix(start + length))
                    buckets[ecuKey]!.multiFrameStart = nil
                    buckets[ecuKey]!.multiFrameHexLength = nil
                    buckets[ecuKey]!.expectedSeq = nil
                }

            case 3:  // Flow Control (0x30 CTS / 0x31 wait / 0x32 abort) — carries no payload
                continue

            default:
                buckets[ecuKey]!.payloadHex += hexTokens.joined()
            }
        }

        return order.compactMap { key -> (ecu: String, payload: String)? in
            guard let bucket = buckets[key], !bucket.isInvalid, bucket.expectedSeq == nil,
                !bucket.payloadHex.isEmpty
            else { return nil }
            return (ecu: key, payload: bucket.payloadHex)
        }
    }
}

extension String {
    /// Locates `marker` in this (already ISO-TP-assembled) hex string and returns every
    /// whole byte after it. Whitespace is ignored and a trailing odd hex digit (shouldn't
    /// normally occur) is dropped; any other non-hex pair yields no bytes. Shared by every
    /// `VehicleProfile`'s decoder so byte extraction isn't reimplemented per profile.
    func hexBytes(after marker: String) -> [UInt8]? {
        let result = nativeHexBytes(after: marker)
        CoreShadow.compare("hexBytesAfter", input: "\(self) | \(marker)", native: result) {
            RustCore.bytes(hex: self, after: marker)
        }
        return result
    }

    private func nativeHexBytes(after marker: String) -> [UInt8]? {
        // The marker must start on a byte boundary: a plain substring search would match
        // "62F190" inside "A62F190B" at half a byte and shift every value by one byte.
        var index = startIndex
        while distance(from: index, to: endIndex) >= marker.count {
            if self[index...].hasPrefix(marker) {
                let suffix = self[self.index(index, offsetBy: marker.count)...].filter { !$0.isWhitespace }
                return ISO15765Parser.nativeHexBytes(String(suffix.prefix(suffix.count - suffix.count % 2)))
            }
            index = self.index(index, offsetBy: 2)
        }
        return nil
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
