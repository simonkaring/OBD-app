//! Diagnostic trouble code decoding shared by iOS and Android.
//!
//! Mode 03/07 responses are broadcast on a CAN ID and reassembled per ECU by `isotp`;
//! this module turns each payload into SAE J2012 codes. UDS `0x19` fault memory uses a
//! physical request per module and carries a failure-type byte plus an ISO 14229 status
//! byte; the platform side still looks up descriptions and renders the UI.

use crate::isotp;

/// Marker texts that mean the adapter or ECU refused or did not answer a request.
const FAILURE_MARKERS: &[&str] = &["NO DATA", "ERROR", "?", "STOPPED", "UNABLE TO CONNECT"];

/// One fault-memory record read with UDS service `0x19` (ReadDTCInformation).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct UdsDtc {
    /// SAE J2012 notation for the first two bytes, e.g. `P0DE6`.
    pub sae_code: String,
    /// Third byte: what failed (short to ground, open circuit, ...).
    pub failure_type: u8,
    /// ISO 14229 status byte as reported by the module.
    pub status: u8,
}

/// True when an adapter response is empty or reports an error/negative response.
pub fn is_failure_response(raw: &str) -> bool {
    let upper = raw.to_uppercase();
    if upper.trim().is_empty() {
        return true;
    }
    if FAILURE_MARKERS.iter().any(|marker| upper.contains(marker)) {
        return true;
    }
    let starts_with_negative = |text: &str| {
        let compact: String = text.chars().filter(|c| !c.is_whitespace()).collect();
        compact.starts_with("7F03") || compact.starts_with("7F07") || compact.starts_with("7F04")
    };
    starts_with_negative(&upper)
        || isotp::assemble_payloads(raw)
            .iter()
            .any(|payload| starts_with_negative(&payload.payload))
}

/// True when every payload starting with `service_byte` has a count byte and all counted
/// DTC byte pairs.
pub fn buckets_valid(hex: &str, service_byte: u8) -> bool {
    let payloads = isotp::assemble_payloads(hex);
    let responses: Vec<Vec<u8>> = payloads
        .iter()
        .map(|p| isotp::hex_bytes(&p.payload))
        .filter(|bytes| bytes.first() == Some(&service_byte))
        .collect();
    !responses.is_empty()
        && responses
            .iter()
            .all(|bytes| bytes.len() >= 2 && bytes.len() >= 2 + bytes[1] as usize * 2)
}

/// DTC codes from one assembled payload, in arrival order.
fn codes_from_payload(payload: &str, service_byte: u8) -> Vec<String> {
    let bytes = isotp::hex_bytes(payload);
    let Some(service_index) = bytes.iter().position(|byte| *byte == service_byte) else {
        return Vec::new();
    };
    if service_index + 1 >= bytes.len() {
        return Vec::new();
    }

    let count = bytes[service_index + 1] as usize;
    let mut results = Vec::new();
    let mut index = service_index + 2;
    let mut parsed = 0;
    while parsed < count && index + 1 < bytes.len() {
        let first = bytes[index];
        let second = bytes[index + 1];
        index += 2;
        parsed += 1;
        if first == 0 && second == 0 {
            continue;
        }
        results.push(mode_code(first, second));
    }
    results
}

/// SAE J2012 code for a two-byte Mode 03/07 DTC pair, e.g. `P0A80`.
fn mode_code(first: u8, second: u8) -> String {
    let letter = match (first & 0xC0) >> 6 {
        0 => 'P',
        1 => 'C',
        2 => 'B',
        _ => 'U',
    };
    format!(
        "{letter}{:X}{:X}{:X}{:X}",
        (first & 0x30) >> 4,
        first & 0x0F,
        (second & 0xF0) >> 4,
        second & 0x0F
    )
}

/// DTC codes from every responding ECU's payload, deduped by code in arrival order.
pub fn parse_response(hex: &str, service_byte: u8) -> Vec<String> {
    let mut results: Vec<String> = Vec::new();
    for payload in isotp::assemble_payloads(hex) {
        for code in codes_from_payload(&payload.payload, service_byte) {
            if !results.contains(&code) {
                results.push(code);
            }
        }
    }
    results
}

/// Decodes a `59 02 <availabilityMask> [3-byte DTC + status]...` payload.
/// `None` for anything that is not a positive `19 02` response, `Some(empty)` for a
/// positive response that stores no faults.
pub fn uds_codes(payload: &str) -> Option<Vec<UdsDtc>> {
    let bytes = isotp::hex_bytes(payload);
    if bytes.len() < 3 || bytes[0] != 0x59 || bytes[1] != 0x02 {
        return None;
    }
    let mut records = Vec::new();
    let mut index = 3; // skip the DTC status availability mask
    while index + 3 < bytes.len() {
        records.push(UdsDtc {
            sae_code: uds_sae_code(bytes[index], bytes[index + 1]),
            failure_type: bytes[index + 2],
            status: bytes[index + 3],
        });
        index += 4;
    }
    Some(records)
}

/// Negative response code when a module answered `7F 19 xx`, else `None`.
pub fn uds_negative_response_code(payload: &str) -> Option<u8> {
    let bytes = isotp::hex_bytes(payload);
    if bytes.len() >= 3 && bytes[0] == 0x7F && bytes[1] == 0x19 {
        Some(bytes[2])
    } else {
        None
    }
}

/// Two-byte SAE notation: bits 7-6 pick the letter, the rest are four hex digits.
pub fn uds_sae_code(first: u8, second: u8) -> String {
    let letter = match (first & 0xC0) >> 6 {
        0 => 'P',
        1 => 'C',
        2 => 'B',
        _ => 'U',
    };
    let digits = ((first & 0x3F) as u16) << 8 | second as u16;
    format!("{letter}{digits:04X}")
}

/// Text for the ISO 14229 / SAE J2012 failure-type byte.
pub fn uds_failure_type_description(failure_type: u8) -> String {
    match failure_type {
        0x00 => "No sub-type information".to_string(),
        0x01 => "General electrical failure".to_string(),
        0x02 => "General signal failure".to_string(),
        0x04 => "System internal failure".to_string(),
        0x08 => "System programming failure".to_string(),
        0x09 => "Algorithm-based failure".to_string(),
        0x0A => "Calibration or software failure".to_string(),
        0x11 => "Circuit short to ground".to_string(),
        0x12 => "Circuit short to battery".to_string(),
        0x13 => "Circuit open".to_string(),
        0x1C => "Component internal failure".to_string(),
        0x51 => "Not programmed".to_string(),
        0x92 => "Performance or incorrect operation".to_string(),
        other => format!("Manufacturer-defined sub-type 0x{other:02X}"),
    }
}

/// Names of the status bits that are set, in bit order.
pub fn uds_status_descriptions(status: u8) -> Vec<String> {
    let bits = [
        "Test failed",
        "Failed this operation cycle",
        "Pending",
        "Confirmed",
        "Not completed since last clear",
        "Failed since last clear",
        "Not completed this operation cycle",
        "Warning lamp requested",
    ];
    let set: Vec<String> = bits
        .iter()
        .enumerate()
        .filter(|(index, _)| status & (1 << index) != 0)
        .map(|(_, name)| name.to_string())
        .collect();
    if set.is_empty() {
        vec!["No status flags set".to_string()]
    } else {
        set
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mode_code_formats_prefix_and_digits() {
        assert_eq!(mode_code(0x0A, 0x80), "P0A80");
        assert_eq!(mode_code(0x40, 0x12), "C0012");
        assert_eq!(mode_code(0x91, 0x23), "B1123");
        assert_eq!(mode_code(0xC1, 0x00), "U0100");
    }

    #[test]
    fn negative_service_only_fails_when_it_starts_a_payload() {
        assert!(is_failure_response("7F 03 12\r>"));
        assert!(is_failure_response("7E8 03 7F 04 22\r>"));
        assert!(!is_failure_response("43 01 7F 03\r>"));
    }

    #[test]
    fn uds_codes_skip_availability_mask_and_padding() {
        let records = uds_codes("590209 0DE6112F 154B0024").unwrap();
        assert_eq!(records.len(), 2);
        assert_eq!(records[0].sae_code, "P0DE6");
        assert_eq!(records[0].failure_type, 0x11);
        assert_eq!(records[0].status, 0x2F);
        assert_eq!(records[1].sae_code, "P154B");
        assert_eq!(records[1].failure_type, 0x00);
        assert_eq!(records[1].status, 0x24);
        assert_eq!(uds_codes("590209").unwrap().len(), 0);
        assert_eq!(uds_codes("7F1931"), None);
    }
}
