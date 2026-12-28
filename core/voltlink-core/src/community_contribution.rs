//! Community PID-contribution document helpers shared by iOS `CommunityPIDContribution`
//! and Android `CommunityPidContribution`: filename slug, failure-response filter, cleaned
//! response text and the pretty-printed JSON document.

const CURRENT_SCHEMA_VERSION: u32 = 1;
const MAXIMUM_RESPONSE_LENGTH: usize = 4_000;
const FAILURE_MARKERS: [&str; 7] = [
    "NO DATA",
    "ERROR",
    "UNABLE TO CONNECT",
    "CAN ERROR",
    "STOPPED",
    "BUS INIT",
    "?",
];

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CommunityContributionMetric {
    pub name: String,
    pub unit: String,
    pub value: f64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct CommunityContributionEntry {
    pub command: String,
    pub response: String,
    pub observations: u32,
    pub metrics: Vec<CommunityContributionMetric>,
}

pub fn current_schema_version() -> u32 {
    CURRENT_SCHEMA_VERSION
}

pub fn maximum_response_length() -> u32 {
    MAXIMUM_RESPONSE_LENGTH as u32
}

/// Suggested export filename: lowercase, non-alphanumerics collapse to single hyphens,
/// and an empty slug falls back to `vehicle`.
pub fn suggested_filename(vehicle_name: &str) -> String {
    let slug = vehicle_name
        .to_lowercase()
        .chars()
        .map(|c| if c.is_alphanumeric() { c } else { '-' })
        .collect::<String>();
    let collapsed = slug
        .split('-')
        .filter(|part| !part.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    let name = if collapsed.is_empty() {
        "vehicle"
    } else {
        &collapsed
    };
    format!("VoltLink-PID-Contribution-{name}.json")
}

/// True for negative responses (`7F ...`), empty text and adapter error chatter.
pub fn is_failure_response(raw: &str) -> bool {
    let upper = raw.to_uppercase();
    let trimmed = upper.trim();
    if trimmed.is_empty() || trimmed.starts_with("7F") {
        return true;
    }
    FAILURE_MARKERS.iter().any(|marker| upper.contains(marker))
}

/// ELM-cleaned response with line breaks flattened to spaces, capped in length.
pub fn cleaned_response(raw: &str) -> String {
    let cleaned = crate::isotp::clean_elm_response(raw).replace('\n', " ");
    cleaned.chars().take(MAXIMUM_RESPONSE_LENGTH).collect()
}

/// Pretty-printed JSON with sorted keys and an ISO 8601 UTC timestamp.
pub fn contribution_json(
    vehicle_name: &str,
    profile_id: &str,
    app_version: &str,
    generated_at_ms: i64,
    notes: &str,
    entries: &[CommunityContributionEntry],
) -> String {
    let mut out = String::new();
    out.push_str("{\n");
    out.push_str(&format!(
        "  \"appVersion\": {},\n",
        json_string(app_version)
    ));
    if entries.is_empty() {
        out.push_str("  \"entries\": [],\n");
    } else {
        out.push_str("  \"entries\": [\n");
        for (index, entry) in entries.iter().enumerate() {
            out.push_str("    {\n");
            out.push_str(&format!(
                "      \"command\": {},\n",
                json_string(&entry.command)
            ));
            if entry.metrics.is_empty() {
                out.push_str("      \"metrics\": [],\n");
            } else {
                out.push_str("      \"metrics\": [\n");
                for (metric_index, metric) in entry.metrics.iter().enumerate() {
                    out.push_str("        {\n");
                    out.push_str(&format!(
                        "          \"name\": {},\n",
                        json_string(&metric.name)
                    ));
                    out.push_str(&format!(
                        "          \"unit\": {},\n",
                        json_string(&metric.unit)
                    ));
                    out.push_str(&format!(
                        "          \"value\": {}\n",
                        json_number(metric.value)
                    ));
                    out.push_str("        }");
                    if metric_index + 1 < entry.metrics.len() {
                        out.push(',');
                    }
                    out.push('\n');
                }
                out.push_str("      ],\n");
            }
            out.push_str(&format!(
                "      \"observations\": {},\n",
                entry.observations
            ));
            out.push_str(&format!(
                "      \"response\": {}\n",
                json_string(&entry.response)
            ));
            out.push_str("    }");
            if index + 1 < entries.len() {
                out.push(',');
            }
            out.push('\n');
        }
        out.push_str("  ],\n");
    }
    out.push_str(&format!(
        "  \"generatedAt\": {},\n",
        json_string(&iso8601_utc(generated_at_ms))
    ));
    out.push_str(&format!("  \"notes\": {},\n", json_string(notes)));
    out.push_str(&format!("  \"profileID\": {},\n", json_string(profile_id)));
    out.push_str(&format!(
        "  \"schemaVersion\": {},\n",
        CURRENT_SCHEMA_VERSION
    ));
    out.push_str(&format!(
        "  \"vehicleName\": {}\n",
        json_string(vehicle_name)
    ));
    out.push('}');
    out
}

fn json_string(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('"');
    for c in value.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            '\u{08}' => out.push_str("\\b"),
            '\u{0c}' => out.push_str("\\f"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

fn json_number(value: f64) -> String {
    if !value.is_finite() {
        return "null".to_string();
    }
    let mut text = format!("{value}");
    if !text.contains(['.', 'e', 'E']) {
        text.push_str(".0");
    }
    text
}

/// UTC `YYYY-MM-DDTHH:MM:SSZ`, truncated to whole seconds.
fn iso8601_utc(epoch_ms: i64) -> String {
    let seconds = epoch_ms.div_euclid(1000);
    let days = seconds.div_euclid(86_400);
    let second_of_day = seconds.rem_euclid(86_400);
    let (year, month, day) = civil_from_days(days);
    let hour = second_of_day / 3_600;
    let minute = (second_of_day % 3_600) / 60;
    let second = second_of_day % 60;
    format!("{year:04}-{month:02}-{day:02}T{hour:02}:{minute:02}:{second:02}Z")
}

/// Days since 1970-01-01 to a proleptic Gregorian `(year, month, day)`.
fn civil_from_days(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let day_of_era = (z - era * 146_097) as u64;
    let year_of_era =
        (day_of_era - day_of_era / 1_460 + day_of_era / 36_524 - day_of_era / 146_096) / 365;
    let year = year_of_era as i64 + era * 400;
    let day_of_year = day_of_era - (365 * year_of_era + year_of_era / 4 - year_of_era / 100);
    let month_prime = (5 * day_of_year + 2) / 153;
    let day = (day_of_year - (153 * month_prime + 2) / 5 + 1) as u32;
    let month = if month_prime < 10 {
        month_prime + 3
    } else {
        month_prime - 9
    } as u32;
    (year + i64::from(month <= 2), month, day)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slug_collapses_runs_and_falls_back() {
        assert_eq!(
            suggested_filename("Mercedes-Benz EQA 250 (2021)"),
            "VoltLink-PID-Contribution-mercedes-benz-eqa-250-2021.json"
        );
        assert_eq!(
            suggested_filename("  ---  "),
            "VoltLink-PID-Contribution-vehicle.json"
        );
        assert_eq!(
            suggested_filename("EQA250"),
            "VoltLink-PID-Contribution-eqa250.json"
        );
    }

    #[test]
    fn failure_responses_include_negative_and_adapter_errors() {
        assert!(is_failure_response("NO DATA"));
        assert!(is_failure_response("7F 22 31"));
        assert!(is_failure_response("  "));
        assert!(is_failure_response("CAN ERROR\r\n"));
        assert!(!is_failure_response("41 0D 32"));
    }

    #[test]
    fn timestamps_are_utc_whole_seconds() {
        assert_eq!(iso8601_utc(0), "1970-01-01T00:00:00Z");
        assert_eq!(iso8601_utc(1_700_000_000_000), "2023-11-14T22:13:20Z");
        assert_eq!(iso8601_utc(1_700_000_000_999), "2023-11-14T22:13:20Z");
        assert_eq!(iso8601_utc(-1), "1969-12-31T23:59:59Z");
    }

    #[test]
    fn long_responses_are_truncated_by_character() {
        let raw = "A".repeat(MAXIMUM_RESPONSE_LENGTH + 25);
        assert_eq!(
            cleaned_response(&raw).chars().count(),
            MAXIMUM_RESPONSE_LENGTH
        );
    }
}
