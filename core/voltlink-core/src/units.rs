//! Display-unit conversion shared by iOS `UnitPreferences` / `SharedDisplayUnits` and
//! Android `UnitPrefs` / `UnitFormatter`. Telemetry stays SI; only presentation converts.

/// 1 mile in kilometres.
pub const KILOMETERS_PER_MILE: f64 = 1.609_344;
/// 1 mechanical horsepower in kilowatts.
pub const KILOWATTS_PER_HORSEPOWER: f64 = 0.745_699_872;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DistanceSystem {
    Kilometers,
    Miles,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TemperatureScale {
    Celsius,
    Fahrenheit,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PowerScale {
    Kilowatts,
    Horsepower,
}

pub fn distance_value(kilometers: f64, unit: DistanceSystem) -> f64 {
    match unit {
        DistanceSystem::Kilometers => kilometers,
        DistanceSystem::Miles => kilometers / KILOMETERS_PER_MILE,
    }
}

pub fn speed_value(kilometers_per_hour: f64, unit: DistanceSystem) -> f64 {
    distance_value(kilometers_per_hour, unit)
}

pub fn temperature_value(celsius: f64, unit: TemperatureScale) -> f64 {
    match unit {
        TemperatureScale::Celsius => celsius,
        TemperatureScale::Fahrenheit => celsius * 9.0 / 5.0 + 32.0,
    }
}

pub fn power_value(kilowatts: f64, unit: PowerScale) -> f64 {
    match unit {
        PowerScale::Kilowatts => kilowatts,
        PowerScale::Horsepower => kilowatts / KILOWATTS_PER_HORSEPOWER,
    }
}

/// Consumption is expressed per 100 of the selected distance unit.
pub fn efficiency_value(kilowatt_hours_per_100_kilometers: f64, unit: DistanceSystem) -> f64 {
    match unit {
        DistanceSystem::Kilometers => kilowatt_hours_per_100_kilometers,
        DistanceSystem::Miles => kilowatt_hours_per_100_kilometers * KILOMETERS_PER_MILE,
    }
}

pub fn distance_symbol(unit: DistanceSystem) -> String {
    match unit {
        DistanceSystem::Kilometers => "km",
        DistanceSystem::Miles => "mi",
    }
    .to_string()
}

pub fn speed_symbol(unit: DistanceSystem) -> String {
    match unit {
        DistanceSystem::Kilometers => "km/h",
        DistanceSystem::Miles => "mph",
    }
    .to_string()
}

pub fn temperature_symbol(unit: TemperatureScale) -> String {
    match unit {
        TemperatureScale::Celsius => "°C",
        TemperatureScale::Fahrenheit => "°F",
    }
    .to_string()
}

pub fn power_symbol(unit: PowerScale) -> String {
    match unit {
        PowerScale::Kilowatts => "kW",
        PowerScale::Horsepower => "hp",
    }
    .to_string()
}

pub fn efficiency_symbol(unit: DistanceSystem) -> String {
    match unit {
        DistanceSystem::Kilometers => "kWh/100km",
        DistanceSystem::Miles => "kWh/100mi",
    }
    .to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn miles_use_the_exact_km_per_mile_factor() {
        assert!((distance_value(160.9344, DistanceSystem::Miles) - 100.0).abs() < 1e-12);
        assert!((speed_value(100.0, DistanceSystem::Miles) - 62.13711922373339).abs() < 1e-12);
        assert!((efficiency_value(10.0, DistanceSystem::Miles) - 16.09344).abs() < 1e-12);
    }

    #[test]
    fn metric_units_return_the_input_unchanged() {
        assert_eq!(distance_value(12.5, DistanceSystem::Kilometers), 12.5);
        assert_eq!(temperature_value(-5.0, TemperatureScale::Celsius), -5.0);
        assert_eq!(power_value(11.0, PowerScale::Kilowatts), 11.0);
    }

    #[test]
    fn fahrenheit_and_horsepower_convert() {
        assert!((temperature_value(20.0, TemperatureScale::Fahrenheit) - 68.0).abs() < 1e-12);
        assert!((power_value(100.0, PowerScale::Horsepower) - 134.1022089).abs() < 1e-6);
    }
}
