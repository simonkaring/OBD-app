package com.simonkaring.voltlink.ui

import com.simonkaring.voltlink.core.telemetry.TelemetryMetric
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.core.units.UnitConversion
import com.simonkaring.voltlink.data.DistanceUnit
import com.simonkaring.voltlink.data.PowerUnit
import com.simonkaring.voltlink.data.TemperatureUnit

/** Display-unit bundle: telemetry stays SI, conversion happens only at render time. */
data class UnitPrefs(
    val distance: DistanceUnit = DistanceUnit.KILOMETERS,
    val temperature: TemperatureUnit = TemperatureUnit.CELSIUS,
    val power: PowerUnit = PowerUnit.KILOWATT,
) {
    fun value(metric: TelemetryMetric, snapshot: TelemetrySnapshot): Double =
        converted(metric, metric.value(snapshot))

    fun unit(metric: TelemetryMetric): String = when {
        metric.isEfficiency -> efficiencyUnitLabel
        metric == TelemetryMetric.SPEED -> speedUnit
        metric.isDistance -> distanceUnitLabel
        metric.isTemperature -> temperatureUnitLabel
        metric.isPower -> powerUnitLabel
        else -> metric.unitSymbol
    }

    fun speedValue(kmh: Double): Double = UnitConversion.speed(kmh, distance)

    /** Converts an already-decoded power reading (kW) for render-only surfaces. */
    fun powerValue(kilowatts: Double): Double = UnitConversion.power(kilowatts, power)

    /** Converts an already-decoded temperature reading (°C) for render-only surfaces. */
    fun temperatureValue(celsius: Double): Double = UnitConversion.temperature(celsius, temperature)

    /** Converts an already-decoded distance reading (km) for render-only surfaces. */
    fun distanceValue(km: Double): Double = UnitConversion.distance(km, distance)

    /** Consumption is stated per 100 km; a miles reader expects it per 100 miles. */
    fun efficiencyValue(kWhPer100Km: Double): Double = UnitConversion.efficiency(kWhPer100Km, distance)

    val efficiencyUnitLabel: String
        get() = UnitConversion.efficiencySymbol(distance)

    val powerUnitLabel: String get() = UnitConversion.powerSymbol(power)

    val temperatureUnitLabel: String get() = UnitConversion.temperatureSymbol(temperature)

    val speedUnit: String get() = UnitConversion.speedSymbol(distance)

    val distanceUnitLabel: String get() = UnitConversion.distanceSymbol(distance)

    private fun converted(metric: TelemetryMetric, raw: Double): Double = when {
        metric.isEfficiency -> UnitConversion.efficiency(raw, distance)
        metric == TelemetryMetric.SPEED -> UnitConversion.speed(raw, distance)
        metric.isDistance -> UnitConversion.distance(raw, distance)
        metric.isTemperature -> UnitConversion.temperature(raw, temperature)
        metric.isPower -> UnitConversion.power(raw, power)
        else -> raw
    }

    fun range(metric: TelemetryMetric): ClosedFloatingPointRange<Double> =
        converted(metric, metric.rangeStart)..converted(metric, metric.rangeEnd)
}
