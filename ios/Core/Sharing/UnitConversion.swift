/// Swift face of the shared Rust display-unit conversions.
///
/// Lives in `Core/Sharing` so the app, the widget extension and the SwiftPM tests all
/// call the same Rust core instead of keeping their own factors and formulas.
public enum UnitConversion {
    public static func distance(kilometers: Double, unit: DistanceSystem) -> Double {
        unitsDistanceValue(kilometers: kilometers, unit: unit)
    }

    public static func speed(kilometersPerHour: Double, unit: DistanceSystem) -> Double {
        unitsSpeedValue(kilometersPerHour: kilometersPerHour, unit: unit)
    }

    public static func temperature(celsius: Double, unit: TemperatureScale) -> Double {
        unitsTemperatureValue(celsius: celsius, unit: unit)
    }

    public static func power(kilowatts: Double, unit: PowerScale) -> Double {
        unitsPowerValue(kilowatts: kilowatts, unit: unit)
    }

    /// Consumption is expressed per 100 of the selected distance unit.
    public static func efficiency(
        kilowattHoursPer100Kilometers: Double,
        unit: DistanceSystem
    ) -> Double {
        unitsEfficiencyValue(
            kilowattHoursPer100Kilometers: kilowattHoursPer100Kilometers,
            unit: unit)
    }

    public static func distanceSymbol(_ unit: DistanceSystem) -> String {
        unitsDistanceSymbol(unit: unit)
    }

    public static func speedSymbol(_ unit: DistanceSystem) -> String {
        unitsSpeedSymbol(unit: unit)
    }

    public static func temperatureSymbol(_ unit: TemperatureScale) -> String {
        unitsTemperatureSymbol(unit: unit)
    }

    public static func powerSymbol(_ unit: PowerScale) -> String {
        unitsPowerSymbol(unit: unit)
    }

    public static func efficiencySymbol(_ unit: DistanceSystem) -> String {
        unitsEfficiencySymbol(unit: unit)
    }
}
