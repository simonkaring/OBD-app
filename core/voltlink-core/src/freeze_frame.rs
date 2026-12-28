//! SAE J1979 Mode 02 freeze-frame signals. Port of iOS and Android
//! `FreezeFrameSignal`: signal metadata, decode, display, raw ELM327 parsing and the
//! stable UI order of recorded values.

use std::collections::HashMap;

use crate::isotp::{assemble_payloads, hex_bytes};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum FreezeFrameSignalKind {
    EngineLoad,
    CoolantTemp,
    Rpm,
    Speed,
    IntakeAirTemp,
    ThrottlePosition,
    FuelLevel,
    ControlModuleVoltage,
}

impl FreezeFrameSignalKind {
    pub const ALL: [Self; 8] = [
        Self::EngineLoad,
        Self::CoolantTemp,
        Self::Rpm,
        Self::Speed,
        Self::IntakeAirTemp,
        Self::ThrottlePosition,
        Self::FuelLevel,
        Self::ControlModuleVoltage,
    ];

    pub fn pid(self) -> u8 {
        match self {
            Self::EngineLoad => 0x04,
            Self::CoolantTemp => 0x05,
            Self::Rpm => 0x0C,
            Self::Speed => 0x0D,
            Self::IntakeAirTemp => 0x0F,
            Self::ThrottlePosition => 0x11,
            Self::FuelLevel => 0x2F,
            Self::ControlModuleVoltage => 0x42,
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::EngineLoad => "Engine load",
            Self::CoolantTemp => "Coolant",
            Self::Rpm => "Engine speed",
            Self::Speed => "Vehicle speed",
            Self::IntakeAirTemp => "Intake air",
            Self::ThrottlePosition => "Throttle",
            Self::FuelLevel => "Fuel / charge level",
            Self::ControlModuleVoltage => "Module voltage",
        }
    }

    pub fn unit(self) -> Option<&'static str> {
        match self {
            Self::EngineLoad | Self::ThrottlePosition | Self::FuelLevel => Some("%"),
            Self::CoolantTemp | Self::IntakeAirTemp => Some("°C"),
            Self::Rpm => Some("rpm"),
            Self::Speed => Some("km/h"),
            Self::ControlModuleVoltage => Some("V"),
        }
    }

    /// The Mode 02 request for frame 0, e.g. `020D00` for vehicle speed.
    pub fn command(self) -> String {
        format!("02{:02X}00", self.pid())
    }

    /// Number of data bytes the PID carries in its Mode 02 payload.
    pub fn byte_count(self) -> usize {
        match self {
            Self::Rpm | Self::ControlModuleVoltage => 2,
            _ => 1,
        }
    }

    /// Decodes one frame using the SAE J1979 scaling for the PID.
    pub fn decode(self, bytes: &[u8]) -> Option<f64> {
        if bytes.len() < self.byte_count() {
            return None;
        }
        let a = f64::from(bytes[0]);
        let b = if self.byte_count() > 1 {
            f64::from(bytes[1])
        } else {
            0.0
        };
        Some(match self {
            Self::EngineLoad | Self::ThrottlePosition | Self::FuelLevel => a * 100.0 / 255.0,
            Self::CoolantTemp | Self::IntakeAirTemp => a - 40.0,
            Self::Rpm => ((a * 256.0) + b) / 4.0,
            Self::Speed => a,
            Self::ControlModuleVoltage => ((a * 256.0) + b) / 1000.0,
        })
    }

    /// Renders a decoded value for the diagnostic sheet, e.g. `"42 km/h"`.
    pub fn display(self, value: f64) -> String {
        if !value.is_finite() {
            return "—".to_string();
        }
        let decimals = usize::from(self == Self::ControlModuleVoltage);
        let number = format!("{value:.decimals$}");
        match self.unit() {
            Some(unit) => format!("{number} {unit}"),
            None => number,
        }
    }

    /// Extracts this signal from a raw ELM327 Mode 02 response. Returns `None` when the
    /// ECU answered with a negative response, `NO DATA`, or a frame other than frame 0.
    pub fn parse(self, raw_response: &str) -> Option<f64> {
        for frame in assemble_payloads(raw_response) {
            let bytes = hex_bytes(&frame.payload);
            let count = 3 + self.byte_count();
            if bytes.len() < count || bytes[0] != 0x42 || bytes[1] != self.pid() || bytes[2] != 0x00
            {
                continue;
            }
            return self.decode(&bytes[3..count]);
        }
        None
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FreezeFrameOrderedValue {
    pub label: String,
    pub value: String,
}

/// Frame values in the stable signal order the UI renders.
pub fn ordered_values(frames: &HashMap<String, String>) -> Vec<FreezeFrameOrderedValue> {
    FreezeFrameSignalKind::ALL
        .iter()
        .filter_map(|signal| {
            let label = signal.label();
            frames.get(label).map(|value| FreezeFrameOrderedValue {
                label: label.to_string(),
                value: value.clone(),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_short_frames() {
        assert_eq!(FreezeFrameSignalKind::Rpm.decode(&[0x1A]), None);
        assert_eq!(FreezeFrameSignalKind::Speed.decode(&[]), None);
        assert_eq!(
            FreezeFrameSignalKind::ControlModuleVoltage.decode(&[0x30]),
            None
        );
    }

    #[test]
    fn display_handles_non_finite_values() {
        assert_eq!(FreezeFrameSignalKind::Speed.display(f64::NAN), "—");
        assert_eq!(FreezeFrameSignalKind::Speed.display(f64::INFINITY), "—");
    }

    #[test]
    fn all_commands_use_mode_02_frame_zero() {
        for signal in FreezeFrameSignalKind::ALL {
            let command = signal.command();
            assert_eq!(command.len(), 6);
            assert!(command.starts_with("02"));
            assert!(command.ends_with("00"));
        }
    }
}
