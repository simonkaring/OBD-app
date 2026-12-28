//! Plausible bounds per decoded telemetry update. Port of iOS and Android
//! `TelemetryPlausibility`: several vehicle profiles carry unverified community scaling
//! factors, so an out-of-range reading is dropped and shows up as missing data instead
//! of garbage on the dashboard. Non-finite values are always rejected.

/// One decoded update, reduced to the values the bounds check needs.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum TelemetryCheck {
    Speed {
        value: f64,
    },
    Power {
        voltage: f64,
        current: f64,
        power_kw: f64,
    },
    PackVoltage {
        value: f64,
    },
    PackCurrent {
        value: f64,
    },
    Soc {
        value: f64,
    },
    Soh {
        value: f64,
    },
    BatteryTemp {
        min: f64,
        max: f64,
        avg: f64,
    },
    Aux12V {
        value: f64,
    },
    MotorStats {
        rpm: f64,
        torque: f64,
    },
    MotorRpm {
        value: f64,
    },
    MotorTorque {
        value: f64,
    },
    HvacPower {
        value: f64,
    },
    /// `None` when the profile only knows that the car is charging, not at what rate.
    ChargingStats {
        kw_rate: Option<f64>,
    },
    GenericPid,
    FuelLevel {
        value: f64,
    },
    ThrottlePosition {
        value: f64,
    },
    EngineLoad {
        value: f64,
    },
    CoolantTemp {
        value: f64,
    },
    IntakeAirTemp {
        value: f64,
    },
    AmbientAirTemp {
        value: f64,
    },
    Maf {
        value: f64,
    },
    ManifoldPressure {
        value: f64,
    },
    OilTemp {
        value: f64,
    },
    TimingAdvance {
        value: f64,
    },
    BarometricPressure {
        value: f64,
    },
    VehicleRange {
        value: f64,
    },
    CommunityMetric {
        metric: CommunityMetric,
        value: f64,
    },
}

/// A published community metric with its own plausible range.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CommunityMetric {
    FrontLeftWheelSpeed,
    FrontRightWheelSpeed,
    RearLeftWheelSpeed,
    RearRightWheelSpeed,
    LongitudinalAcceleration,
    LateralAcceleration,
    YawRate,
    SteeringAngle,
    BrakeCylinderPressure,
    VacuumBrakePressure,
    Aux12VHighDefinition,
    ConverterRequestedVoltage,
    ServiceDistance,
    DriveUnitTemp,
    MotorTemp,
    /// Any metric without a dedicated bound is rejected.
    Other,
}

fn ok(value: f64, min: f64, max: f64) -> bool {
    value.is_finite() && (min..=max).contains(&value)
}

/// True when every value in `update` is finite and inside its plausible range.
pub fn is_plausible(update: &TelemetryCheck) -> bool {
    match update {
        TelemetryCheck::Speed { value } => ok(*value, 0.0, 400.0),
        TelemetryCheck::Power {
            voltage,
            current,
            power_kw,
        } => {
            ok(*voltage, 0.0, 1_000.0)
                && ok(*current, -1_500.0, 1_500.0)
                && ok(*power_kw, -1_000.0, 1_000.0)
        }
        TelemetryCheck::PackVoltage { value } => ok(*value, 0.0, 1_000.0),
        TelemetryCheck::PackCurrent { value } => ok(*value, -1_500.0, 1_500.0),
        TelemetryCheck::Soc { value } => ok(*value, 0.0, 100.0),
        TelemetryCheck::Soh { value } => ok(*value, 0.0, 100.0),
        TelemetryCheck::BatteryTemp { min, max, avg } => {
            ok(*min, -50.0, 100.0) && ok(*max, -50.0, 100.0) && ok(*avg, -50.0, 100.0)
        }
        TelemetryCheck::Aux12V { value } => ok(*value, 0.0, 36.0),
        TelemetryCheck::MotorStats { rpm, torque } => {
            ok(*rpm, -30_000.0, 30_000.0) && ok(*torque, -5_000.0, 5_000.0)
        }
        TelemetryCheck::MotorRpm { value } => ok(*value, -30_000.0, 30_000.0),
        TelemetryCheck::MotorTorque { value } => ok(*value, -5_000.0, 5_000.0),
        TelemetryCheck::HvacPower { value } => ok(*value, -50.0, 50.0),
        TelemetryCheck::ChargingStats { kw_rate } => kw_rate.is_none_or(|kw| ok(kw, 0.0, 600.0)),
        TelemetryCheck::GenericPid => true,
        TelemetryCheck::FuelLevel { value } => ok(*value, 0.0, 100.0),
        TelemetryCheck::ThrottlePosition { value } => ok(*value, 0.0, 100.0),
        TelemetryCheck::EngineLoad { value } => ok(*value, 0.0, 100.0),
        TelemetryCheck::CoolantTemp { value } => ok(*value, -50.0, 250.0),
        TelemetryCheck::IntakeAirTemp { value } => ok(*value, -50.0, 200.0),
        TelemetryCheck::AmbientAirTemp { value } => ok(*value, -60.0, 80.0),
        TelemetryCheck::Maf { value } => ok(*value, 0.0, 700.0),
        TelemetryCheck::ManifoldPressure { value } => ok(*value, 0.0, 500.0),
        TelemetryCheck::OilTemp { value } => ok(*value, -50.0, 250.0),
        TelemetryCheck::TimingAdvance { value } => ok(*value, -70.0, 70.0),
        TelemetryCheck::BarometricPressure { value } => ok(*value, 0.0, 300.0),
        TelemetryCheck::VehicleRange { value } => ok(*value, 0.0, 1_000.0),
        TelemetryCheck::CommunityMetric { metric, value } => match metric {
            CommunityMetric::FrontLeftWheelSpeed
            | CommunityMetric::FrontRightWheelSpeed
            | CommunityMetric::RearLeftWheelSpeed
            | CommunityMetric::RearRightWheelSpeed => ok(*value, 0.0, 400.0),
            CommunityMetric::LongitudinalAcceleration
            | CommunityMetric::LateralAcceleration
            | CommunityMetric::YawRate => ok(*value, -10.0, 10.0),
            CommunityMetric::SteeringAngle => ok(*value, -3_600.0, 3_600.0),
            CommunityMetric::BrakeCylinderPressure | CommunityMetric::VacuumBrakePressure => {
                ok(*value, -500.0, 500.0)
            }
            CommunityMetric::Aux12VHighDefinition | CommunityMetric::ConverterRequestedVoltage => {
                ok(*value, 0.0, 36.0)
            }
            CommunityMetric::ServiceDistance => ok(*value, 0.0, 65_535.0),
            CommunityMetric::DriveUnitTemp | CommunityMetric::MotorTemp => ok(*value, -50.0, 250.0),
            CommunityMetric::Other => false,
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_non_finite_values() {
        assert!(!is_plausible(&TelemetryCheck::Speed { value: f64::NAN }));
        assert!(!is_plausible(&TelemetryCheck::Speed {
            value: f64::INFINITY
        }));
        assert!(!is_plausible(&TelemetryCheck::Power {
            voltage: 400.0,
            current: f64::NAN,
            power_kw: 50.0,
        }));
        assert!(!is_plausible(&TelemetryCheck::ChargingStats {
            kw_rate: Some(f64::NAN)
        }));
        assert!(is_plausible(&TelemetryCheck::ChargingStats {
            kw_rate: None
        }));
    }

    #[test]
    fn includes_bounds() {
        assert!(is_plausible(&TelemetryCheck::Speed { value: 0.0 }));
        assert!(is_plausible(&TelemetryCheck::Speed { value: 400.0 }));
        assert!(!is_plausible(&TelemetryCheck::Speed { value: 400.1 }));
        assert!(!is_plausible(&TelemetryCheck::CommunityMetric {
            metric: CommunityMetric::Other,
            value: 10.0,
        }));
    }
}
