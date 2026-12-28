//! File exports for recorded trips and charging sessions. Port of iOS and Android
//! `TripExport`: CSV headers and column order, GPX 1.1 layout, ISO-8601 UTC timestamps,
//! dot-decimal numbers, CSV quoting and XML escaping are built here so both apps produce
//! the same files. Callers pass plain values converted from their persistence models.

const MONTHS: [&str; 12] = [
    "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
];

/// One stored telemetry point of a trip.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TripExportSample {
    pub timestamp_ms: i64,
    pub latitude: f64,
    pub longitude: f64,
    pub speed_kmh: f64,
    pub power_kw: f64,
    pub soc_pct: f64,
    pub battery_temp_c: f64,
}

/// Fields of a recorded trip needed for its exports.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TripExportData {
    pub vehicle_name: String,
    pub start_time_ms: i64,
    pub samples: Vec<TripExportSample>,
}

/// Fields of a charging session needed for its CSV export.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ChargingExportData {
    pub start_time_ms: i64,
    pub end_time_ms: Option<i64>,
    pub start_soc_pct: f64,
    pub end_soc_pct: f64,
    pub total_kwh_delivered: f64,
    pub peak_power_kw: f64,
    pub average_power_kw: f64,
    pub location_name: String,
    pub latitude: Option<f64>,
    pub longitude: Option<f64>,
}

struct DateTimeParts {
    year: i64,
    month: u32,
    day: u32,
    hour: u32,
    minute: u32,
    second: u32,
}

/// Civil date and time in UTC from Unix milliseconds, using the proleptic Gregorian
/// calendar (Howard Hinnant's `civil_from_days` algorithm).
fn datetime(epoch_ms: i64) -> DateTimeParts {
    let seconds = epoch_ms.div_euclid(1_000);
    let days = seconds.div_euclid(86_400);
    let day_seconds = seconds.rem_euclid(86_400);
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let year = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = doy - (153 * mp + 2) / 5 + 1;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    DateTimeParts {
        year: if month <= 2 { year + 1 } else { year },
        month: month as u32,
        day: day as u32,
        hour: (day_seconds / 3_600) as u32,
        minute: ((day_seconds % 3_600) / 60) as u32,
        second: (day_seconds % 60) as u32,
    }
}

pub(crate) fn iso8601(epoch_ms: i64) -> String {
    let t = datetime(epoch_ms);
    format!(
        "{:04}-{:02}-{:02}T{:02}:{:02}:{:02}Z",
        t.year, t.month, t.day, t.hour, t.minute, t.second
    )
}

fn date_stamp(epoch_ms: i64) -> String {
    let t = datetime(epoch_ms);
    format!("{:04}-{:02}-{:02}", t.year, t.month, t.day)
}

fn local_epoch_ms(epoch_ms: i64, utc_offset_minutes: i32) -> i64 {
    epoch_ms.saturating_add(i64::from(utc_offset_minutes) * 60_000)
}

fn gpx_name(vehicle_name: &str, start_time_ms: i64, utc_offset_minutes: i32) -> String {
    let t = datetime(local_epoch_ms(start_time_ms, utc_offset_minutes));
    let month = MONTHS[(t.month - 1) as usize];
    format!(
        "{vehicle_name} {} {month} {:04} {:02}:{:02}",
        t.day, t.year, t.hour, t.minute
    )
}

fn number(value: f64) -> String {
    if value.is_finite() {
        format!("{value:.3}")
    } else {
        String::new()
    }
}

fn valid_coordinate(latitude: f64, longitude: f64) -> bool {
    (-90.0..=90.0).contains(&latitude)
        && (-180.0..=180.0).contains(&longitude)
        && !(latitude == 0.0 && longitude == 0.0)
}

fn trip_coordinates(sample: &TripExportSample) -> (String, String) {
    if valid_coordinate(sample.latitude, sample.longitude) {
        (
            format!("{:.6}", sample.latitude),
            format!("{:.6}", sample.longitude),
        )
    } else {
        (String::new(), String::new())
    }
}

fn charging_coordinates(latitude: Option<f64>, longitude: Option<f64>) -> (String, String) {
    match (latitude, longitude) {
        (Some(latitude), Some(longitude)) if valid_coordinate(latitude, longitude) => {
            (format!("{latitude:.6}"), format!("{longitude:.6}"))
        }
        _ => (String::new(), String::new()),
    }
}

fn csv_field(value: &str) -> String {
    if value.chars().any(|c| matches!(c, ',' | '"' | '\n')) {
        format!("\"{}\"", value.replace('"', "\"\""))
    } else {
        value.to_string()
    }
}

fn xml_escape(value: &str) -> String {
    value
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
        .replace('\'', "&apos;")
}

/// Trip CSV: header, samples sorted by time, valid coordinates or empty columns.
pub fn trip_csv(trip: &TripExportData) -> String {
    let mut samples: Vec<&TripExportSample> = trip.samples.iter().collect();
    samples.sort_by_key(|sample| sample.timestamp_ms);
    let mut output =
        String::from("timestamp,latitude,longitude,speed_kmh,power_kw,soc_pct,battery_temp_c\n");
    for sample in samples {
        let (latitude, longitude) = trip_coordinates(sample);
        output.push_str(&format!(
            "{},{latitude},{longitude},{},{},{},{}\n",
            iso8601(sample.timestamp_ms),
            number(sample.speed_kmh),
            number(sample.power_kw),
            number(sample.soc_pct),
            number(sample.battery_temp_c),
        ));
    }
    output
}

/// Charging-session CSV with the session totals and quoted location.
pub fn charging_csv(session: &ChargingExportData) -> String {
    let header = "start_time,end_time,duration_minutes,start_soc_pct,end_soc_pct,energy_kwh,peak_power_kw,average_power_kw,location,latitude,longitude";
    let (end_time, duration) = match session.end_time_ms {
        Some(end) => {
            let minutes = (end.saturating_sub(session.start_time_ms) as f64 / 60_000.0).max(0.0);
            (iso8601(end), format!("{minutes:.1}"))
        }
        None => (String::new(), String::new()),
    };
    let (latitude, longitude) = charging_coordinates(session.latitude, session.longitude);
    let row = [
        iso8601(session.start_time_ms),
        end_time,
        duration,
        number(session.start_soc_pct),
        number(session.end_soc_pct),
        number(session.total_kwh_delivered),
        number(session.peak_power_kw),
        number(session.average_power_kw),
        csv_field(&session.location_name),
        latitude,
        longitude,
    ]
    .join(",");
    format!("{header}\n{row}\n")
}

/// GPX 1.1 track with one point per valid coordinate. The track name uses the
/// caller's local time via `utc_offset_minutes`; ISO timestamps stay UTC.
pub fn trip_gpx(trip: &TripExportData, utc_offset_minutes: i32) -> String {
    let name = xml_escape(&gpx_name(
        &trip.vehicle_name,
        trip.start_time_ms,
        utc_offset_minutes,
    ));
    let mut route: Vec<&TripExportSample> = trip
        .samples
        .iter()
        .filter(|sample| valid_coordinate(sample.latitude, sample.longitude))
        .collect();
    route.sort_by_key(|sample| sample.timestamp_ms);
    let mut lines = vec![
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>".to_string(),
        "<gpx version=\"1.1\" creator=\"VoltLink\" xmlns=\"http://www.topografix.com/GPX/1/1\">"
            .to_string(),
        "  <metadata>".to_string(),
        format!("    <name>{name}</name>"),
        format!("    <time>{}</time>", iso8601(trip.start_time_ms)),
        "  </metadata>".to_string(),
        "  <trk>".to_string(),
        format!("    <name>{name}</name>"),
        "    <trkseg>".to_string(),
    ];
    for sample in route {
        lines.extend([
            format!(
                "      <trkpt lat=\"{:.6}\" lon=\"{:.6}\">",
                sample.latitude, sample.longitude
            ),
            format!("        <time>{}</time>", iso8601(sample.timestamp_ms)),
            "        <extensions>".to_string(),
            format!("          <speed>{}</speed>", number(sample.speed_kmh)),
            format!("          <power>{}</power>", number(sample.power_kw)),
            format!("          <soc>{}</soc>", number(sample.soc_pct)),
            "        </extensions>".to_string(),
            "      </trkpt>".to_string(),
        ]);
    }
    lines.extend([
        "    </trkseg>".to_string(),
        "  </trk>".to_string(),
        "</gpx>".to_string(),
    ]);
    lines.join("\n") + "\n"
}

/// Export filename for a trip, stamped with the start date in the caller's local time.
pub fn trip_filename(start_time_ms: i64, file_extension: &str, utc_offset_minutes: i32) -> String {
    format!(
        "VoltLink-Trip-{}.{file_extension}",
        date_stamp(local_epoch_ms(start_time_ms, utc_offset_minutes))
    )
}

/// Export filename for a charging session, stamped with the start date in the
/// caller's local time.
pub fn charging_filename(
    start_time_ms: i64,
    file_extension: &str,
    utc_offset_minutes: i32,
) -> String {
    format!(
        "VoltLink-Charging-{}.{file_extension}",
        date_stamp(local_epoch_ms(start_time_ms, utc_offset_minutes))
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_utc_dates_and_times() {
        assert_eq!(iso8601(1_788_000_000_000), "2026-08-29T10:40:00Z");
        assert_eq!(iso8601(1_788_046_200_000), "2026-08-29T23:30:00Z");
        assert_eq!(date_stamp(1_788_000_000_000), "2026-08-29");
        assert_eq!(iso8601(0), "1970-01-01T00:00:00Z");
    }

    #[test]
    fn non_finite_numbers_become_empty_fields() {
        assert_eq!(number(f64::NAN), "");
        assert_eq!(number(f64::INFINITY), "");
        assert_eq!(number(12.5), "12.500");
    }

    #[test]
    fn escapes_csv_and_xml() {
        assert_eq!(csv_field("plain"), "plain");
        assert_eq!(csv_field("a,b"), "\"a,b\"");
        assert_eq!(csv_field("a\"b"), "\"a\"\"b\"");
        assert_eq!(xml_escape("A&B <x>"), "A&amp;B &lt;x&gt;");
    }

    #[test]
    fn local_offset_moves_display_date_and_filename() {
        let trip = TripExportData {
            vehicle_name: "Night Trip".to_string(),
            start_time_ms: 1_788_046_200_000,
            samples: Vec::new(),
        };
        let gpx = trip_gpx(&trip, 120);
        assert!(gpx.contains("<name>Night Trip 30 Aug 2026 01:30</name>"));
        assert!(gpx.contains("<time>2026-08-29T23:30:00Z</time>"));
        assert_eq!(
            trip_filename(1_788_046_200_000, "gpx", 120),
            "VoltLink-Trip-2026-08-30.gpx"
        );
        assert_eq!(
            charging_filename(1_788_000_000_000, "csv", -720),
            "VoltLink-Charging-2026-08-28.csv"
        );
    }
}
