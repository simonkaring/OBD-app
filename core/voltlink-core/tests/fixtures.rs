//! Runs the shared fixture corpus in `core/fixtures/`. The iOS and Android parity tests
//! read the same files, so these cases are the spec for all three implementations.

use serde::Deserialize;
use voltlink_core::{
    ChargingCurvePoint, ChargingExportData, ChargingPowerOutcome, CommunityContributionEntry,
    CommunityContributionMetric, CommunityMetric, DemoScenarioKind, DemoSimulationState,
    DistanceSystem, EcuPayload, FreezeFrameOrderedValue, FreezeFrameSignalKind, PowerScale,
    TelemetryCheck, TemperatureScale, TripExportData, TripExportSample, TripHistoryEntry,
    VehicleCatalogModel, abrp_evaluate, assemble_isotp_payloads, charging_average_power_kw,
    charging_battery_temp_plausible, charging_confirmation_ready, charging_curve_max_samples,
    charging_curve_sample_due, charging_energy_increment_kwh, charging_export_csv,
    charging_export_filename, charging_is_actively_charging, charging_observed_taper_slope,
    charging_power_update, charging_projected_power_kw, charging_range_plausible,
    charging_seconds_to_target, charging_session_is_trivial, clean_elm_response,
    community_cleaned_response, community_contribution_json, community_current_schema_version,
    community_is_failure_response, community_maximum_response_length, community_suggested_filename,
    demo_simulate_step, freeze_frame_command, freeze_frame_decode, freeze_frame_display,
    freeze_frame_label, freeze_frame_ordered_values, freeze_frame_parse, freeze_frame_pid,
    freeze_frame_unit, hex_bytes, hex_bytes_after, service_reminder_should_remind,
    telemetry_is_plausible, trip_export_csv, trip_export_filename, trip_export_gpx,
    trip_history_summarize, trip_is_stationary, trip_math_advance, trip_should_auto_start,
    trip_stationary_seconds_remaining, units_distance_symbol, units_distance_value,
    units_efficiency_symbol, units_efficiency_value, units_power_symbol, units_power_value,
    units_speed_symbol, units_speed_value, units_temperature_symbol, units_temperature_value,
    vehicle_catalog_default_model, vehicle_catalog_eqa_obdb_model, vehicle_catalog_family_years,
    vehicle_catalog_generic_ev_model, vehicle_catalog_matches_query,
    vehicle_catalog_model_families, vehicle_catalog_model_years, vehicle_catalog_parse,
    vehicle_catalog_profile_alternatives, vehicle_catalog_profile_options,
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

#[derive(Deserialize)]
struct PlausibilityCase {
    name: String,
    update: String,
    values: Vec<serde_json::Value>,
    metric: Option<String>,
    expected: bool,
}

fn fixture_double(value: &serde_json::Value) -> f64 {
    match value {
        serde_json::Value::Number(number) => number.as_f64().unwrap(),
        serde_json::Value::String(text) => match text.as_str() {
            "NaN" => f64::NAN,
            "Infinity" => f64::INFINITY,
            "-Infinity" => f64::NEG_INFINITY,
            other => panic!("unknown number text {other}"),
        },
        other => panic!("expected a number, got {other}"),
    }
}

fn community_metric(metric: &str) -> CommunityMetric {
    match metric {
        "frontLeftWheelSpeed" => CommunityMetric::FrontLeftWheelSpeed,
        "frontRightWheelSpeed" => CommunityMetric::FrontRightWheelSpeed,
        "rearLeftWheelSpeed" => CommunityMetric::RearLeftWheelSpeed,
        "rearRightWheelSpeed" => CommunityMetric::RearRightWheelSpeed,
        "longitudinalAcceleration" => CommunityMetric::LongitudinalAcceleration,
        "lateralAcceleration" => CommunityMetric::LateralAcceleration,
        "yawRate" => CommunityMetric::YawRate,
        "steeringAngle" => CommunityMetric::SteeringAngle,
        "brakeCylinderPressure" => CommunityMetric::BrakeCylinderPressure,
        "vacuumBrakePressure" => CommunityMetric::VacuumBrakePressure,
        "aux12VHighDefinition" => CommunityMetric::Aux12VHighDefinition,
        "converterRequestedVoltage" => CommunityMetric::ConverterRequestedVoltage,
        "serviceDistance" => CommunityMetric::ServiceDistance,
        "driveUnitTemp" => CommunityMetric::DriveUnitTemp,
        "motorTemp" => CommunityMetric::MotorTemp,
        _ => CommunityMetric::Other,
    }
}

fn telemetry_check(case: &PlausibilityCase) -> TelemetryCheck {
    let number = |index: usize| {
        fixture_double(
            case.values
                .get(index)
                .unwrap_or_else(|| panic!("{}: missing value {index}", case.name)),
        )
    };
    match case.update.as_str() {
        "speed" => TelemetryCheck::Speed { value: number(0) },
        "power" => TelemetryCheck::Power {
            voltage: number(0),
            current: number(1),
            power_kw: number(2),
        },
        "packVoltage" => TelemetryCheck::PackVoltage { value: number(0) },
        "packCurrent" => TelemetryCheck::PackCurrent { value: number(0) },
        "soc" => TelemetryCheck::Soc { value: number(0) },
        "soh" => TelemetryCheck::Soh { value: number(0) },
        "batteryTemp" => TelemetryCheck::BatteryTemp {
            min: number(0),
            max: number(1),
            avg: number(2),
        },
        "aux12V" => TelemetryCheck::Aux12V { value: number(0) },
        "motorStats" => TelemetryCheck::MotorStats {
            rpm: number(0),
            torque: number(1),
        },
        "motorRpm" => TelemetryCheck::MotorRpm { value: number(0) },
        "motorTorque" => TelemetryCheck::MotorTorque { value: number(0) },
        "hvacPower" => TelemetryCheck::HvacPower { value: number(0) },
        "chargingStats" => TelemetryCheck::ChargingStats {
            kw_rate: match case.values.first() {
                None | Some(serde_json::Value::Null) => None,
                Some(value) => Some(fixture_double(value)),
            },
        },
        "genericPid" => TelemetryCheck::GenericPid,
        "fuelLevel" => TelemetryCheck::FuelLevel { value: number(0) },
        "throttlePosition" => TelemetryCheck::ThrottlePosition { value: number(0) },
        "engineLoad" => TelemetryCheck::EngineLoad { value: number(0) },
        "coolantTemp" => TelemetryCheck::CoolantTemp { value: number(0) },
        "intakeAirTemp" => TelemetryCheck::IntakeAirTemp { value: number(0) },
        "ambientAirTemp" => TelemetryCheck::AmbientAirTemp { value: number(0) },
        "maf" => TelemetryCheck::Maf { value: number(0) },
        "manifoldPressure" => TelemetryCheck::ManifoldPressure { value: number(0) },
        "oilTemp" => TelemetryCheck::OilTemp { value: number(0) },
        "timingAdvance" => TelemetryCheck::TimingAdvance { value: number(0) },
        "barometricPressure" => TelemetryCheck::BarometricPressure { value: number(0) },
        "vehicleRange" => TelemetryCheck::VehicleRange { value: number(0) },
        "communityMetric" => TelemetryCheck::CommunityMetric {
            metric: community_metric(
                case.metric
                    .as_deref()
                    .unwrap_or_else(|| panic!("{}: missing metric", case.name)),
            ),
            value: number(0),
        },
        other => panic!("unknown update {other}"),
    }
}

#[test]
fn telemetry_plausibility() {
    for case in load::<PlausibilityCase>("telemetry_plausibility.json") {
        assert_eq!(
            telemetry_is_plausible(telemetry_check(&case)),
            case.expected,
            "{}",
            case.name
        );
    }
}

#[derive(Deserialize, Clone, PartialEq)]
struct ChargingPowerSnapshot {
    source: Option<String>,
    updated_at_ms: Option<i64>,
    is_charging: bool,
    power_kw: f64,
}

#[derive(Deserialize)]
struct TripHistoryEntryCase {
    energy_complete: Option<bool>,
    distance_complete: Option<bool>,
    start_time_ms: i64,
    completed: bool,
    distance_km: f64,
    total_kwh_used: f64,
    total_kwh_recovered: Option<f64>,
}

#[derive(Deserialize)]
struct TripHistoryExpected {
    energy_complete: Option<bool>,
    distance_complete: Option<bool>,
    trip_count: u32,
    distance_km: f64,
    energy_kwh: f64,
    efficiency_kwh_per_100_km: f64,
    cost: f64,
    has_cost: bool,
}

#[derive(Deserialize)]
struct TripHistoryCase {
    name: String,
    since_ms: i64,
    price_per_kwh: f64,
    trips: Vec<TripHistoryEntryCase>,
    expected: TripHistoryExpected,
}

#[test]
fn trip_history_insights() {
    for case in load::<TripHistoryCase>("trip_history_insights.json") {
        let trips: Vec<TripHistoryEntry> = case
            .trips
            .iter()
            .map(|trip| TripHistoryEntry {
                start_time_ms: trip.start_time_ms,
                completed: trip.completed,
                energy_complete: trip.energy_complete.unwrap_or(true),
                distance_complete: trip.distance_complete.unwrap_or(true),
                distance_km: trip.distance_km,
                total_kwh_used: trip.total_kwh_used,
                total_kwh_recovered: trip.total_kwh_recovered,
            })
            .collect();
        let actual = trip_history_summarize(trips, case.since_ms, case.price_per_kwh);
        assert_eq!(actual.trip_count, case.expected.trip_count, "{}", case.name);
        assert_eq!(
            actual.energy_complete,
            case.expected
                .energy_complete
                .unwrap_or(case.expected.trip_count > 0),
            "{}",
            case.name
        );
        assert_eq!(
            actual.distance_complete,
            case.expected
                .distance_complete
                .unwrap_or(case.expected.trip_count > 0),
            "{}",
            case.name
        );
        assert_eq!(actual.has_cost, case.expected.has_cost, "{}", case.name);
        assert_close(
            Some(actual.distance_km),
            Some(case.expected.distance_km),
            1e-9,
            &case.name,
        );
        assert_close(
            Some(actual.energy_kwh),
            Some(case.expected.energy_kwh),
            1e-9,
            &case.name,
        );
        assert_close(
            Some(actual.efficiency_kwh_per_100_km),
            Some(case.expected.efficiency_kwh_per_100_km),
            1e-9,
            &case.name,
        );
        assert_close(
            Some(actual.cost),
            Some(case.expected.cost),
            1e-9,
            &case.name,
        );
    }
}

#[derive(Deserialize)]
struct TripExportSampleCase {
    timestamp_ms: i64,
    latitude: f64,
    longitude: f64,
    speed_kmh: f64,
    power_kw: f64,
    soc_pct: f64,
    battery_temp_c: f64,
}

#[derive(Deserialize)]
struct TripExportTripCase {
    vehicle_name: String,
    start_time_ms: i64,
    samples: Vec<TripExportSampleCase>,
}

impl TripExportTripCase {
    fn data(&self) -> TripExportData {
        TripExportData {
            vehicle_name: self.vehicle_name.clone(),
            start_time_ms: self.start_time_ms,
            samples: self
                .samples
                .iter()
                .map(|s| TripExportSample {
                    timestamp_ms: s.timestamp_ms,
                    latitude: s.latitude,
                    longitude: s.longitude,
                    speed_kmh: s.speed_kmh,
                    power_kw: s.power_kw,
                    soc_pct: s.soc_pct,
                    battery_temp_c: s.battery_temp_c,
                })
                .collect(),
        }
    }
}

#[derive(Deserialize)]
struct TripExportTextCase {
    name: String,
    trip: TripExportTripCase,
    #[serde(default)]
    utc_offset_minutes: i32,
    expected: String,
}

#[derive(Deserialize)]
struct ChargingExportCase {
    start_time_ms: i64,
    end_time_ms: Option<i64>,
    start_soc_pct: f64,
    end_soc_pct: f64,
    total_kwh_delivered: f64,
    peak_power_kw: f64,
    average_power_kw: f64,
    location_name: String,
    latitude: Option<f64>,
    longitude: Option<f64>,
}

impl ChargingExportCase {
    fn data(&self) -> ChargingExportData {
        ChargingExportData {
            start_time_ms: self.start_time_ms,
            end_time_ms: self.end_time_ms,
            start_soc_pct: self.start_soc_pct,
            end_soc_pct: self.end_soc_pct,
            total_kwh_delivered: self.total_kwh_delivered,
            peak_power_kw: self.peak_power_kw,
            average_power_kw: self.average_power_kw,
            location_name: self.location_name.clone(),
            latitude: self.latitude,
            longitude: self.longitude,
        }
    }
}

#[derive(Deserialize)]
struct ChargingExportTextCase {
    name: String,
    session: ChargingExportCase,
    expected: String,
}

#[derive(Deserialize)]
struct FilenameCase {
    name: String,
    kind: String,
    start_time_ms: i64,
    utc_offset_minutes: i32,
    extension: String,
    expected: String,
}

#[derive(Deserialize)]
struct TripExportFixture {
    trip_csv: Vec<TripExportTextCase>,
    trip_gpx: Vec<TripExportTextCase>,
    charging_csv: Vec<ChargingExportTextCase>,
    filenames: Vec<FilenameCase>,
}

#[test]
fn trip_export() {
    let path = format!(
        "{}/../fixtures/trip_export.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: TripExportFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
    for case in fixture.trip_csv {
        assert_eq!(
            trip_export_csv(case.trip.data()),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.trip_gpx {
        assert_eq!(
            trip_export_gpx(case.trip.data(), case.utc_offset_minutes),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.charging_csv {
        assert_eq!(
            charging_export_csv(case.session.data()),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.filenames {
        let actual = match case.kind.as_str() {
            "trip" => {
                trip_export_filename(case.start_time_ms, case.extension, case.utc_offset_minutes)
            }
            "charging" => charging_export_filename(
                case.start_time_ms,
                case.extension,
                case.utc_offset_minutes,
            ),
            other => panic!("unknown filename kind {other}"),
        };
        assert_eq!(actual, case.expected, "{}", case.name);
    }
}

#[derive(Deserialize)]
struct ChargingPowerStep {
    timestamp_ms: i64,
    soc_pct: f64,
    capacity_kwh: f64,
    charging_permitted: bool,
    expected: ChargingPowerSnapshot,
}

#[derive(Deserialize)]
struct ChargingPowerCase {
    name: String,
    initial: ChargingPowerSnapshot,
    steps: Vec<ChargingPowerStep>,
}

#[test]
fn charging_power_estimator() {
    for case in load::<ChargingPowerCase>("charging_power_estimator.json") {
        let mut history = Vec::new();
        let mut snapshot = case.initial;
        for step in case.steps {
            let measured_at = if snapshot.source.as_deref() == Some("measured") {
                snapshot.updated_at_ms
            } else {
                None
            };
            let result = charging_power_update(
                history,
                step.soc_pct,
                step.capacity_kwh,
                step.timestamp_ms,
                step.charging_permitted,
                measured_at,
            );
            history = result.samples;
            match result.outcome {
                ChargingPowerOutcome::Hold => {}
                ChargingPowerOutcome::Clear | ChargingPowerOutcome::Reset => {
                    if snapshot.source.as_deref() == Some("socEstimate") {
                        snapshot = ChargingPowerSnapshot {
                            source: None,
                            updated_at_ms: None,
                            is_charging: false,
                            power_kw: 0.0,
                        };
                    }
                }
                ChargingPowerOutcome::Estimate { kw } => {
                    snapshot = ChargingPowerSnapshot {
                        source: Some("socEstimate".to_string()),
                        updated_at_ms: Some(step.timestamp_ms),
                        is_charging: true,
                        power_kw: kw,
                    };
                }
            }
            assert_eq!(snapshot.source, step.expected.source, "{}", case.name);
            assert_eq!(
                snapshot.updated_at_ms, step.expected.updated_at_ms,
                "{}",
                case.name
            );
            assert_eq!(
                snapshot.is_charging, step.expected.is_charging,
                "{}",
                case.name
            );
            assert!(
                (snapshot.power_kw - step.expected.power_kw).abs() <= 1e-6,
                "{}: {} != {}",
                case.name,
                snapshot.power_kw,
                step.expected.power_kw
            );
        }
    }
}

#[derive(Deserialize)]
struct FreezeFrameSignalCase {
    signal: String,
    pid: u32,
    label: String,
    unit: String,
    command: String,
}

#[derive(Deserialize)]
struct FreezeFrameDecodeCase {
    name: String,
    signal: String,
    bytes: Vec<u8>,
    expected: Option<f64>,
}

#[derive(Deserialize)]
struct FreezeFrameParseCase {
    name: String,
    signal: String,
    raw: String,
    expected: Option<f64>,
}

#[derive(Deserialize)]
struct FreezeFrameDisplayCase {
    signal: String,
    value: serde_json::Value,
    expected: String,
}

#[derive(Deserialize)]
struct FreezeFrameOrderedItem {
    label: String,
    value: String,
}

#[derive(Deserialize)]
struct FreezeFrameOrderedCase {
    name: String,
    frames: std::collections::HashMap<String, String>,
    expected: Vec<FreezeFrameOrderedItem>,
}

#[derive(Deserialize)]
struct FreezeFrameFixture {
    signals: Vec<FreezeFrameSignalCase>,
    decode: Vec<FreezeFrameDecodeCase>,
    parse: Vec<FreezeFrameParseCase>,
    display: Vec<FreezeFrameDisplayCase>,
    ordered: Vec<FreezeFrameOrderedCase>,
}

fn freeze_frame_kind(signal: &str) -> FreezeFrameSignalKind {
    match signal {
        "engineLoad" => FreezeFrameSignalKind::EngineLoad,
        "coolantTemp" => FreezeFrameSignalKind::CoolantTemp,
        "rpm" => FreezeFrameSignalKind::Rpm,
        "speed" => FreezeFrameSignalKind::Speed,
        "intakeAirTemp" => FreezeFrameSignalKind::IntakeAirTemp,
        "throttlePosition" => FreezeFrameSignalKind::ThrottlePosition,
        "fuelLevel" => FreezeFrameSignalKind::FuelLevel,
        "controlModuleVoltage" => FreezeFrameSignalKind::ControlModuleVoltage,
        other => panic!("unknown freeze-frame signal {other}"),
    }
}

#[test]
fn freeze_frame() {
    let path = format!(
        "{}/../fixtures/freeze_frame.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: FreezeFrameFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
    for case in &fixture.signals {
        let signal = freeze_frame_kind(&case.signal);
        assert_eq!(
            u32::from(freeze_frame_pid(signal)),
            case.pid,
            "{}",
            case.signal
        );
        assert_eq!(freeze_frame_label(signal), case.label, "{}", case.signal);
        assert_eq!(
            freeze_frame_unit(signal),
            Some(case.unit.clone()),
            "{}",
            case.signal
        );
        assert_eq!(
            freeze_frame_command(signal),
            case.command,
            "{}",
            case.signal
        );
    }
    for case in &fixture.decode {
        let signal = freeze_frame_kind(&case.signal);
        assert_close(
            freeze_frame_decode(signal, case.bytes.clone()),
            case.expected,
            1e-9,
            &case.name,
        );
    }
    for case in &fixture.parse {
        let signal = freeze_frame_kind(&case.signal);
        assert_close(
            freeze_frame_parse(signal, case.raw.clone()),
            case.expected,
            1e-9,
            &case.name,
        );
    }
    for case in &fixture.display {
        let signal = freeze_frame_kind(&case.signal);
        assert_eq!(
            freeze_frame_display(signal, fixture_double(&case.value)),
            case.expected,
            "{}",
            case.signal
        );
    }
    for case in &fixture.ordered {
        let expected: Vec<FreezeFrameOrderedValue> = case
            .expected
            .iter()
            .map(|item| FreezeFrameOrderedValue {
                label: item.label.clone(),
                value: item.value.clone(),
            })
            .collect();
        assert_eq!(
            freeze_frame_ordered_values(case.frames.clone()),
            expected,
            "{}",
            case.name
        );
    }
}

#[derive(Deserialize)]
struct TripMathInput {
    distance_km: f64,
    kwh_used: f64,
    kwh_recovered: f64,
    energy_complete: bool,
    interval_seconds: f64,
    speed_kmh: f64,
    power_kw: f64,
    has_fresh_speed: bool,
    has_fresh_power: bool,
    has_power_data: bool,
    is_charging: bool,
}

#[derive(Deserialize)]
struct TripMathExpected {
    distance_km: f64,
    kwh_used: f64,
    kwh_recovered: f64,
    energy_complete: bool,
}

#[derive(Deserialize)]
struct TripMathCase {
    name: String,
    input: TripMathInput,
    expected: TripMathExpected,
}

#[test]
fn trip_math() {
    for case in load::<TripMathCase>("trip_math.json") {
        let input = &case.input;
        let actual = trip_math_advance(
            input.distance_km,
            input.kwh_used,
            input.kwh_recovered,
            input.energy_complete,
            input.interval_seconds,
            input.speed_kmh,
            input.power_kw,
            input.has_fresh_speed,
            input.has_fresh_power,
            input.has_power_data,
            input.is_charging,
        );
        assert_close(
            Some(actual.distance_km),
            Some(case.expected.distance_km),
            1e-9,
            &case.name,
        );
        assert_close(
            Some(actual.kwh_used),
            Some(case.expected.kwh_used),
            1e-9,
            &case.name,
        );
        assert_close(
            Some(actual.kwh_recovered),
            Some(case.expected.kwh_recovered),
            1e-9,
            &case.name,
        );
        assert_eq!(
            actual.energy_complete, case.expected.energy_complete,
            "{}",
            case.name
        );
    }
}

#[derive(Deserialize)]
struct ServiceReminderCase {
    name: String,
    remaining_km: serde_json::Value,
    threshold_km: serde_json::Value,
    last_notified_at_ms: Option<i64>,
    enabled: bool,
    at_ms: i64,
    expected: bool,
}

#[test]
fn service_reminder() {
    for case in load::<ServiceReminderCase>("service_reminder.json") {
        let actual = service_reminder_should_remind(
            fixture_double(&case.remaining_km),
            fixture_double(&case.threshold_km),
            case.last_notified_at_ms,
            case.enabled,
            case.at_ms,
        );
        assert_eq!(actual, case.expected, "{}", case.name);
    }
}

#[derive(Deserialize)]
struct ChargingAverageCase {
    name: String,
    energy_kwh: serde_json::Value,
    elapsed_seconds: serde_json::Value,
    expected: Option<f64>,
}

#[test]
fn charging_session_math() {
    for case in load::<ChargingAverageCase>("charging_session_math.json") {
        let actual = charging_average_power_kw(
            fixture_double(&case.energy_kwh),
            fixture_double(&case.elapsed_seconds),
        );
        assert_close(actual, case.expected, 1e-9, &case.name);
    }
}

fn distance_system(name: &str) -> DistanceSystem {
    match name {
        "kilometers" => DistanceSystem::Kilometers,
        "miles" => DistanceSystem::Miles,
        other => panic!("unknown distance unit {other}"),
    }
}

fn temperature_scale(name: &str) -> TemperatureScale {
    match name {
        "celsius" => TemperatureScale::Celsius,
        "fahrenheit" => TemperatureScale::Fahrenheit,
        other => panic!("unknown temperature unit {other}"),
    }
}

fn power_scale(name: &str) -> PowerScale {
    match name {
        "kilowatts" => PowerScale::Kilowatts,
        "horsepower" => PowerScale::Horsepower,
        other => panic!("unknown power unit {other}"),
    }
}

#[derive(Deserialize)]
struct UnitValueCase {
    name: String,
    unit: String,
    expected: f64,
    #[serde(flatten)]
    values: std::collections::HashMap<String, f64>,
}

impl UnitValueCase {
    fn value(&self, key: &str) -> f64 {
        *self
            .values
            .get(key)
            .unwrap_or_else(|| panic!("{}: missing {key}", self.name))
    }
}

#[derive(Deserialize)]
struct UnitSymbolCase {
    name: String,
    distance_unit: String,
    temperature_unit: String,
    power_unit: String,
    distance: String,
    speed: String,
    temperature: String,
    power: String,
    efficiency: String,
}

#[derive(Deserialize)]
struct UnitsFixture {
    distance: Vec<UnitValueCase>,
    speed: Vec<UnitValueCase>,
    temperature: Vec<UnitValueCase>,
    power: Vec<UnitValueCase>,
    efficiency: Vec<UnitValueCase>,
    symbols: Vec<UnitSymbolCase>,
}

#[derive(Deserialize)]
struct CommunityFilenameCase {
    name: String,
    vehicle_name: String,
    expected: String,
}

#[derive(Deserialize)]
struct CommunityBoolCase {
    name: String,
    raw: String,
    expected: bool,
}

#[derive(Deserialize)]
struct CommunityCleanCase {
    name: String,
    raw: String,
    expected: String,
}

#[derive(Deserialize)]
struct CommunityMetricCase {
    name: String,
    unit: String,
    value: f64,
}

#[derive(Deserialize)]
struct CommunityEntryCase {
    command: String,
    response: String,
    observations: u32,
    metrics: Vec<CommunityMetricCase>,
}

#[derive(Deserialize)]
struct CommunityJsonCase {
    name: String,
    vehicle_name: String,
    profile_id: String,
    app_version: String,
    generated_at_ms: i64,
    notes: String,
    entries: Vec<CommunityEntryCase>,
    expected: String,
}

#[derive(Deserialize)]
struct CommunityFixture {
    filenames: Vec<CommunityFilenameCase>,
    failures: Vec<CommunityBoolCase>,
    cleaned: Vec<CommunityCleanCase>,
    json: Vec<CommunityJsonCase>,
}

#[test]
fn community_contribution() {
    let path = format!(
        "{}/../fixtures/community_contribution.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: CommunityFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
    assert_eq!(community_current_schema_version(), 1);
    assert_eq!(community_maximum_response_length(), 4_000);

    for case in fixture.filenames {
        assert_eq!(
            community_suggested_filename(case.vehicle_name),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.failures {
        assert_eq!(
            community_is_failure_response(case.raw),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.cleaned {
        assert_eq!(
            community_cleaned_response(case.raw),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.json {
        let entries: Vec<CommunityContributionEntry> = case
            .entries
            .into_iter()
            .map(|entry| CommunityContributionEntry {
                command: entry.command,
                response: entry.response,
                observations: entry.observations,
                metrics: entry
                    .metrics
                    .into_iter()
                    .map(|metric| CommunityContributionMetric {
                        name: metric.name,
                        unit: metric.unit,
                        value: metric.value,
                    })
                    .collect(),
            })
            .collect();
        let actual = community_contribution_json(
            case.vehicle_name,
            case.profile_id,
            case.app_version,
            case.generated_at_ms,
            case.notes,
            entries,
        );
        assert_eq!(actual, case.expected, "{}", case.name);
    }
}

#[derive(Deserialize)]
struct DemoStateCase {
    speed_kmh: f64,
    power_kw: f64,
    current_a: f64,
    voltage_v: f64,
    state_of_charge_pct: f64,
    motor_rpm: f64,
    motor_torque_nm: f64,
    battery_temp_c: f64,
    fuel_level_pct: f64,
    coolant_temp_c: f64,
    intake_air_temp_c: f64,
    throttle_position_pct: f64,
    engine_load_pct: f64,
    is_charging: bool,
    charge_power_kw: f64,
}

impl DemoStateCase {
    fn state(&self) -> DemoSimulationState {
        DemoSimulationState {
            speed_kmh: self.speed_kmh,
            power_kw: self.power_kw,
            current_a: self.current_a,
            voltage_v: self.voltage_v,
            state_of_charge_pct: self.state_of_charge_pct,
            motor_rpm: self.motor_rpm,
            motor_torque_nm: self.motor_torque_nm,
            battery_temp_c: self.battery_temp_c,
            fuel_level_pct: self.fuel_level_pct,
            coolant_temp_c: self.coolant_temp_c,
            intake_air_temp_c: self.intake_air_temp_c,
            throttle_position_pct: self.throttle_position_pct,
            engine_load_pct: self.engine_load_pct,
            is_charging: self.is_charging,
            charge_power_kw: self.charge_power_kw,
            vehicle_range_km: 0.0,
        }
    }
}

#[derive(Deserialize)]
struct DemoExpectedCase {
    #[serde(flatten)]
    state: DemoStateCase,
    vehicle_range_km: f64,
}

#[derive(Deserialize)]
struct DemoSimulationCase {
    name: String,
    scenario: String,
    simulation_step: f64,
    state: DemoStateCase,
    speed_override: Option<f64>,
    throttle_override: Option<f64>,
    regen_override: Option<f64>,
    expected: DemoExpectedCase,
}

fn demo_scenario(name: &str) -> DemoScenarioKind {
    match name {
        "cityDriving" => DemoScenarioKind::CityDriving,
        "highwayCruising" => DemoScenarioKind::HighwayCruising,
        "dcFastCharging" => DemoScenarioKind::DcFastCharging,
        "faultInjection" => DemoScenarioKind::FaultInjection,
        other => panic!("unknown demo scenario {other}"),
    }
}

fn assert_demo_state(actual: &DemoSimulationState, expected: &DemoExpectedCase, name: &str) {
    let e = &expected.state;
    let pairs = [
        (actual.speed_kmh, e.speed_kmh, "speed_kmh"),
        (actual.power_kw, e.power_kw, "power_kw"),
        (actual.current_a, e.current_a, "current_a"),
        (actual.voltage_v, e.voltage_v, "voltage_v"),
        (
            actual.state_of_charge_pct,
            e.state_of_charge_pct,
            "state_of_charge_pct",
        ),
        (actual.motor_rpm, e.motor_rpm, "motor_rpm"),
        (actual.motor_torque_nm, e.motor_torque_nm, "motor_torque_nm"),
        (actual.battery_temp_c, e.battery_temp_c, "battery_temp_c"),
        (actual.fuel_level_pct, e.fuel_level_pct, "fuel_level_pct"),
        (actual.coolant_temp_c, e.coolant_temp_c, "coolant_temp_c"),
        (
            actual.intake_air_temp_c,
            e.intake_air_temp_c,
            "intake_air_temp_c",
        ),
        (
            actual.throttle_position_pct,
            e.throttle_position_pct,
            "throttle_position_pct",
        ),
        (actual.engine_load_pct, e.engine_load_pct, "engine_load_pct"),
        (actual.charge_power_kw, e.charge_power_kw, "charge_power_kw"),
        (
            actual.vehicle_range_km,
            expected.vehicle_range_km,
            "vehicle_range_km",
        ),
    ];
    for (a, x, field) in pairs {
        assert!((a - x).abs() <= 1e-9, "{name}: {field}: {a} != {x}");
    }
    assert_eq!(actual.is_charging, e.is_charging, "{name}: is_charging");
}

#[test]
fn demo_simulation() {
    for case in load::<DemoSimulationCase>("demo_simulation.json") {
        let actual = demo_simulate_step(
            case.state.state(),
            demo_scenario(&case.scenario),
            case.simulation_step,
            case.speed_override,
            case.throttle_override,
            case.regen_override,
        );
        assert_demo_state(&actual, &case.expected, &case.name);
    }
}

#[derive(Deserialize)]
struct CatalogYearCase {
    name: String,
    label: String,
    latest_year: i32,
    expected: Vec<i32>,
}

#[derive(Deserialize)]
struct CatalogQueryCase {
    name: String,
    model: String,
    query: String,
    latest_year: i32,
    expected: bool,
}

#[derive(Deserialize)]
struct CatalogExpectedFamily {
    id: String,
    name: String,
    variant_ids: Vec<String>,
    model_years: Vec<i32>,
}

#[derive(Deserialize)]
struct CatalogFamilyCase {
    name: String,
    models: Vec<VehicleCatalogModel>,
    latest_year: i32,
    expected: Vec<CatalogExpectedFamily>,
}

#[derive(Deserialize)]
struct CatalogProfileOptionCase {
    name: String,
    models: Vec<VehicleCatalogModel>,
    selected_model_id: Option<String>,
    current_profile_id: String,
    expected_ids: Vec<String>,
}

#[derive(Deserialize)]
struct CatalogAlternativesCase {
    name: String,
    profile_id: String,
    expected: Vec<String>,
}

#[derive(Deserialize)]
struct CatalogParseCase {
    name: String,
    json: String,
    expected_brand_ids: Vec<String>,
    expected_model_ids: Vec<String>,
}

#[derive(Deserialize)]
struct CatalogDefaultsFixture {
    default_model: VehicleCatalogModel,
    eqa_obdb_model: VehicleCatalogModel,
    generic_ev_model: VehicleCatalogModel,
}

#[derive(Deserialize)]
struct VehicleCatalogFixture {
    years: Vec<CatalogYearCase>,
    models: std::collections::HashMap<String, VehicleCatalogModel>,
    queries: Vec<CatalogQueryCase>,
    defaults: CatalogDefaultsFixture,
    parse: Vec<CatalogParseCase>,
    families: Vec<CatalogFamilyCase>,
    profile_options: Vec<CatalogProfileOptionCase>,
    profile_alternatives: Vec<CatalogAlternativesCase>,
}

#[test]
fn vehicle_catalog() {
    let path = format!(
        "{}/../fixtures/vehicle_catalog.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: VehicleCatalogFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    assert_eq!(
        vehicle_catalog_default_model(),
        fixture.defaults.default_model
    );
    assert_eq!(
        vehicle_catalog_eqa_obdb_model(),
        fixture.defaults.eqa_obdb_model
    );
    assert_eq!(
        vehicle_catalog_generic_ev_model(),
        fixture.defaults.generic_ev_model
    );

    for case in fixture.years {
        assert_eq!(
            vehicle_catalog_model_years(case.label.clone(), case.latest_year),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.queries {
        let model = fixture
            .models
            .get(&case.model)
            .unwrap_or_else(|| panic!("{}: unknown model {}", case.name, case.model));
        assert_eq!(
            vehicle_catalog_matches_query(model.clone(), case.query, case.latest_year),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.parse {
        let brands = vehicle_catalog_parse(case.json);
        let brand_ids: Vec<&str> = brands.iter().map(|brand| brand.id.as_str()).collect();
        let expected_brands: Vec<&str> =
            case.expected_brand_ids.iter().map(String::as_str).collect();
        assert_eq!(brand_ids, expected_brands, "{}", case.name);
        let model_ids: Vec<&str> = brands
            .iter()
            .flat_map(|brand| &brand.models)
            .map(|model| model.id.as_str())
            .collect();
        let expected_models: Vec<&str> =
            case.expected_model_ids.iter().map(String::as_str).collect();
        assert_eq!(model_ids, expected_models, "{}", case.name);
        let generic = brands
            .iter()
            .flat_map(|brand| &brand.models)
            .find(|model| model.id == vehicle_catalog_generic_ev_model().id)
            .unwrap_or_else(|| panic!("{}: missing generic EV row", case.name));
        assert_eq!(
            *generic,
            vehicle_catalog_generic_ev_model(),
            "{}",
            case.name
        );
    }
    for case in fixture.families {
        let families = vehicle_catalog_model_families(case.models.clone());
        let actual: Vec<(&str, &str, Vec<&str>, Vec<i32>)> = families
            .iter()
            .map(|family| {
                let years: Vec<String> = family
                    .variants
                    .iter()
                    .map(|variant| variant.years.clone())
                    .collect();
                (
                    family.id.as_str(),
                    family.name.as_str(),
                    family.variants.iter().map(|v| v.id.as_str()).collect(),
                    vehicle_catalog_family_years(years, case.latest_year),
                )
            })
            .collect();
        assert_eq!(actual.len(), case.expected.len(), "{}", case.name);
        for (family, expected) in actual.iter().zip(&case.expected) {
            assert_eq!(family.0, expected.id, "{}", case.name);
            assert_eq!(family.1, expected.name, "{}", case.name);
            let expected_variants: Vec<&str> =
                expected.variant_ids.iter().map(String::as_str).collect();
            assert_eq!(family.2, expected_variants, "{}", case.name);
            assert_eq!(family.3, expected.model_years, "{}", case.name);
        }
    }
    for case in fixture.profile_options {
        let options = vehicle_catalog_profile_options(
            case.models,
            case.selected_model_id,
            case.current_profile_id,
        );
        let ids: Vec<&str> = options.iter().map(|model| model.id.as_str()).collect();
        let expected: Vec<&str> = case.expected_ids.iter().map(String::as_str).collect();
        assert_eq!(ids, expected, "{}", case.name);
    }
    for case in fixture.profile_alternatives {
        assert_eq!(
            vehicle_catalog_profile_alternatives(case.profile_id.clone()),
            case.expected,
            "{}",
            case.name
        );
    }
}

#[test]
fn units() {
    let path = format!("{}/../fixtures/units.json", env!("CARGO_MANIFEST_DIR"));
    let fixture: UnitsFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in &fixture.distance {
        let actual = units_distance_value(case.value("kilometers"), distance_system(&case.unit));
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }
    for case in &fixture.speed {
        let actual = units_speed_value(
            case.value("kilometers_per_hour"),
            distance_system(&case.unit),
        );
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }
    for case in &fixture.temperature {
        let actual = units_temperature_value(case.value("celsius"), temperature_scale(&case.unit));
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }
    for case in &fixture.power {
        let actual = units_power_value(case.value("kilowatts"), power_scale(&case.unit));
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }
    for case in &fixture.efficiency {
        let actual = units_efficiency_value(
            case.value("kilowatt_hours_per_100_kilometers"),
            distance_system(&case.unit),
        );
        assert_close(Some(actual), Some(case.expected), 1e-9, &case.name);
    }
    for case in &fixture.symbols {
        let distance = distance_system(&case.distance_unit);
        let temperature = temperature_scale(&case.temperature_unit);
        let power = power_scale(&case.power_unit);
        assert_eq!(
            units_distance_symbol(distance),
            case.distance,
            "{}",
            case.name
        );
        assert_eq!(units_speed_symbol(distance), case.speed, "{}", case.name);
        assert_eq!(
            units_temperature_symbol(temperature),
            case.temperature,
            "{}",
            case.name
        );
        assert_eq!(units_power_symbol(power), case.power, "{}", case.name);
        assert_eq!(
            units_efficiency_symbol(distance),
            case.efficiency,
            "{}",
            case.name
        );
    }
}

// --- DTC decoding fixtures (core/fixtures/dtc.json) ---

#[derive(Deserialize)]
struct DtcParseCase {
    name: String,
    hex: String,
    service_byte: u8,
    expected: Vec<String>,
}

#[derive(Deserialize)]
struct DtcValidCase {
    name: String,
    hex: String,
    service_byte: u8,
    expected: bool,
}

#[derive(Deserialize)]
struct DtcFailureCase {
    name: String,
    raw: String,
    expected: bool,
}

#[derive(Deserialize, Debug)]
struct UdsDtcFixture {
    sae_code: String,
    failure_type: u8,
    status: u8,
}

#[derive(Deserialize)]
struct UdsCodesCase {
    name: String,
    payload: String,
    expected: Option<Vec<UdsDtcFixture>>,
}

#[derive(Deserialize)]
struct UdsNrcCase {
    name: String,
    payload: String,
    expected: Option<u8>,
}

#[derive(Deserialize)]
struct UdsSaeCodeCase {
    name: String,
    first: u8,
    second: u8,
    expected: String,
}

#[derive(Deserialize)]
struct UdsFailureTypeCase {
    name: String,
    failure_type: u8,
    expected: String,
}

#[derive(Deserialize)]
struct UdsStatusCase {
    name: String,
    status: u8,
    expected: Vec<String>,
}

#[derive(Deserialize)]
struct DtcFixture {
    parse_response: Vec<DtcParseCase>,
    buckets_valid: Vec<DtcValidCase>,
    failure_responses: Vec<DtcFailureCase>,
    uds_codes: Vec<UdsCodesCase>,
    uds_negative_response: Vec<UdsNrcCase>,
    uds_sae_code: Vec<UdsSaeCodeCase>,
    uds_failure_type: Vec<UdsFailureTypeCase>,
    uds_status: Vec<UdsStatusCase>,
}

#[test]
fn dtc() {
    let path = format!("{}/../fixtures/dtc.json", env!("CARGO_MANIFEST_DIR"));
    let fixture: DtcFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in fixture.parse_response {
        assert_eq!(
            voltlink_core::dtc_parse_response(case.hex, case.service_byte),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.buckets_valid {
        assert_eq!(
            voltlink_core::dtc_buckets_valid(case.hex, case.service_byte),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.failure_responses {
        assert_eq!(
            voltlink_core::dtc_is_failure_response(case.raw),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.uds_codes {
        let actual = voltlink_core::uds_dtc_codes(case.payload);
        match (actual, case.expected) {
            (None, None) => {}
            (Some(actual), Some(expected)) => {
                let actual: Vec<(String, u8, u8)> = actual
                    .into_iter()
                    .map(|d| (d.sae_code, d.failure_type, d.status))
                    .collect();
                let expected: Vec<(String, u8, u8)> = expected
                    .into_iter()
                    .map(|d| (d.sae_code, d.failure_type, d.status))
                    .collect();
                assert_eq!(actual, expected, "{}", case.name);
            }
            (actual, expected) => panic!("{}: {actual:?} != {expected:?}", case.name),
        }
    }
    for case in fixture.uds_negative_response {
        assert_eq!(
            voltlink_core::uds_negative_response_code(case.payload),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.uds_sae_code {
        assert_eq!(
            voltlink_core::uds_sae_code(case.first, case.second),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.uds_failure_type {
        assert_eq!(
            voltlink_core::uds_failure_type_description(case.failure_type),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.uds_status {
        assert_eq!(
            voltlink_core::uds_status_descriptions(case.status),
            case.expected,
            "{}",
            case.name
        );
    }
}

// --- Vehicle profile decoding fixtures (core/fixtures/vehicle_profiles.json) ---

#[derive(Deserialize)]
struct ProfileCase {
    name: String,
    profile: String,
    command: String,
    raw_response: String,
    expected: Vec<serde_json::Value>,
}

fn profile_kind(name: &str) -> voltlink_core::VehicleProfileKind {
    use voltlink_core::VehicleProfileKind::*;
    match name {
        "generic_obd2" => GenericObd2,
        "mercedes_eqa250" => MercedesEqa250,
        "mercedes_eqa_obdb" => MercedesEqaObdb,
        "volkswagen_meb" => VolkswagenMeb,
        "hyundai_kia_egmp" => HyundaiKiaEgmp,
        "nissan_leaf_ze1" => NissanLeafZe1,
        other => panic!("unknown profile {other}"),
    }
}

fn reading_json(reading: &voltlink_core::ProfileReading) -> serde_json::Value {
    use serde_json::json;
    use voltlink_core::ProfileReading::*;
    match reading {
        Speed { kmh } => json!({"kind": "speed", "kmh": kmh}),
        Power {
            voltage,
            current,
            power_kw,
        } => json!({
            "kind": "power",
            "voltage": voltage,
            "current": current,
            "power_kw": power_kw,
        }),
        PackVoltage { volts } => json!({"kind": "pack_voltage", "volts": volts}),
        PackCurrent { amps } => json!({"kind": "pack_current", "amps": amps}),
        Soc { percent } => json!({"kind": "soc", "percent": percent}),
        Soh { percent } => json!({"kind": "soh", "percent": percent}),
        Aux12V { volts } => json!({"kind": "aux12_v", "volts": volts}),
        MotorStats { rpm, torque } => {
            json!({"kind": "motor_stats", "rpm": rpm, "torque": torque})
        }
        MotorRpm { rpm } => json!({"kind": "motor_rpm", "rpm": rpm}),
        MotorTorque { torque } => json!({"kind": "motor_torque", "torque": torque}),
        ChargingStats { kw_rate, ac_or_dc } => json!({
            "kind": "charging_stats",
            "kw_rate": kw_rate,
            "ac_or_dc": ac_or_dc,
        }),
        FuelLevel { percent } => json!({"kind": "fuel_level", "percent": percent}),
        ThrottlePosition { percent } => {
            json!({"kind": "throttle_position", "percent": percent})
        }
        EngineLoad { percent } => json!({"kind": "engine_load", "percent": percent}),
        CoolantTemp { celsius } => json!({"kind": "coolant_temp", "celsius": celsius}),
        IntakeAirTemp { celsius } => json!({"kind": "intake_air_temp", "celsius": celsius}),
        AmbientAirTemp { celsius } => {
            json!({"kind": "ambient_air_temp", "celsius": celsius})
        }
        Maf { grams_per_sec } => {
            json!({"kind": "maf", "grams_per_sec": grams_per_sec})
        }
        ManifoldPressure { kpa } => json!({"kind": "manifold_pressure", "kpa": kpa}),
        OilTemp { celsius } => json!({"kind": "oil_temp", "celsius": celsius}),
        TimingAdvance { degrees } => json!({"kind": "timing_advance", "degrees": degrees}),
        BarometricPressure { kpa } => json!({"kind": "barometric_pressure", "kpa": kpa}),
        VehicleRange { km } => json!({"kind": "vehicle_range", "km": km}),
        CommunityMetric { metric, value } => {
            json!({"kind": "community_metric", "metric": metric, "value": value})
        }
    }
}

fn assert_json_close(actual: &serde_json::Value, expected: &serde_json::Value, context: &str) {
    match (actual, expected) {
        (serde_json::Value::Number(a), serde_json::Value::Number(e)) => {
            let (Some(a), Some(e)) = (a.as_f64(), e.as_f64()) else {
                panic!("{context}: non-f64 number {a:?} vs {e:?}");
            };
            assert!(
                (a - e).abs() <= 1e-9 * e.abs().max(1.0),
                "{context}: {a} != {e}"
            );
        }
        (serde_json::Value::Object(a), serde_json::Value::Object(e)) => {
            assert_eq!(a.len(), e.len(), "{context}: key count");
            for (key, e_value) in e {
                let a_value = a
                    .get(key)
                    .unwrap_or_else(|| panic!("{context}: missing {key}"));
                assert_json_close(a_value, e_value, &format!("{context}.{key}"));
            }
        }
        (serde_json::Value::Array(a), serde_json::Value::Array(e)) => {
            assert_eq!(a.len(), e.len(), "{context}: length");
            for (index, (a_value, e_value)) in a.iter().zip(e).enumerate() {
                assert_json_close(a_value, e_value, &format!("{context}[{index}]"));
            }
        }
        _ => assert_eq!(actual, expected, "{context}"),
    }
}

#[test]
fn vehicle_profiles() {
    let path = format!(
        "{}/../fixtures/vehicle_profiles.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let cases: Vec<ProfileCase> =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in cases {
        let kind = profile_kind(&case.profile);
        let actual: Vec<serde_json::Value> = voltlink_core::profile_parse_responses(
            kind,
            case.command.clone(),
            case.raw_response.clone(),
        )
        .iter()
        .map(reading_json)
        .collect();
        assert_eq!(actual.len(), case.expected.len(), "{}: count", case.name);
        for (index, (actual, expected)) in actual.iter().zip(&case.expected).enumerate() {
            assert_json_close(actual, expected, &format!("{}[{index}]", case.name));
        }
        let primary = voltlink_core::profile_parse_response(kind, case.command, case.raw_response);
        assert_eq!(
            primary.is_some(),
            !actual.is_empty(),
            "{}: single reading presence",
            case.name
        );
    }
}

#[derive(Deserialize)]
struct ProfileMetadataCase {
    profile: String,
    initialization_commands: Vec<String>,
    polling_commands: Vec<String>,
    supported_metrics: Vec<String>,
    battery_usable_capacity_kwh: f64,
    battery_gross_capacity_kwh: Option<f64>,
    estimated_full_range_km: Option<f64>,
    retain_unverified_polling_commands: bool,
    diagnostic_modules: Vec<ProfileDiagnosticModuleFixture>,
}

#[derive(Deserialize)]
struct ProfileDiagnosticModuleFixture {
    name: String,
    request_header: String,
    response_header: String,
}

#[test]
fn vehicle_profile_metadata_matches_native_baseline() {
    for case in load::<ProfileMetadataCase>("vehicle_profile_metadata.json") {
        let config = voltlink_core::profile_configuration(profile_kind(&case.profile));
        assert_eq!(
            config.initialization_commands, case.initialization_commands,
            "{}",
            case.profile
        );
        assert_eq!(
            config.polling_commands, case.polling_commands,
            "{}",
            case.profile
        );
        assert_eq!(
            config.supported_metrics, case.supported_metrics,
            "{}",
            case.profile
        );
        assert_eq!(
            config.battery_usable_capacity_kwh, case.battery_usable_capacity_kwh,
            "{}",
            case.profile
        );
        assert_eq!(
            config.battery_gross_capacity_kwh, case.battery_gross_capacity_kwh,
            "{}",
            case.profile
        );
        assert_eq!(
            config.estimated_full_range_km, case.estimated_full_range_km,
            "{}",
            case.profile
        );
        assert_eq!(
            config.retain_unverified_polling_commands, case.retain_unverified_polling_commands,
            "{}",
            case.profile
        );
        assert_eq!(
            config
                .diagnostic_modules
                .iter()
                .map(|module| (
                    &module.name,
                    &module.request_header,
                    &module.response_header
                ))
                .collect::<Vec<_>>(),
            case.diagnostic_modules
                .iter()
                .map(|module| (
                    &module.name,
                    &module.request_header,
                    &module.response_header
                ))
                .collect::<Vec<_>>(),
            "{}",
            case.profile
        );
    }
}

// --- History summary fixtures (core/fixtures/history_summaries.json) ---

#[derive(Deserialize)]
struct BatteryHealthFixture {
    battery_health: Vec<BatteryHealthCase>,
    charging_history: Vec<ChargingHistoryCase>,
}

#[derive(Deserialize)]
struct BatteryHealthCase {
    name: String,
    points: Vec<BatteryHealthSampleFixture>,
    expected: Option<BatteryHealthExpected>,
}

#[derive(Deserialize)]
struct BatteryHealthSampleFixture {
    timestamp_s: f64,
    soh_pct: f64,
}

#[derive(Deserialize, Debug)]
struct BatteryHealthExpected {
    sample_count: u32,
    first_soh_pct: f64,
    latest_soh_pct: f64,
    observed_days: f64,
    change_pct: f64,
    annualized_change_pct: Option<f64>,
}

#[derive(Deserialize)]
struct ChargingHistoryCase {
    name: String,
    sessions: Vec<ChargingSessionFixture>,
    since_ms: i64,
    price_per_kwh: f64,
    expected: ChargingHistoryExpected,
}

#[derive(Deserialize)]
struct ChargingSessionFixture {
    start_ms: i64,
    end_ms: Option<i64>,
    total_kwh_delivered: f64,
    is_dc_charging: bool,
}

#[derive(Deserialize)]
struct ChargingHistoryExpected {
    session_count: u32,
    energy_kwh: f64,
    cost: f64,
    has_cost: bool,
    dc_sessions: u32,
    ac_sessions: u32,
    average_power_kw: f64,
}

#[test]
fn history_summaries() {
    let path = format!(
        "{}/../fixtures/history_summaries.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: BatteryHealthFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in fixture.battery_health {
        let points: Vec<voltlink_core::BatteryHealthSample> = case
            .points
            .iter()
            .map(|p| voltlink_core::BatteryHealthSample {
                timestamp_s: p.timestamp_s,
                soh_pct: p.soh_pct,
            })
            .collect();
        let actual = voltlink_core::battery_health_summarize(points);
        match (actual, case.expected) {
            (None, None) => {}
            (Some(actual), Some(expected)) => {
                assert_eq!(actual.sample_count, expected.sample_count, "{}", case.name);
                assert_close(
                    Some(actual.first_soh_pct),
                    Some(expected.first_soh_pct),
                    1e-9,
                    &case.name,
                );
                assert_close(
                    Some(actual.latest_soh_pct),
                    Some(expected.latest_soh_pct),
                    1e-9,
                    &case.name,
                );
                assert_close(
                    Some(actual.observed_days),
                    Some(expected.observed_days),
                    1e-9,
                    &case.name,
                );
                assert_close(
                    Some(actual.change_pct),
                    Some(expected.change_pct),
                    1e-9,
                    &case.name,
                );
                assert_close(
                    actual.annualized_change_pct,
                    expected.annualized_change_pct,
                    1e-9,
                    &case.name,
                );
            }
            (actual, expected) => panic!("{}: {actual:?} != {expected:?}", case.name),
        }
    }

    assert_eq!(
        voltlink_core::battery_health_minimum_annualization_days(),
        14.0
    );

    for case in fixture.charging_history {
        let sessions: Vec<voltlink_core::ChargingHistorySession> = case
            .sessions
            .iter()
            .map(|s| voltlink_core::ChargingHistorySession {
                start_ms: s.start_ms,
                end_ms: s.end_ms,
                total_kwh_delivered: s.total_kwh_delivered,
                is_dc_charging: s.is_dc_charging,
            })
            .collect();
        let actual =
            voltlink_core::charging_history_summarize(sessions, case.since_ms, case.price_per_kwh);
        let expected = case.expected;
        assert_eq!(
            actual.session_count, expected.session_count,
            "{}",
            case.name
        );
        assert_close(
            Some(actual.energy_kwh),
            Some(expected.energy_kwh),
            1e-9,
            &case.name,
        );
        assert_close(Some(actual.cost), Some(expected.cost), 1e-9, &case.name);
        assert_eq!(actual.has_cost, expected.has_cost, "{}", case.name);
        assert_eq!(actual.dc_sessions, expected.dc_sessions, "{}", case.name);
        assert_eq!(actual.ac_sessions, expected.ac_sessions, "{}", case.name);
        assert_close(
            Some(actual.average_power_kw),
            Some(expected.average_power_kw),
            1e-9,
            &case.name,
        );
    }
}

// --- Charging session rules (core/fixtures/charging_session.json) ---

#[derive(Deserialize)]
struct ActiveChargingCase {
    name: String,
    is_charging: bool,
    has_fresh_speed: bool,
    speed_kmh: f64,
    expected: bool,
}

#[derive(Deserialize)]
struct ConfirmationCase {
    name: String,
    is_demo: bool,
    first_seen_ms: i64,
    now_ms: i64,
    expected: bool,
}

#[derive(Deserialize)]
struct EnergyIncrementCase {
    name: String,
    power_kw: f64,
    interval_seconds: f64,
    expected: f64,
}

#[derive(Deserialize)]
struct CurveSampleCase {
    name: String,
    last_soc_pct: Option<f64>,
    last_at_ms: Option<i64>,
    soc_pct: f64,
    now_ms: i64,
    min_interval_seconds: f64,
    expected: bool,
}

#[derive(Deserialize)]
struct TrivialSessionCase {
    name: String,
    duration_seconds: f64,
    energy_kwh: f64,
    expected: bool,
}

#[derive(Deserialize)]
struct PlausibleValueCase {
    name: String,
    value: Option<f64>,
    expected: bool,
}

#[derive(Deserialize)]
struct ChargingSessionRulesFixture {
    active: Vec<ActiveChargingCase>,
    confirmation: Vec<ConfirmationCase>,
    energy_increment: Vec<EnergyIncrementCase>,
    curve_sample: Vec<CurveSampleCase>,
    trivial: Vec<TrivialSessionCase>,
    battery_temp: Vec<PlausibleValueCase>,
    range: Vec<PlausibleValueCase>,
}

#[test]
fn charging_session() {
    let path = format!(
        "{}/../fixtures/charging_session.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: ChargingSessionRulesFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in fixture.active {
        assert_eq!(
            charging_is_actively_charging(case.is_charging, case.has_fresh_speed, case.speed_kmh),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.confirmation {
        assert_eq!(
            charging_confirmation_ready(case.is_demo, case.first_seen_ms, case.now_ms),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.energy_increment {
        assert_close(
            Some(charging_energy_increment_kwh(
                case.power_kw,
                case.interval_seconds,
            )),
            Some(case.expected),
            1e-9,
            &case.name,
        );
    }
    for case in fixture.curve_sample {
        assert_eq!(
            charging_curve_sample_due(
                case.last_soc_pct,
                case.last_at_ms,
                case.soc_pct,
                case.now_ms,
                case.min_interval_seconds,
            ),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.trivial {
        assert_eq!(
            charging_session_is_trivial(case.duration_seconds, case.energy_kwh),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.battery_temp {
        assert_eq!(
            charging_battery_temp_plausible(case.value.unwrap_or(f64::NAN)),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.range {
        assert_eq!(
            charging_range_plausible(case.value),
            case.expected,
            "{}",
            case.name
        );
    }
    assert_eq!(charging_curve_max_samples(), 720);
}

// --- Trip session rules (core/fixtures/trip_session.json) ---

#[derive(Deserialize)]
struct AutoStartCase {
    name: String,
    has_fresh_speed: bool,
    speed_kmh: f64,
    has_power_data: bool,
    requires_power_for_auto_start: bool,
    expected: bool,
}

#[derive(Deserialize)]
struct StationaryCase {
    name: String,
    is_charging: bool,
    has_fresh_speed: bool,
    speed_kmh: f64,
    expected: bool,
}

#[derive(Deserialize)]
struct CountdownCase {
    name: String,
    delay_seconds: i64,
    elapsed_seconds: i64,
    expected: i64,
}

#[derive(Deserialize)]
struct TripSessionFixture {
    auto_start: Vec<AutoStartCase>,
    stationary: Vec<StationaryCase>,
    countdown: Vec<CountdownCase>,
}

#[test]
fn trip_session() {
    let path = format!(
        "{}/../fixtures/trip_session.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let fixture: TripSessionFixture =
        serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();

    for case in fixture.auto_start {
        assert_eq!(
            trip_should_auto_start(
                case.has_fresh_speed,
                case.speed_kmh,
                case.has_power_data,
                case.requires_power_for_auto_start,
            ),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.stationary {
        assert_eq!(
            trip_is_stationary(case.is_charging, case.has_fresh_speed, case.speed_kmh),
            case.expected,
            "{}",
            case.name
        );
    }
    for case in fixture.countdown {
        assert_eq!(
            trip_stationary_seconds_remaining(case.delay_seconds, case.elapsed_seconds),
            case.expected,
            "{}",
            case.name
        );
    }
}
