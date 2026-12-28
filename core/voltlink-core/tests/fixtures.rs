//! Runs the shared fixture corpus in `core/fixtures/`. The iOS and Android parity tests
//! read the same files, so these cases are the spec for all three implementations.

use serde::Deserialize;
use voltlink_core::{
    ChargingCurvePoint, EcuPayload, abrp_evaluate, assemble_isotp_payloads,
    charging_observed_taper_slope, charging_projected_power_kw, charging_seconds_to_target,
    clean_elm_response, hex_bytes, hex_bytes_after,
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

#[derive(Deserialize, Clone, Copy)]
struct CurvePoint {
    soc_pct: f64,
    power_kw: f64,
}

impl CurvePoint {
    fn point(self) -> ChargingCurvePoint {
        ChargingCurvePoint {
            soc_pct: self.soc_pct,
            power_kw: self.power_kw,
        }
    }
}

#[derive(Deserialize)]
struct SecondsToTargetCase {
    name: String,
    current_soc: f64,
    target_soc: f64,
    current_power_kw: f64,
    capacity_kwh: f64,
    observed_curve: Vec<CurvePoint>,
    expected: Option<f64>,
}

#[derive(Deserialize)]
struct ProjectedPowerCase {
    name: String,
    soc: f64,
    current_soc: f64,
    current_power_kw: f64,
    observed_curve: Vec<CurvePoint>,
    expected: f64,
}

#[derive(Deserialize)]
struct TaperSlopeCase {
    name: String,
    observed_curve: Vec<CurvePoint>,
    expected: Option<f64>,
}

#[derive(Deserialize)]
struct ChargingTimeFixture {
    seconds_to_target: Vec<SecondsToTargetCase>,
    projected_power: Vec<ProjectedPowerCase>,
    observed_taper_slope: Vec<TaperSlopeCase>,
}

fn assert_close(actual: Option<f64>, expected: Option<f64>, tolerance: f64, name: &str) {
    match (actual, expected) {
        (Some(a), Some(e)) => assert!((a - e).abs() <= tolerance, "{name}: {a} != {e}"),
        (a, e) => assert_eq!(a, e, "{name}"),
    }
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

#[test]
fn charging_time_estimator() {
    let path = format!(
        "{}/../fixtures/charging_time_estimator.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: ChargingTimeFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in fixture.seconds_to_target {
        let curve: Vec<ChargingCurvePoint> =
            case.observed_curve.iter().map(|p| p.point()).collect();
        let actual = charging_seconds_to_target(
            case.current_soc,
            case.target_soc,
            case.current_power_kw,
            case.capacity_kwh,
            curve,
        );
        assert_close(actual, case.expected, 1e-6, &case.name);
    }

    for case in fixture.projected_power {
        let curve: Vec<ChargingCurvePoint> =
            case.observed_curve.iter().map(|p| p.point()).collect();
        let actual =
            charging_projected_power_kw(case.soc, case.current_soc, case.current_power_kw, curve);
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }

    for case in fixture.observed_taper_slope {
        let curve: Vec<ChargingCurvePoint> =
            case.observed_curve.iter().map(|p| p.point()).collect();
        let actual = charging_observed_taper_slope(curve);
        assert_close(actual, case.expected, 1e-9, &case.name);
    }
}
