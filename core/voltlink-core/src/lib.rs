//! VoltLink shared core: pure, I/O-free logic called from the iOS and Android apps
//! through UniFFI. Native code owns BLE, timing, persistence and UI.

mod abrp_expr;
mod isotp;

uniffi::setup_scaffolding!();

/// One responding ECU's reassembled ISO-TP payload as compact uppercase-preserving hex.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct EcuPayload {
    pub ecu: String,
    pub payload: String,
}

#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Removes the prompt, line endings and adapter chatter from a raw ELM327 response.
#[uniffi::export]
pub fn clean_elm_response(raw: String) -> String {
    isotp::clean_elm_response(&raw)
}

/// Reassembles ISO-TP frames into one payload per responding ECU, in arrival order.
#[uniffi::export]
pub fn assemble_isotp_payloads(raw: String) -> Vec<EcuPayload> {
    isotp::assemble_payloads(&raw)
}

/// Compact hex to bytes; odd-length or non-hex input yields an empty array.
#[uniffi::export]
pub fn hex_bytes(hex: String) -> Vec<u8> {
    isotp::hex_bytes(&hex)
}

/// Whole bytes after `marker`, which must start on a byte boundary; `None` if absent.
#[uniffi::export]
pub fn hex_bytes_after(hex: String, marker: String) -> Option<Vec<u8>> {
    isotp::hex_bytes_after(&hex, &marker)
}

/// ABRP spreadsheet-column token to byte index: A..Z = 0..25, AA.. = 26...
#[uniffi::export]
pub fn abrp_byte_index(token: String) -> Option<u32> {
    abrp_expr::byte_index(&token).map(|index| index as u32)
}

/// Evaluates an ABRP PID equation against response bytes; `None` when it cannot.
#[uniffi::export]
pub fn abrp_evaluate(equation: String, bytes: Vec<u8>) -> Option<f64> {
    abrp_expr::evaluate(&equation, &bytes)
}
