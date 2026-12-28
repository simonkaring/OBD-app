//! Pure per-tick physics of the demo driving simulation shared by iOS and Android
//! `MockDrivingSimulation`. Timers, published state and fault flags stay in the host apps.

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DemoScenarioKind {
    CityDriving,
    HighwayCruising,
    DcFastCharging,
    FaultInjection,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DemoSimulationState {
    pub speed_kmh: f64,
    pub power_kw: f64,
    pub current_a: f64,
    pub voltage_v: f64,
    pub state_of_charge_pct: f64,
    pub motor_rpm: f64,
    pub motor_torque_nm: f64,
    pub battery_temp_c: f64,
    pub fuel_level_pct: f64,
    pub coolant_temp_c: f64,
    pub intake_air_temp_c: f64,
    pub throttle_position_pct: f64,
    pub engine_load_pct: f64,
    pub is_charging: bool,
    pub charge_power_kw: f64,
    /// Recomputed from state of charge on every step (426 km at 100%).
    pub vehicle_range_km: f64,
}

const STEP_SECONDS: f64 = 0.2;
const PACK_CAPACITY_KWH: f64 = 66.5;

/// Advances one 5 Hz tick of the physics simulation, then derives the generic OBD-II fields.
pub fn simulate_step(
    state: DemoSimulationState,
    scenario: DemoScenarioKind,
    simulation_step: f64,
    speed_override: Option<f64>,
    throttle_override: Option<f64>,
    regen_override: Option<f64>,
) -> DemoSimulationState {
    let mut next = state;
    match scenario {
        DemoScenarioKind::CityDriving | DemoScenarioKind::FaultInjection => {
            simulate_city_driving(
                &mut next,
                simulation_step,
                speed_override,
                throttle_override,
                regen_override,
            );
        }
        DemoScenarioKind::HighwayCruising => {
            simulate_highway_driving(&mut next, simulation_step, speed_override);
        }
        DemoScenarioKind::DcFastCharging => {
            simulate_dc_fast_charging(&mut next);
        }
    }
    step_generic_derived_metrics(&mut next, simulation_step, throttle_override);
    next.vehicle_range_km = 426.0 * next.state_of_charge_pct / 100.0;
    next
}

fn simulate_city_driving(
    state: &mut DemoSimulationState,
    simulation_step: f64,
    speed_override: Option<f64>,
    throttle_override: Option<f64>,
    regen_override: Option<f64>,
) {
    state.is_charging = false;
    state.charge_power_kw = 0.0;

    let target_speed = match speed_override {
        Some(value) => value,
        None => ((simulation_step * 0.15).sin() * 65.0).max(0.0),
    };
    let speed_delta = target_speed - state.speed_kmh;
    state.speed_kmh += speed_delta * 0.1;

    if speed_delta > 0.5 {
        let throttle = throttle_override.unwrap_or(speed_delta / 5.0);
        state.power_kw = (throttle * 85.0).clamp(5.0, 140.0);
        state.current_a = state.power_kw * 1000.0 / state.voltage_v;
    } else if speed_delta < -0.5 {
        let regen = regen_override.unwrap_or(0.6);
        state.power_kw = (-regen * 45.0).max(-48.0);
        state.current_a = state.power_kw * 1000.0 / state.voltage_v;
    } else {
        state.power_kw = 2.5;
        state.current_a = 6.8;
    }

    let energy_delta_kwh = state.power_kw * (STEP_SECONDS / 3600.0);
    let soc_delta = (energy_delta_kwh / PACK_CAPACITY_KWH) * 100.0;
    state.state_of_charge_pct = (state.state_of_charge_pct - soc_delta).clamp(5.0, 100.0);
    state.motor_rpm = state.speed_kmh * 95.0;
    state.motor_torque_nm = state.power_kw * 3.2;
    state.battery_temp_c = 25.0 + state.power_kw * 0.03;
    state.voltage_v = 370.0 - state.power_kw * 0.15;
}

fn simulate_highway_driving(
    state: &mut DemoSimulationState,
    simulation_step: f64,
    speed_override: Option<f64>,
) {
    state.is_charging = false;
    state.charge_power_kw = 0.0;

    let base_speed = speed_override.unwrap_or(122.0);
    state.speed_kmh = base_speed + (simulation_step * 0.5).sin() * 2.0;
    state.power_kw = 26.5 + (simulation_step * 0.3).sin() * 4.0;
    state.current_a = state.power_kw * 1000.0 / 362.0;
    state.voltage_v = 362.0;

    let energy_delta_kwh = state.power_kw * (STEP_SECONDS / 3600.0);
    state.state_of_charge_pct =
        (state.state_of_charge_pct - (energy_delta_kwh / PACK_CAPACITY_KWH) * 100.0).max(5.0);
    state.battery_temp_c = (31.0 + simulation_step * 0.02).min(42.0);
    state.motor_rpm = state.speed_kmh * 95.0;
    state.motor_torque_nm = 185.0;
}

fn simulate_dc_fast_charging(state: &mut DemoSimulationState) {
    state.speed_kmh = 0.0;
    state.power_kw = 0.0;
    state.motor_rpm = 0.0;
    state.motor_torque_nm = 0.0;
    state.is_charging = true;

    let soc = state.state_of_charge_pct;
    // Mercedes EQA 250 DC 100 kW charging curve.
    let peak_kw = if soc < 55.0 {
        100.0
    } else if soc < 75.0 {
        100.0 - ((soc - 55.0) / 20.0) * 30.0
    } else if soc < 85.0 {
        70.0 - ((soc - 75.0) / 10.0) * 25.0
    } else {
        (45.0 - ((soc - 85.0) / 15.0) * 33.0).max(12.0)
    };

    state.charge_power_kw = peak_kw;
    state.voltage_v = 370.0 + soc * 0.4;
    state.current_a = -(peak_kw * 1000.0) / state.voltage_v;

    // 15x accelerated simulation so a demo charge fills quickly.
    let charged_kwh = peak_kw * (STEP_SECONDS / 3600.0) * 15.0;
    state.state_of_charge_pct =
        (state.state_of_charge_pct + (charged_kwh / PACK_CAPACITY_KWH) * 100.0).min(100.0);
    state.battery_temp_c = (28.0 + soc * 0.15).min(45.0);
}

fn step_generic_derived_metrics(
    state: &mut DemoSimulationState,
    simulation_step: f64,
    throttle_override: Option<f64>,
) {
    let throttle = throttle_override.unwrap_or((state.power_kw / 85.0).clamp(0.0, 1.0));
    state.throttle_position_pct = throttle * 100.0;
    state.engine_load_pct = ((state.power_kw / 140.0) * 100.0).clamp(0.0, 100.0);

    let target_coolant = 82.0 + (state.power_kw * 0.15).min(20.0);
    state.coolant_temp_c += (target_coolant - state.coolant_temp_c) * 0.02;
    state.intake_air_temp_c = 24.0 + (simulation_step * 0.05).sin() * 2.0;

    if state.power_kw > 0.0 {
        let fuel_delta = state.power_kw * 0.0006;
        state.fuel_level_pct = (state.fuel_level_pct - fuel_delta).max(0.0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base_state() -> DemoSimulationState {
        DemoSimulationState {
            speed_kmh: 0.0,
            power_kw: 0.0,
            current_a: 0.0,
            voltage_v: 368.4,
            state_of_charge_pct: 78.5,
            motor_rpm: 0.0,
            motor_torque_nm: 0.0,
            battery_temp_c: 26.5,
            fuel_level_pct: 62.0,
            coolant_temp_c: 88.0,
            intake_air_temp_c: 24.0,
            throttle_position_pct: 0.0,
            engine_load_pct: 0.0,
            is_charging: false,
            charge_power_kw: 0.0,
            vehicle_range_km: 0.0,
        }
    }

    #[test]
    fn city_drive_and_fault_injection_share_the_same_tick() {
        let city = simulate_step(
            base_state(),
            DemoScenarioKind::CityDriving,
            0.2,
            None,
            None,
            None,
        );
        let fault = simulate_step(
            base_state(),
            DemoScenarioKind::FaultInjection,
            0.2,
            None,
            None,
            None,
        );
        assert_eq!(city, fault);
    }

    #[test]
    fn dc_charging_tapers_and_clamps_at_full() {
        let mut state = base_state();
        state.state_of_charge_pct = 50.0;
        let first = simulate_step(
            state.clone(),
            DemoScenarioKind::DcFastCharging,
            0.2,
            None,
            None,
            None,
        );
        assert!(first.is_charging);
        assert_eq!(first.charge_power_kw, 100.0);
        assert_eq!(
            first.vehicle_range_km,
            426.0 * first.state_of_charge_pct / 100.0
        );

        state.state_of_charge_pct = 90.0;
        let taper = simulate_step(
            state,
            DemoScenarioKind::DcFastCharging,
            0.2,
            None,
            None,
            None,
        );
        assert!(taper.charge_power_kw < 45.0);
        assert!(taper.charge_power_kw >= 12.0);
    }
}
