//! Vehicle-profile response decoding shared by the iOS and Android profiles.
//!
//! Each profile carries its own command list and byte scaling; the arithmetic lives here
//! so both apps decode the same reply to the same reading. Connection handling, polling
//! and the manager stay platform-side.

use crate::isotp;

/// Which compiled-in profile decodes a response.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum VehicleProfileKind {
    GenericObd2,
    MercedesEqa250,
    MercedesEqaObdb,
    VolkswagenMeb,
    HyundaiKiaEgmp,
    NissanLeafZe1,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ProfileDiagnosticModule {
    pub name: String,
    pub request_header: String,
    pub response_header: String,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct VehicleProfileConfiguration {
    pub initialization_commands: Vec<String>,
    pub polling_commands: Vec<String>,
    pub supported_metrics: Vec<String>,
    pub battery_usable_capacity_kwh: f64,
    pub battery_gross_capacity_kwh: Option<f64>,
    pub estimated_full_range_km: Option<f64>,
    pub retain_unverified_polling_commands: bool,
    pub diagnostic_modules: Vec<ProfileDiagnosticModule>,
}

pub fn configuration(profile: VehicleProfileKind) -> VehicleProfileConfiguration {
    let (
        initialization_commands,
        polling_commands,
        supported_metrics,
        capacity,
        gross,
        range,
        retain,
        modules,
    ) = match profile {
        VehicleProfileKind::GenericObd2 => (
            vec!["AT Z", "AT E0", "AT L0", "AT S1", "AT SP 0"],
            vec![
                "010D", "010C", "0105", "0142", "0104", "010F", "0111", "012F", "015B", "0146",
                "0110", "010B", "015C", "010E", "0133",
            ],
            vec![
                "speed",
                "motorRpm",
                "aux12V",
                "engineLoad",
                "coolantTemp",
                "intakeAirTemp",
                "throttlePosition",
                "fuelLevel",
                "soc",
                "ambientAirTemp",
                "maf",
                "manifoldPressure",
                "oilTemp",
                "timingAdvance",
                "barometricPressure",
            ],
            0.0,
            None,
            None,
            false,
            vec![],
        ),
        VehicleProfileKind::MercedesEqa250 => (
            vec![
                "AT Z",
                "AT E0",
                "AT L0",
                "AT S1",
                "AT H1",
                "AT CAF 1",
                "AT SP 7",
                "AT CP 18",
                "AT ST FF",
                "ATCRA 18DAF159",
                "AT SH 18DA59F1",
                "AT FCSH 18DA59F1",
                "AT FCSD 300000",
                "AT FCSM 1",
            ],
            vec!["ATCRA 18DAF159", "AT SH 18DA59F1", "22010A", "220210"],
            vec!["packVoltage"],
            66.5,
            Some(69.7),
            Some(426.0),
            true,
            vec![],
        ),
        VehicleProfileKind::MercedesEqaObdb => (
            vec![
                "AT Z",
                "AT E0",
                "AT L0",
                "AT S1",
                "AT H1",
                "AT CAF 1",
                "AT SP 6",
                "AT ST FF",
                "AT CFC 1",
                "AT FCSM 0",
                "AT CRA 7ED",
                "AT SH 7E5",
            ],
            vec![
                "AT CRA 7EA",
                "AT SH 7E2",
                "222001",
                "222002",
                "AT CRA 7ED",
                "AT SH 7E5",
                "226050",
                "226075",
                "226053",
                "222005",
                "222526",
                "226502",
                "226071",
                "226504",
                "222525",
                "AT CRA 5A4",
                "AT SH 624",
                "220201",
                "220200",
                "220205",
                "220207",
            ],
            vec![
                "soc",
                "packVoltage",
                "packCurrent",
                "power",
                "speed",
                "aux12V",
                "coolantTemp",
                "vehicleRange",
                "motorRpm",
                "motorTorque",
                "frontLeftWheelSpeed",
                "frontRightWheelSpeed",
                "rearLeftWheelSpeed",
                "rearRightWheelSpeed",
                "longitudinalAcceleration",
                "lateralAcceleration",
                "yawRate",
                "steeringAngle",
                "brakeCylinderPressure",
                "vacuumBrakePressure",
                "aux12VHighDefinition",
                "converterRequestedVoltage",
                "serviceDistance",
                "driveUnitTemp",
                "motorTemp",
            ],
            66.5,
            None,
            Some(426.0),
            false,
            vec![
                ("High-voltage battery", "7E5", "7ED"),
                ("Chassis / vehicle dynamics", "7E2", "7EA"),
                ("Drive unit", "624", "5A4"),
            ],
        ),
        VehicleProfileKind::VolkswagenMeb => (
            vec![
                "AT Z",
                "AT E0",
                "AT L0",
                "AT S1",
                "AT H1",
                "AT SP 7",
                "AT BI",
                "AT SH FC007B",
                "AT CP 17",
                "AT CAF 0",
                "AT CF 17FE7",
                "AT CRA 17FE007B",
            ],
            vec![
                "03221E3D55555555",
                "03221E3B55555555",
                "0322028C55555555",
                "0322744855555555",
            ],
            vec!["power", "soc", "packVoltage", "packCurrent"],
            77.0,
            None,
            Some(400.0),
            false,
            vec![],
        ),
        VehicleProfileKind::HyundaiKiaEgmp => (
            vec![
                "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT ST FF", "AT SP 6",
            ],
            vec!["ATCRA7EC", "220101", "220105"],
            vec![
                "power",
                "packVoltage",
                "packCurrent",
                "soc",
                "soh",
                "aux12V",
            ],
            77.4,
            None,
            Some(460.0),
            false,
            vec![],
        ),
        VehicleProfileKind::NissanLeafZe1 => (
            vec![
                "AT Z",
                "AT E0",
                "AT L0",
                "AT S1",
                "AT H1",
                "AT SP 5",
                "AT SH 79B",
                "AT CRA 7BB",
            ],
            vec!["2101", "2161"],
            vec!["soc", "soh"],
            56.0,
            None,
            Some(385.0),
            false,
            vec![],
        ),
    };
    VehicleProfileConfiguration {
        initialization_commands: initialization_commands
            .into_iter()
            .map(str::to_string)
            .collect(),
        polling_commands: polling_commands.into_iter().map(str::to_string).collect(),
        supported_metrics: supported_metrics.into_iter().map(str::to_string).collect(),
        battery_usable_capacity_kwh: capacity,
        battery_gross_capacity_kwh: gross,
        estimated_full_range_km: range,
        retain_unverified_polling_commands: retain,
        diagnostic_modules: modules
            .into_iter()
            .map(
                |(name, request_header, response_header)| ProfileDiagnosticModule {
                    name: name.to_string(),
                    request_header: request_header.to_string(),
                    response_header: response_header.to_string(),
                },
            )
            .collect(),
    }
}

#[cfg(test)]
mod configuration_tests {
    use super::{VehicleProfileKind, configuration};

    #[test]
    fn built_in_profile_configuration_keeps_capture_and_module_routing() {
        let eqa = configuration(VehicleProfileKind::MercedesEqa250);
        assert!(eqa.retain_unverified_polling_commands);
        assert_eq!(eqa.polling_commands.last().unwrap(), "220210");
        assert_eq!(eqa.battery_gross_capacity_kwh, Some(69.7));

        let obdb = configuration(VehicleProfileKind::MercedesEqaObdb);
        assert!(!obdb.retain_unverified_polling_commands);
        assert_eq!(
            obdb.diagnostic_modules
                .iter()
                .map(|module| (
                    module.name.as_str(),
                    module.request_header.as_str(),
                    module.response_header.as_str()
                ))
                .collect::<Vec<_>>(),
            [
                ("High-voltage battery", "7E5", "7ED"),
                ("Chassis / vehicle dynamics", "7E2", "7EA"),
                ("Drive unit", "624", "5A4"),
            ],
        );
        assert_eq!(
            configuration(VehicleProfileKind::HyundaiKiaEgmp).polling_commands,
            ["ATCRA7EC", "220101", "220105"],
        );
        assert_eq!(
            configuration(VehicleProfileKind::NissanLeafZe1).estimated_full_range_km,
            Some(385.0),
        );
    }
}

/// One decoded reading from a vehicle-profile reply.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum ProfileReading {
    Speed {
        kmh: f64,
    },
    Power {
        voltage: f64,
        current: f64,
        power_kw: f64,
    },
    PackVoltage {
        volts: f64,
    },
    PackCurrent {
        amps: f64,
    },
    Soc {
        percent: f64,
    },
    Soh {
        percent: f64,
    },
    Aux12V {
        volts: f64,
    },
    MotorStats {
        rpm: f64,
        torque: f64,
    },
    MotorRpm {
        rpm: f64,
    },
    MotorTorque {
        torque: f64,
    },
    ChargingStats {
        kw_rate: Option<f64>,
        ac_or_dc: String,
    },
    FuelLevel {
        percent: f64,
    },
    ThrottlePosition {
        percent: f64,
    },
    EngineLoad {
        percent: f64,
    },
    CoolantTemp {
        celsius: f64,
    },
    IntakeAirTemp {
        celsius: f64,
    },
    AmbientAirTemp {
        celsius: f64,
    },
    Maf {
        grams_per_sec: f64,
    },
    ManifoldPressure {
        kpa: f64,
    },
    OilTemp {
        celsius: f64,
    },
    TimingAdvance {
        degrees: f64,
    },
    BarometricPressure {
        kpa: f64,
    },
    VehicleRange {
        km: f64,
    },
    CommunityMetric {
        metric: String,
        value: f64,
    },
}

fn normalized(command: &str) -> String {
    command.replace(' ', "").to_uppercase()
}

/// Whole bytes after `marker`, requiring at least `count` bytes.
fn bytes_after(hex: &str, marker: &str, count: usize) -> Option<Vec<u8>> {
    let bytes = isotp::hex_bytes_after(hex, marker)?;
    (bytes.len() >= count).then(|| bytes[..count].to_vec())
}

fn assembled_payload(raw_response: &str) -> String {
    isotp::assemble_payloads(raw_response)
        .into_iter()
        .map(|payload| payload.payload)
        .collect()
}

/// First flow byte after `marker` in the assembled payload.
fn byte_at(hex: &str, marker: &str) -> Option<u8> {
    bytes_after(hex, marker, 1).map(|bytes| bytes[0])
}

fn word(bytes: &[u8], index: usize, signed: bool) -> Option<f64> {
    if bytes.len() < index + 2 {
        return None;
    }
    let bits = u16::from(bytes[index]) << 8 | u16::from(bytes[index + 1]);
    Some(if signed {
        f64::from(bits as i16)
    } else {
        f64::from(bits)
    })
}

fn decode_generic(command: &str, raw_response: &str) -> Option<ProfileReading> {
    let hex = assembled_payload(raw_response);
    match normalized(command).as_str() {
        "010D" => byte_at(&hex, "410D").map(|speed| ProfileReading::Speed {
            kmh: f64::from(speed),
        }),
        "010C" => {
            let bytes = bytes_after(&hex, "410C", 2)?;
            let rpm = (f64::from(bytes[0]) * 256.0 + f64::from(bytes[1])) / 4.0;
            Some(ProfileReading::MotorStats { rpm, torque: 0.0 })
        }
        "0142" => {
            let bytes = bytes_after(&hex, "4142", 2)?;
            let volts = (f64::from(bytes[0]) * 256.0 + f64::from(bytes[1])) / 1000.0;
            Some(ProfileReading::Aux12V { volts })
        }
        "0105" => byte_at(&hex, "4105").map(|b| ProfileReading::CoolantTemp {
            celsius: f64::from(b) - 40.0,
        }),
        "0104" => byte_at(&hex, "4104").map(|b| ProfileReading::EngineLoad {
            percent: f64::from(b) * 100.0 / 255.0,
        }),
        "010F" => byte_at(&hex, "410F").map(|b| ProfileReading::IntakeAirTemp {
            celsius: f64::from(b) - 40.0,
        }),
        "0111" => byte_at(&hex, "4111").map(|b| ProfileReading::ThrottlePosition {
            percent: f64::from(b) * 100.0 / 255.0,
        }),
        "012F" => byte_at(&hex, "412F").map(|b| ProfileReading::FuelLevel {
            percent: f64::from(b) * 100.0 / 255.0,
        }),
        "015B" => byte_at(&hex, "415B").map(|b| ProfileReading::Soc {
            percent: f64::from(b) * 100.0 / 255.0,
        }),
        "0146" => byte_at(&hex, "4146").map(|b| ProfileReading::AmbientAirTemp {
            celsius: f64::from(b) - 40.0,
        }),
        "0110" => {
            let bytes = bytes_after(&hex, "4110", 2)?;
            let maf = (f64::from(bytes[0]) * 256.0 + f64::from(bytes[1])) / 100.0;
            Some(ProfileReading::Maf { grams_per_sec: maf })
        }
        "010B" => {
            byte_at(&hex, "410B").map(|b| ProfileReading::ManifoldPressure { kpa: f64::from(b) })
        }
        "015C" => byte_at(&hex, "415C").map(|b| ProfileReading::OilTemp {
            celsius: f64::from(b) - 40.0,
        }),
        "010E" => byte_at(&hex, "410E").map(|b| ProfileReading::TimingAdvance {
            degrees: f64::from(b) / 2.0 - 64.0,
        }),
        "0133" => {
            byte_at(&hex, "4133").map(|b| ProfileReading::BarometricPressure { kpa: f64::from(b) })
        }
        _ => None,
    }
}

fn decode_eqa250(command: &str, raw_response: &str) -> Option<ProfileReading> {
    let clean_hex = assembled_payload(raw_response);
    match normalized(command).as_str() {
        "22010A" => {
            let bytes = bytes_after(&clean_hex, "62010A", 2)?;
            let voltage = (f64::from(bytes[0]) * 256.0 + f64::from(bytes[1])) * 0.1;
            Some(ProfileReading::PackVoltage { volts: voltage })
        }
        _ => None,
    }
}

const EQA_OBD_ECU_5A4: [&str; 4] = ["220201", "220200", "220205", "220207"];
const EQA_OBD_SINGLE: [&str; 7] = [
    "222001", "226050", "226075", "226053", "222005", "222526", "226502",
];

/// `parseResponse` of the EQA OBDb profile: the primary metric of one DID.
fn decode_eqa_obdb_single(command: &str, raw_response: &str) -> Option<ProfileReading> {
    if !EQA_OBD_SINGLE.contains(&command) {
        return None;
    }
    let expected_ecu = if command == "222001" { "7EA" } else { "7ED" };
    let payload = isotp::assemble_payloads(raw_response)
        .into_iter()
        .find(|p| p.ecu.eq_ignore_ascii_case(expected_ecu))?
        .payload;
    let marker = format!("62{}", &command[2..]);
    if !payload.starts_with(&marker) {
        return None;
    }
    let count = match command {
        "226502" => 4,
        "222005" => 1,
        _ => 2,
    };
    let bytes = bytes_after(&payload, &marker, count)?;
    if command == "226502" {
        let km = bytes
            .iter()
            .fold(0u32, |acc, byte| (acc << 8) | u32::from(*byte));
        return (km <= 1_000).then_some(ProfileReading::VehicleRange { km: f64::from(km) });
    }
    if command == "222005" {
        return Some(ProfileReading::Aux12V {
            volts: f64::from(bytes[0]) * 25.9 / 255.0,
        });
    }
    let raw = u16::from(bytes[0]) << 8 | u16::from(bytes[1]);
    match command {
        "222001" => Some(ProfileReading::Speed {
            kmh: f64::from(raw) * 0.05625,
        }),
        "226050" => (raw <= 10_000).then_some(ProfileReading::Soc {
            percent: f64::from(raw) / 100.0,
        }),
        "226075" => Some(ProfileReading::PackVoltage {
            volts: f64::from(raw) * 0.025,
        }),
        "226053" => Some(ProfileReading::PackCurrent {
            amps: -f64::from(raw as i16) / 10.0,
        }),
        "222526" => Some(ProfileReading::CoolantTemp {
            celsius: f64::from(raw as i16) * 0.125,
        }),
        _ => None,
    }
}

fn community(metric: &str, value: Option<f64>) -> Vec<ProfileReading> {
    value
        .map(|value| {
            vec![ProfileReading::CommunityMetric {
                metric: metric.to_string(),
                value,
            }]
        })
        .unwrap_or_default()
}

fn decode_eqa_obdb(command: &str, raw_response: &str) -> Vec<ProfileReading> {
    let command = normalized(command);
    let ecu = if EQA_OBD_ECU_5A4.contains(&command.as_str()) {
        "5A4"
    } else if EQA_OBD_SINGLE.contains(&command.as_str()) {
        if command == "222001" { "7EA" } else { "7ED" }
    } else if command.starts_with("2220") {
        "7EA"
    } else {
        "7ED"
    };
    let Some(payload) = isotp::assemble_payloads(raw_response)
        .into_iter()
        .find(|p| p.ecu.eq_ignore_ascii_case(ecu))
        .map(|p| p.payload)
    else {
        return Vec::new();
    };
    let Some(rest) = command.get(2..) else {
        return Vec::new();
    };
    let marker = format!("62{rest}");
    if !payload.starts_with(&marker) {
        return Vec::new();
    }
    let Some(bytes) = isotp::hex_bytes_after(&payload, &marker) else {
        return Vec::new();
    };
    match command.as_str() {
        "222001" => {
            let mut result = decode_eqa_obdb_single(&command, raw_response)
                .into_iter()
                .collect::<Vec<_>>();
            for (index, name) in [
                "front_left_wheel_speed",
                "front_right_wheel_speed",
                "rear_left_wheel_speed",
                "rear_right_wheel_speed",
            ]
            .into_iter()
            .enumerate()
            {
                let value = word(&bytes, index * 2, false).map(|value| value * 0.05625);
                result.extend(community(name, value));
            }
            result
        }
        "222002" => {
            let mut result = community(
                "longitudinal_acceleration",
                word(&bytes, 1, true).map(|v| v * 0.00005),
            );
            result.extend(community(
                "lateral_acceleration",
                word(&bytes, 3, true).map(|v| v * 0.015625),
            ));
            result.extend(community(
                "yaw_rate",
                word(&bytes, 6, true).map(|v| v * 0.003497),
            ));
            result.extend(community(
                "steering_angle",
                word(&bytes, 9, true).map(|v| v * 0.1),
            ));
            result.extend(community(
                "brake_cylinder_pressure",
                word(&bytes, 12, true).map(|v| v * 0.0153),
            ));
            result.extend(community(
                "vacuum_brake_pressure",
                word(&bytes, 18, false).map(|v| v / 1000.0),
            ));
            result
        }
        "226071" => community(
            "converter_requested_voltage",
            word(&bytes, 0, false).map(|v| v * 0.025),
        ),
        "226504" => community("service_distance", word(&bytes, 0, false)),
        "220201" => community(
            "aux_12v_high_definition",
            word(&bytes, 2, false).map(|v| v * 0.1),
        ),
        "222525" => community("drive_unit_temp", word(&bytes, 0, true).map(|v| v / 8.0)),
        "220200" => {
            if bytes.len() < 10 {
                return Vec::new();
            }
            let temperatures: Vec<f64> = [2usize, 4, 6, 8]
                .into_iter()
                .filter_map(|index| word(&bytes, index, true))
                .map(|v| v / 10.0 - 40.0)
                .collect();
            let hottest = temperatures.into_iter().reduce(f64::max);
            community("motor_temp", hottest)
        }
        "220205" => {
            let machine1 = (bytes.len() >= 12)
                .then(|| word(&bytes, 10, false))
                .flatten();
            let machine2 = word(&bytes, 2, false);
            let rpm = machine1.filter(|value| *value > 0.0).or(machine2);
            rpm.map(|rpm| vec![ProfileReading::MotorRpm { rpm }])
                .unwrap_or_default()
        }
        "220207" => word(&bytes, 0, false)
            .map(|v| {
                vec![ProfileReading::MotorTorque {
                    torque: v / 10.0 - 500.0,
                }]
            })
            .unwrap_or_default(),
        _ => decode_eqa_obdb_single(&command, raw_response)
            .into_iter()
            .collect(),
    }
}

fn decode_volkswagen_meb(command: &str, raw_response: &str) -> Option<ProfileReading> {
    let hex = assembled_payload(raw_response);
    match normalized(command).as_str() {
        "03221E3D55555555" => {
            let payload = bytes_after(&hex, "621E3D", 4)?;
            let raw = payload
                .iter()
                .fold(0u32, |acc, byte| (acc << 8) | u32::from(*byte));
            let current = -((f64::from(raw) - 150_000.0) / 100.0);
            Some(ProfileReading::PackCurrent { amps: current })
        }
        "03221E3B55555555" => {
            let payload = bytes_after(&hex, "621E3B", 2)?;
            let voltage = (f64::from(payload[0]) * 256.0 + f64::from(payload[1])) / 4.0;
            Some(ProfileReading::PackVoltage { volts: voltage })
        }
        "0322028C55555555" => {
            let payload = bytes_after(&hex, "62028C", 1)?;
            let soc = (1.12 * f64::from(payload[0]) / 2.5) - 7.16;
            Some(ProfileReading::Soc {
                percent: soc.clamp(0.0, 100.0),
            })
        }
        "0322744855555555" => {
            let payload = bytes_after(&hex, "627448", 1)?;
            let status = payload[0];
            let is_charging = status & 0x04 != 0;
            let is_dcfc = status & 0x02 != 0 && is_charging;
            Some(ProfileReading::ChargingStats {
                kw_rate: if is_charging { None } else { Some(0.0) },
                ac_or_dc: if is_dcfc { "DC" } else { "AC" }.to_string(),
            })
        }
        _ => None,
    }
}

fn egmp_payload(command: &str, raw_response: &str) -> Option<Vec<u8>> {
    let marker = if command == "220101" {
        "620101"
    } else {
        "620105"
    };
    isotp::hex_bytes_after(&assembled_payload(raw_response), marker)
}

fn decode_egmp_single(command: &str, raw_response: &str) -> Option<ProfileReading> {
    let payload = egmp_payload(command, raw_response)?;
    match command {
        "220101" => {
            if payload.len() <= 14 {
                return None;
            }
            let current_raw = i16::from_be_bytes([payload[10], payload[11]]);
            let current = f64::from(current_raw) / 10.0;
            let voltage = f64::from(u16::from(payload[13]) << 8 | u16::from(payload[14])) / 10.0;
            Some(ProfileReading::Power {
                voltage,
                current,
                power_kw: voltage * current / 1000.0,
            })
        }
        "220105" => {
            if payload.len() <= 32 {
                return None;
            }
            Some(ProfileReading::Soc {
                percent: f64::from(payload[32]) / 2.0,
            })
        }
        _ => None,
    }
}

fn decode_egmp(command: &str, raw_response: &str) -> Vec<ProfileReading> {
    let Some(base) = decode_egmp_single(command, raw_response) else {
        return Vec::new();
    };
    let Some(payload) = egmp_payload(command, raw_response) else {
        return vec![base];
    };
    match command {
        "220101" => {
            if payload.len() > 30 {
                vec![
                    base,
                    ProfileReading::Aux12V {
                        volts: f64::from(payload[30]) * 0.1,
                    },
                ]
            } else {
                vec![base]
            }
        }
        "220105" => {
            if payload.len() > 32 {
                let soh = f64::from(u16::from(payload[26]) << 8 | u16::from(payload[27])) / 10.0;
                if (0.0..=100.0).contains(&soh) {
                    return vec![base, ProfileReading::Soh { percent: soh }];
                }
            }
            vec![base]
        }
        _ => vec![base],
    }
}

fn decode_nissan_leaf(command: &str, raw_response: &str) -> Option<ProfileReading> {
    let hex = assembled_payload(raw_response);
    match normalized(command).as_str() {
        "2101" => {
            let payload = isotp::hex_bytes_after(&hex, "6101")?;
            if payload.len() <= 33 {
                return None;
            }
            let raw =
                u32::from(payload[31]) << 16 | u32::from(payload[32]) << 8 | u32::from(payload[33]);
            Some(ProfileReading::Soc {
                percent: f64::from(raw) / 10_000.0,
            })
        }
        "2161" => {
            let payload = isotp::hex_bytes_after(&hex, "6161")?;
            if payload.len() <= 3 {
                return None;
            }
            let raw = u16::from(payload[2]) << 8 | u16::from(payload[3]);
            Some(ProfileReading::Soh {
                percent: f64::from(raw) / 100.0,
            })
        }
        _ => None,
    }
}

/// Every reading a profile emits for one reply. The EQA OBDb profile can publish several
/// metrics from one DID; the other profiles emit at most one.
pub fn parse_responses(
    profile: VehicleProfileKind,
    command: &str,
    raw_response: &str,
) -> Vec<ProfileReading> {
    match profile {
        VehicleProfileKind::GenericObd2 => {
            decode_generic(command, raw_response).into_iter().collect()
        }
        VehicleProfileKind::MercedesEqa250 => {
            decode_eqa250(command, raw_response).into_iter().collect()
        }
        VehicleProfileKind::MercedesEqaObdb => decode_eqa_obdb(command, raw_response),
        VehicleProfileKind::VolkswagenMeb => decode_volkswagen_meb(command, raw_response)
            .into_iter()
            .collect(),
        VehicleProfileKind::HyundaiKiaEgmp => decode_egmp(&normalized(command), raw_response),
        VehicleProfileKind::NissanLeafZe1 => decode_nissan_leaf(command, raw_response)
            .into_iter()
            .collect(),
    }
}

/// Primary reading for one reply, if any.
pub fn parse_response(
    profile: VehicleProfileKind,
    command: &str,
    raw_response: &str,
) -> Option<ProfileReading> {
    parse_responses(profile, command, raw_response)
        .into_iter()
        .next()
}
