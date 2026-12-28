package com.simonkaring.voltlink.core.units

import com.simonkaring.voltlink.data.DistanceUnit
import com.simonkaring.voltlink.data.PowerUnit
import com.simonkaring.voltlink.data.TemperatureUnit
import uniffi.voltlink_core.DistanceSystem
import uniffi.voltlink_core.PowerScale
import uniffi.voltlink_core.TemperatureScale
import uniffi.voltlink_core.unitsDistanceSymbol
import uniffi.voltlink_core.unitsDistanceValue
import uniffi.voltlink_core.unitsEfficiencySymbol
import uniffi.voltlink_core.unitsEfficiencyValue
import uniffi.voltlink_core.unitsPowerSymbol
import uniffi.voltlink_core.unitsPowerValue
import uniffi.voltlink_core.unitsSpeedSymbol
import uniffi.voltlink_core.unitsSpeedValue
import uniffi.voltlink_core.unitsTemperatureSymbol
import uniffi.voltlink_core.unitsTemperatureValue

/**
 * Display-unit conversion backed by the shared Rust core (`voltlink-core`). Telemetry stays
 * SI; only presentation converts, matching the iOS `UnitConversion`.
 */
object UnitConversion {
    private fun system(unit: DistanceUnit): DistanceSystem = when (unit) {
        DistanceUnit.KILOMETERS -> DistanceSystem.KILOMETERS
        DistanceUnit.MILES -> DistanceSystem.MILES
    }

    private fun scale(unit: TemperatureUnit): TemperatureScale = when (unit) {
        TemperatureUnit.CELSIUS -> TemperatureScale.CELSIUS
        TemperatureUnit.FAHRENHEIT -> TemperatureScale.FAHRENHEIT
    }

    private fun scale(unit: PowerUnit): PowerScale = when (unit) {
        PowerUnit.KILOWATT -> PowerScale.KILOWATTS
        PowerUnit.HORSEPOWER -> PowerScale.HORSEPOWER
    }

    fun distance(km: Double, unit: DistanceUnit): Double = unitsDistanceValue(km, system(unit))

    fun speed(kmh: Double, unit: DistanceUnit): Double = unitsSpeedValue(kmh, system(unit))

    fun temperature(celsius: Double, unit: TemperatureUnit): Double =
        unitsTemperatureValue(celsius, scale(unit))

    fun power(kw: Double, unit: PowerUnit): Double = unitsPowerValue(kw, scale(unit))

    /** Consumption is expressed per 100 of the selected distance unit. */
    fun efficiency(kWhPer100Km: Double, unit: DistanceUnit): Double =
        unitsEfficiencyValue(kWhPer100Km, system(unit))

    fun distanceSymbol(unit: DistanceUnit): String = unitsDistanceSymbol(system(unit))

    fun speedSymbol(unit: DistanceUnit): String = unitsSpeedSymbol(system(unit))

    fun temperatureSymbol(unit: TemperatureUnit): String = unitsTemperatureSymbol(scale(unit))

    fun powerSymbol(unit: PowerUnit): String = unitsPowerSymbol(scale(unit))

    fun efficiencySymbol(unit: DistanceUnit): String = unitsEfficiencySymbol(system(unit))
}
