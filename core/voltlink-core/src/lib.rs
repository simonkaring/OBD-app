//! VoltLink shared core: pure, I/O-free logic called from the iOS and Android apps
//! through UniFFI. Native code owns BLE, timing, persistence and UI.

mod abrp_expr;
mod charging_power_estimator;
mod charging_session;
mod charging_session_math;
mod charging_time_estimator;
mod community_contribution;
mod demo_simulation;
mod dtc;
mod freeze_frame;
mod history_summaries;
mod isotp;
mod service_reminder;
mod telemetry_plausibility;
mod trip_export;
mod trip_history_insights;
mod trip_math;
mod trip_session;
mod units;
mod vehicle_catalog;
mod vehicle_profiles;

pub use charging_power_estimator::{
    ChargingPowerOutcome, ChargingPowerResult, ChargingPowerSample,
};
pub use charging_time_estimator::ChargingCurvePoint;
pub use community_contribution::{CommunityContributionEntry, CommunityContributionMetric};
pub use demo_simulation::{DemoScenarioKind, DemoSimulationState};
pub use dtc::UdsDtc;
pub use freeze_frame::{FreezeFrameOrderedValue, FreezeFrameSignalKind};
pub use history_summaries::{
    BatteryHealthSample, BatteryHealthSummary, ChargingHistorySession, ChargingHistorySummary,
};
pub use telemetry_plausibility::{CommunityMetric, TelemetryCheck};
pub use trip_export::{ChargingExportData, TripExportData, TripExportSample};
pub use trip_history_insights::{TripHistoryEntry, TripHistorySummary};
pub use trip_math::TripMathProgress;
pub use units::{DistanceSystem, PowerScale, TemperatureScale};
pub use vehicle_catalog::{
    CatalogPowertrain, CatalogTelemetrySupport, VehicleCatalogBrand, VehicleCatalogFamily,
    VehicleCatalogModel,
};
pub use vehicle_profiles::{
    ProfileDiagnosticModule, ProfileReading, VehicleProfileConfiguration, VehicleProfileKind,
};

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

/// SAE J1979 PID for a freeze-frame signal.
#[uniffi::export]
pub fn freeze_frame_pid(signal: FreezeFrameSignalKind) -> u8 {
    signal.pid()
}

/// UI label for a freeze-frame signal.
#[uniffi::export]
pub fn freeze_frame_label(signal: FreezeFrameSignalKind) -> String {
    signal.label().to_string()
}

/// Display unit for a freeze-frame signal.
#[uniffi::export]
pub fn freeze_frame_unit(signal: FreezeFrameSignalKind) -> Option<String> {
    signal.unit().map(str::to_string)
}

/// Mode 02 request for frame 0, e.g. `020D00` for vehicle speed.
#[uniffi::export]
pub fn freeze_frame_command(signal: FreezeFrameSignalKind) -> String {
    signal.command()
}

/// Decodes one freeze-frame payload using the PID's SAE J1979 scaling.
#[uniffi::export]
pub fn freeze_frame_decode(signal: FreezeFrameSignalKind, bytes: Vec<u8>) -> Option<f64> {
    signal.decode(&bytes)
}

/// Formats a decoded freeze-frame value for the diagnostic sheet.
#[uniffi::export]
pub fn freeze_frame_display(signal: FreezeFrameSignalKind, value: f64) -> String {
    signal.display(value)
}

/// Extracts a signal from a raw ELM327 Mode 02 response; `None` for negative/no data.
#[uniffi::export]
pub fn freeze_frame_parse(signal: FreezeFrameSignalKind, raw_response: String) -> Option<f64> {
    signal.parse(&raw_response)
}

/// Recorded frame values in the stable signal order the UI renders.
#[uniffi::export]
pub fn freeze_frame_ordered_values(
    frames: std::collections::HashMap<String, String>,
) -> Vec<FreezeFrameOrderedValue> {
    freeze_frame::ordered_values(&frames)
}

/// Delivered energy over elapsed time, in kilowatts; `None` when too short or invalid.
#[uniffi::export]
pub fn charging_average_power_kw(energy_kwh: f64, elapsed_seconds: f64) -> Option<f64> {
    charging_session_math::average_power_kw(energy_kwh, elapsed_seconds)
}

/// True when a charging reading is active (charging and not moving, or stale speed).
#[uniffi::export]
pub fn charging_is_actively_charging(
    is_charging: bool,
    has_fresh_speed: bool,
    speed_kmh: f64,
) -> bool {
    charging_session::is_actively_charging(is_charging, has_fresh_speed, speed_kmh)
}

/// True when a candidate charging session has been observed long enough to record.
#[uniffi::export]
pub fn charging_confirmation_ready(is_demo: bool, first_seen_ms: i64, now_ms: i64) -> bool {
    charging_session::confirmation_ready(is_demo, first_seen_ms, now_ms)
}

/// Energy added by one polling interval, in kilowatt-hours.
#[uniffi::export]
pub fn charging_energy_increment_kwh(power_kw: f64, interval_seconds: f64) -> f64 {
    charging_session::energy_increment_kwh(power_kw, interval_seconds)
}

/// True when the charge curve should take a sample at this state of charge and time.
#[uniffi::export]
pub fn charging_curve_sample_due(
    last_soc_pct: Option<f64>,
    last_at_ms: Option<i64>,
    soc_pct: f64,
    now_ms: i64,
    min_interval_seconds: f64,
) -> bool {
    charging_session::curve_sample_due(
        last_soc_pct,
        last_at_ms,
        soc_pct,
        now_ms,
        min_interval_seconds,
    )
}

/// True when a session is too short and delivered too little energy to keep.
#[uniffi::export]
pub fn charging_session_is_trivial(duration_seconds: f64, energy_kwh: f64) -> bool {
    charging_session::is_trivial(duration_seconds, energy_kwh)
}

/// True when a battery temperature reading is inside the plausible pack range.
#[uniffi::export]
pub fn charging_battery_temp_plausible(value: f64) -> bool {
    charging_session::battery_temp_plausible(value)
}

/// True when an optional range reading is present, finite and positive.
#[uniffi::export]
pub fn charging_range_plausible(value: Option<f64>) -> bool {
    charging_session::range_plausible(value)
}

/// Maximum curve points kept for one charging session.
#[uniffi::export]
pub fn charging_curve_max_samples() -> u32 {
    charging_session::MAX_CURVE_SAMPLES
}

/// Whether a service-distance reading should raise a reminder now.
#[uniffi::export]
pub fn service_reminder_should_remind(
    remaining_km: f64,
    threshold_km: f64,
    last_notified_at_ms: Option<i64>,
    enabled: bool,
    at_ms: i64,
) -> bool {
    service_reminder::should_remind(
        remaining_km,
        threshold_km,
        last_notified_at_ms,
        enabled,
        at_ms,
    )
}

/// Threshold above which charging is treated as a tapering DC session.
#[uniffi::export]
pub fn charging_dc_power_threshold_kw() -> f64 {
    charging_time_estimator::DC_POWER_THRESHOLD_KW
}

/// State of charge where the fallback DC taper starts.
#[uniffi::export]
pub fn charging_taper_start_soc() -> f64 {
    charging_time_estimator::TAPER_START_SOC
}

/// Fraction of the current rate still delivered near 100% in the fallback taper.
#[uniffi::export]
pub fn charging_taper_floor_ratio() -> f64 {
    charging_time_estimator::TAPER_FLOOR_RATIO
}

/// Percentage points over which the fallback taper decays.
#[uniffi::export]
pub fn charging_taper_decay_soc() -> f64 {
    charging_time_estimator::TAPER_DECAY_SOC
}

/// Largest estimate shown, in seconds; beyond this the inputs are implausible.
#[uniffi::export]
pub fn charging_maximum_estimate() -> f64 {
    charging_time_estimator::MAXIMUM_ESTIMATE
}

/// Seconds needed to charge from `current_soc` to `target_soc`.
#[uniffi::export]
pub fn charging_seconds_to_target(
    current_soc: f64,
    target_soc: f64,
    current_power_kw: f64,
    capacity_kwh: f64,
    observed_curve: Vec<ChargingCurvePoint>,
) -> Option<f64> {
    charging_time_estimator::seconds_to_target(
        current_soc,
        target_soc,
        current_power_kw,
        capacity_kwh,
        &observed_curve,
    )
}

/// Charge rate expected at a future state of charge.
#[uniffi::export]
pub fn charging_projected_power_kw(
    soc: f64,
    current_soc: f64,
    current_power_kw: f64,
    observed_curve: Vec<ChargingCurvePoint>,
) -> f64 {
    charging_time_estimator::projected_power_kw(soc, current_soc, current_power_kw, &observed_curve)
}

/// Negative kW-per-percent slope from the newest part of the curve, if measurable.
#[uniffi::export]
pub fn charging_observed_taper_slope(curve: Vec<ChargingCurvePoint>) -> Option<f64> {
    charging_time_estimator::observed_taper_slope(&curve)
}

/// True when every value in a decoded telemetry update is finite and plausible.
#[uniffi::export]
pub fn telemetry_is_plausible(update: TelemetryCheck) -> bool {
    telemetry_plausibility::is_plausible(&update)
}

/// Applies one SOC reading to the charging-power history window.
#[uniffi::export]
pub fn charging_power_update(
    history: Vec<ChargingPowerSample>,
    soc_pct: f64,
    capacity_kwh: f64,
    timestamp_ms: i64,
    charging_permitted: bool,
    measured_at_ms: Option<i64>,
) -> ChargingPowerResult {
    charging_power_estimator::update_charging_power(
        history,
        soc_pct,
        capacity_kwh,
        timestamp_ms,
        charging_permitted,
        measured_at_ms,
    )
}

/// True when an adapter response is empty or reports an error/negative response.
#[uniffi::export]
pub fn dtc_is_failure_response(raw: String) -> bool {
    dtc::is_failure_response(&raw)
}

/// DTC codes from every responding ECU's Mode 03/07 payload, deduped in arrival order.
#[uniffi::export]
pub fn dtc_parse_response(hex: String, service_byte: u8) -> Vec<String> {
    dtc::parse_response(&hex, service_byte)
}

/// True when every payload starting with `service_byte` has a count byte and all its codes.
#[uniffi::export]
pub fn dtc_buckets_valid(hex: String, service_byte: u8) -> bool {
    dtc::buckets_valid(&hex, service_byte)
}

/// Decodes a UDS `59 02` fault-memory payload; `None` for any other response.
#[uniffi::export]
pub fn uds_dtc_codes(payload: String) -> Option<Vec<UdsDtc>> {
    dtc::uds_codes(&payload)
}

/// Negative response code for a `7F 19 xx` answer, else `None`.
#[uniffi::export]
pub fn uds_negative_response_code(payload: String) -> Option<u8> {
    dtc::uds_negative_response_code(&payload)
}

/// Two-byte SAE J2012 notation, e.g. `P0DE6`.
#[uniffi::export]
pub fn uds_sae_code(first: u8, second: u8) -> String {
    dtc::uds_sae_code(first, second)
}

/// Text for the ISO 14229 failure-type byte.
#[uniffi::export]
pub fn uds_failure_type_description(failure_type: u8) -> String {
    dtc::uds_failure_type_description(failure_type)
}

/// Names of the ISO 14229 status bits that are set, in bit order.
#[uniffi::export]
pub fn uds_status_descriptions(status: u8) -> Vec<String> {
    dtc::uds_status_descriptions(status)
}

/// Trip CSV file contents.
#[uniffi::export]
pub fn trip_export_csv(trip: TripExportData) -> String {
    trip_export::trip_csv(&trip)
}

/// Charge-session CSV file contents.
#[uniffi::export]
pub fn charging_export_csv(session: ChargingExportData) -> String {
    trip_export::charging_csv(&session)
}

/// Trip GPX file contents; the track name uses the caller's local time via
/// `utc_offset_minutes`, while ISO timestamps stay UTC.
#[uniffi::export]
pub fn trip_export_gpx(trip: TripExportData, utc_offset_minutes: i32) -> String {
    trip_export::trip_gpx(&trip, utc_offset_minutes)
}

/// Export filename for a trip, stamped with the start date in the caller's local time.
#[uniffi::export]
pub fn trip_export_filename(
    start_time_ms: i64,
    file_extension: String,
    utc_offset_minutes: i32,
) -> String {
    trip_export::trip_filename(start_time_ms, &file_extension, utc_offset_minutes)
}

/// Export filename for a charging session, stamped with the start date in the
/// caller's local time.
#[uniffi::export]
pub fn charging_export_filename(
    start_time_ms: i64,
    file_extension: String,
    utc_offset_minutes: i32,
) -> String {
    trip_export::charging_filename(start_time_ms, &file_extension, utc_offset_minutes)
}

/// Period summary over completed trips starting at or after `since_ms`.
#[uniffi::export]
pub fn trip_history_summarize(
    trips: Vec<TripHistoryEntry>,
    since_ms: i64,
    price_per_kwh: f64,
) -> TripHistorySummary {
    trip_history_insights::summarize(&trips, since_ms, price_per_kwh)
}

/// Current community-contribution document schema version.
#[uniffi::export]
pub fn community_current_schema_version() -> u32 {
    community_contribution::current_schema_version()
}

/// Maximum response length kept in a community contribution.
#[uniffi::export]
pub fn community_maximum_response_length() -> u32 {
    community_contribution::maximum_response_length()
}

/// Suggested filename for a community contribution.
#[uniffi::export]
pub fn community_suggested_filename(vehicle_name: String) -> String {
    community_contribution::suggested_filename(&vehicle_name)
}

/// True when an adapter response is an error or carries no data.
#[uniffi::export]
pub fn community_is_failure_response(raw: String) -> bool {
    community_contribution::is_failure_response(&raw)
}

/// ELM-cleaned response with line breaks flattened to spaces and capped in length.
#[uniffi::export]
pub fn community_cleaned_response(raw: String) -> String {
    community_contribution::cleaned_response(&raw)
}

/// Pretty-printed, key-sorted JSON for a community contribution.
#[uniffi::export]
pub fn community_contribution_json(
    vehicle_name: String,
    profile_id: String,
    app_version: String,
    generated_at_ms: i64,
    notes: String,
    entries: Vec<CommunityContributionEntry>,
) -> String {
    community_contribution::contribution_json(
        &vehicle_name,
        &profile_id,
        &app_version,
        generated_at_ms,
        &notes,
        &entries,
    )
}

/// Kilometres in the selected distance unit.
#[uniffi::export]
pub fn units_distance_value(kilometers: f64, unit: DistanceSystem) -> f64 {
    units::distance_value(kilometers, unit)
}

/// Kilometres per hour in the selected speed unit.
#[uniffi::export]
pub fn units_speed_value(kilometers_per_hour: f64, unit: DistanceSystem) -> f64 {
    units::speed_value(kilometers_per_hour, unit)
}

/// Celsius in the selected temperature unit.
#[uniffi::export]
pub fn units_temperature_value(celsius: f64, unit: TemperatureScale) -> f64 {
    units::temperature_value(celsius, unit)
}

/// Kilowatts in the selected power unit.
#[uniffi::export]
pub fn units_power_value(kilowatts: f64, unit: PowerScale) -> f64 {
    units::power_value(kilowatts, unit)
}

/// Kilowatt-hours per 100 km in the selected distance unit.
#[uniffi::export]
pub fn units_efficiency_value(kilowatt_hours_per_100_kilometers: f64, unit: DistanceSystem) -> f64 {
    units::efficiency_value(kilowatt_hours_per_100_kilometers, unit)
}

/// Symbol for a distance or speed unit.
#[uniffi::export]
pub fn units_distance_symbol(unit: DistanceSystem) -> String {
    units::distance_symbol(unit)
}

/// Symbol for a speed unit.
#[uniffi::export]
pub fn units_speed_symbol(unit: DistanceSystem) -> String {
    units::speed_symbol(unit)
}

/// Symbol for a temperature unit.
#[uniffi::export]
pub fn units_temperature_symbol(unit: TemperatureScale) -> String {
    units::temperature_symbol(unit)
}

/// Symbol for a power unit.
#[uniffi::export]
pub fn units_power_symbol(unit: PowerScale) -> String {
    units::power_symbol(unit)
}

/// Unit label for consumption, e.g. `kWh/100mi`.
#[uniffi::export]
pub fn units_efficiency_symbol(unit: DistanceSystem) -> String {
    units::efficiency_symbol(unit)
}

/// Advances one 5 Hz demo-simulation tick for a scenario and returns the new state.
#[uniffi::export]
pub fn demo_simulate_step(
    state: DemoSimulationState,
    scenario: DemoScenarioKind,
    simulation_step: f64,
    speed_override: Option<f64>,
    throttle_override: Option<f64>,
    regen_override: Option<f64>,
) -> DemoSimulationState {
    demo_simulation::simulate_step(
        state,
        scenario,
        simulation_step,
        speed_override,
        throttle_override,
        regen_override,
    )
}

/// Hand-maintained EQA 250 (verified profile) catalog row.
#[uniffi::export]
pub fn vehicle_catalog_default_model() -> VehicleCatalogModel {
    vehicle_catalog::default_model()
}

/// Hand-maintained EQA 250 OBDb community catalog row.
#[uniffi::export]
pub fn vehicle_catalog_eqa_obdb_model() -> VehicleCatalogModel {
    vehicle_catalog::eqa_obdb_model()
}

/// Generic EV fallback catalog row.
#[uniffi::export]
pub fn vehicle_catalog_generic_ev_model() -> VehicleCatalogModel {
    vehicle_catalog::generic_ev_model()
}

/// Parses and normalizes the bundled vehicle catalog JSON; blank/malformed input falls back.
#[uniffi::export]
pub fn vehicle_catalog_parse(json: String) -> Vec<VehicleCatalogBrand> {
    vehicle_catalog::parse_catalog(&json)
}

/// Expands a catalog year label, newest year first.
#[uniffi::export]
pub fn vehicle_catalog_model_years(years: String, latest_year: i32) -> Vec<i32> {
    vehicle_catalog::model_years(&years, latest_year)
}

/// Union of model years across a family's variant labels, newest first.
#[uniffi::export]
pub fn vehicle_catalog_family_years(years: Vec<String>, latest_year: i32) -> Vec<i32> {
    vehicle_catalog::family_years(&years, latest_year)
}

/// True when a catalog row matches a free-text query (including expanded model years).
#[uniffi::export]
pub fn vehicle_catalog_matches_query(
    model: VehicleCatalogModel,
    query: String,
    latest_year: i32,
) -> bool {
    vehicle_catalog::matches_query(&model, &query, latest_year)
}

/// Groups catalog rows into families (explicit family ID, or legacy display metadata).
#[uniffi::export]
pub fn vehicle_catalog_model_families(
    models: Vec<VehicleCatalogModel>,
) -> Vec<VehicleCatalogFamily> {
    vehicle_catalog::model_families(&models)
}

/// Catalog rows offering a decoder for the same car, one per distinct profile.
#[uniffi::export]
pub fn vehicle_catalog_profile_options(
    models: Vec<VehicleCatalogModel>,
    selected_model_id: Option<String>,
    current_profile_id: String,
) -> Vec<VehicleCatalogModel> {
    vehicle_catalog::profile_options(&models, selected_model_id.as_deref(), &current_profile_id)
}

/// ABRP tables offered next to a compiled-in decoder for the same car.
#[uniffi::export]
pub fn vehicle_catalog_profile_alternatives(profile_id: String) -> Vec<String> {
    vehicle_catalog::profile_alternatives(&profile_id)
}

/// True when an idle trip tracker should start a trip from this snapshot.
#[uniffi::export]
pub fn trip_should_auto_start(
    has_fresh_speed: bool,
    speed_kmh: f64,
    has_power_data: bool,
    requires_power_for_auto_start: bool,
) -> bool {
    trip_session::should_auto_start(
        has_fresh_speed,
        speed_kmh,
        has_power_data,
        requires_power_for_auto_start,
    )
}

/// True when a recording trip should arm or keep the stationary countdown.
#[uniffi::export]
pub fn trip_is_stationary(is_charging: bool, has_fresh_speed: bool, speed_kmh: f64) -> bool {
    trip_session::is_stationary(is_charging, has_fresh_speed, speed_kmh)
}

/// Seconds left on the auto-stop countdown, floored at zero.
#[uniffi::export]
pub fn trip_stationary_seconds_remaining(delay_seconds: i64, elapsed_seconds: i64) -> i64 {
    trip_session::stationary_seconds_remaining(delay_seconds, elapsed_seconds)
}

/// Adds one interval of travel and energy to a trip in progress.
#[allow(clippy::too_many_arguments)]
#[uniffi::export]
pub fn trip_math_advance(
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
) -> TripMathProgress {
    trip_math::advance(
        distance_km,
        kwh_used,
        kwh_recovered,
        energy_complete,
        interval_seconds,
        speed_kmh,
        power_kw,
        has_fresh_speed,
        has_fresh_power,
        has_power_data,
        is_charging,
    )
}

/// Whether GPS distance should be used instead of fresh vehicle speed.
#[uniffi::export]
pub fn trip_use_gps_distance(has_fresh_vehicle_speed: bool, has_gps_distance: bool) -> bool {
    trip_math::use_gps_distance(has_fresh_vehicle_speed, has_gps_distance)
}

/// Whether this trip interval had a usable distance source.
#[uniffi::export]
pub fn trip_distance_interval_complete(interval_seconds: f64, has_speed_source: bool) -> bool {
    trip_math::distance_interval_complete(interval_seconds, has_speed_source)
}

/// Great-circle distance between GPS fixes in meters, with invalid/jump rejection.
#[uniffi::export]
pub fn trip_gps_distance_meters(lat1: f64, lon1: f64, lat2: f64, lon2: f64) -> f64 {
    trip_math::gps_distance_meters(lat1, lon1, lat2, lon2)
}

/// Every reading a profile emits for one response command.
#[uniffi::export]
pub fn profile_configuration(profile: VehicleProfileKind) -> VehicleProfileConfiguration {
    vehicle_profiles::configuration(profile)
}

/// Every reading a profile emits for one response command.
#[uniffi::export]
pub fn profile_parse_responses(
    profile: VehicleProfileKind,
    command: String,
    raw_response: String,
) -> Vec<ProfileReading> {
    vehicle_profiles::parse_responses(profile, &command, &raw_response)
}

/// Primary reading a profile emits for one response command, if any.
#[uniffi::export]
pub fn profile_parse_response(
    profile: VehicleProfileKind,
    command: String,
    raw_response: String,
) -> Option<ProfileReading> {
    vehicle_profiles::parse_response(profile, &command, &raw_response)
}

/// Battery health trend over recorded state-of-health points.
#[uniffi::export]
pub fn battery_health_summarize(points: Vec<BatteryHealthSample>) -> Option<BatteryHealthSummary> {
    history_summaries::battery_health_summarize(&points)
}

/// Minimum observation span before an annualized battery health rate is reported.
#[uniffi::export]
pub fn battery_health_minimum_annualization_days() -> f64 {
    history_summaries::MINIMUM_ANNUALIZATION_DAYS
}

/// Period summary over completed charging sessions starting at or after `since_ms`.
#[uniffi::export]
pub fn charging_history_summarize(
    sessions: Vec<ChargingHistorySession>,
    since_ms: i64,
    price_per_kwh: f64,
) -> ChargingHistorySummary {
    history_summaries::charging_history_summarize(&sessions, since_ms, price_per_kwh)
}
