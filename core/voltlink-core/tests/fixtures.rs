//! Runs the shared fixture corpus in `core/fixtures/`. The iOS and Android parity tests
//! read the same files, so these cases are the spec for all three implementations.

use serde::Deserialize;
use voltlink_core::{
    EcuPayload, abrp_evaluate, assemble_isotp_payloads, clean_elm_response, hex_bytes,
    hex_bytes_after,
};

fn load<T: for<'de> Deserialize<'de>>(name: &str) -> Vec<T> {
    let path = format!("{}/../fixtures/{name}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

#[derive(Deserialize)]
struct Payload {
    ecu: String,
    payload: String,
}

#[derive(Deserialize)]
struct IsoTpCase {
    name: String,
    raw: String,
    expected: Vec<Payload>,
}

#[derive(Deserialize)]
struct CleanCase {
    name: String,
    raw: String,
    expected: String,
}

#[derive(Deserialize)]
struct HexAfterCase {
    name: String,
    hex: String,
    marker: String,
    expected: Option<Vec<u8>>,
}

#[derive(Deserialize)]
struct HexCase {
    name: String,
    hex: String,
    expected: Vec<u8>,
}

#[derive(Deserialize)]
struct AbrpCase {
    name: String,
    equation: String,
    bytes: Vec<u8>,
    expected: Option<f64>,
}

#[test]
fn isotp() {
    for case in load::<IsoTpCase>("isotp.json") {
        let expected: Vec<EcuPayload> = case
            .expected
            .into_iter()
            .map(|p| EcuPayload {
                ecu: p.ecu,
                payload: p.payload,
            })
            .collect();
        assert_eq!(assemble_isotp_payloads(case.raw), expected, "{}", case.name);
    }
}

#[test]
fn clean_response() {
    for case in load::<CleanCase>("clean_elm_response.json") {
        assert_eq!(clean_elm_response(case.raw), case.expected, "{}", case.name);
    }
}

#[test]
fn hex_after() {
    for case in load::<HexAfterCase>("hex_bytes_after.json") {
        assert_eq!(
            hex_bytes_after(case.hex, case.marker),
            case.expected,
            "{}",
            case.name
        );
    }
}

#[test]
fn hex() {
    for case in load::<HexCase>("hex_bytes.json") {
        assert_eq!(hex_bytes(case.hex), case.expected, "{}", case.name);
    }
}

#[test]
fn abrp() {
    for case in load::<AbrpCase>("abrp_expr.json") {
        let actual = abrp_evaluate(case.equation, case.bytes);
        match (actual, case.expected) {
            (Some(a), Some(e)) => assert!((a - e).abs() < 1e-9, "{}: {a} != {e}", case.name),
            (a, e) => assert_eq!(a, e, "{}", case.name),
        }
    }
}
