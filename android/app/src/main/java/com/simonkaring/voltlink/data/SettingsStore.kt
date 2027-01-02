package com.simonkaring.voltlink.data

import android.content.Context
import com.simonkaring.voltlink.core.units.UnitConversion
import com.simonkaring.voltlink.core.vehicles.VehicleProfileId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DistanceUnit(val label: String) { KILOMETERS("km"), MILES("mi") }

enum class TemperatureUnit(val label: String) { CELSIUS("°C"), FAHRENHEIT("°F") }

enum class PowerUnit(val label: String) { KILOWATT("kW"), HORSEPOWER("hp") }

/**
 * Persisted user preferences. Telemetry itself stays SI; conversions happen only at render
 * time, matching the iOS `UnitPreferences` contract.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("voltlink_settings", Context.MODE_PRIVATE)

    // Fresh installs start on the OBDb community EQA set: it is the richest decoder for the
    // car this app targets (SOC, current, temperatures and the chassis signals the verified
    // profile cannot read). A stored choice always wins. See VehicleProfiles in the bundle.
    private val _selectedProfile = MutableStateFlow(
        prefs.getString(KEY_PROFILE, null)
            ?.let { name -> VehicleProfileId.entries.firstOrNull { it.name == name } }
            ?: VehicleProfileId.MERCEDES_EQ_A_OBDb,
    )
    val selectedProfile: StateFlow<VehicleProfileId> = _selectedProfile.asStateFlow()

    private val _selectedModelId = MutableStateFlow(prefs.getString(KEY_MODEL_ID, null))
    val selectedModelId: StateFlow<String?> = _selectedModelId.asStateFlow()

    private val _selectedModelName = MutableStateFlow(prefs.getString(KEY_MODEL_NAME, null))
    val selectedModelName: StateFlow<String?> = _selectedModelName.asStateFlow()

    private val _distanceUnit = MutableStateFlow(
        enumOrDefault(prefs.getString(KEY_DISTANCE, null), DistanceUnit.KILOMETERS),
    )
    val distanceUnit: StateFlow<DistanceUnit> = _distanceUnit.asStateFlow()

    private val _temperatureUnit = MutableStateFlow(
        enumOrDefault(prefs.getString(KEY_TEMPERATURE, null), TemperatureUnit.CELSIUS),
    )
    val temperatureUnit: StateFlow<TemperatureUnit> = _temperatureUnit.asStateFlow()

    private val _powerUnit = MutableStateFlow(
        enumOrDefault(prefs.getString(KEY_POWER, null), PowerUnit.KILOWATT),
    )
    val powerUnit: StateFlow<PowerUnit> = _powerUnit.asStateFlow()

    private val _chargeTargetPercent = MutableStateFlow(prefs.getInt(KEY_CHARGE_TARGET, 80))
    val chargeTargetPercent: StateFlow<Int> = _chargeTargetPercent.asStateFlow()

    private val _tripCostPerKWh = MutableStateFlow(prefs.getFloat(KEY_TRIP_COST, 0f).toDouble())
    val tripCostPerKWh: StateFlow<Double> = _tripCostPerKWh.asStateFlow()

    // The charging status card kept the old key so existing installs keep their choice.
    private val _chargingStatusEnabled = MutableStateFlow(prefs.getBoolean(KEY_CHARGING_STATUS, false))
    val chargingStatusEnabled: StateFlow<Boolean> = _chargingStatusEnabled.asStateFlow()

    private val _alertChargeTargetReached = MutableStateFlow(prefs.getBoolean(KEY_ALERT_TARGET, false))
    val alertChargeTargetReached: StateFlow<Boolean> = _alertChargeTargetReached.asStateFlow()

    private val _alertChargingFinished = MutableStateFlow(prefs.getBoolean(KEY_ALERT_FINISHED, false))
    val alertChargingFinished: StateFlow<Boolean> = _alertChargingFinished.asStateFlow()

    private val _alertAdapterDisconnected = MutableStateFlow(prefs.getBoolean(KEY_ALERT_ADAPTER, false))
    val alertAdapterDisconnected: StateFlow<Boolean> = _alertAdapterDisconnected.asStateFlow()

    private val _alertFaultCodes = MutableStateFlow(prefs.getBoolean(KEY_ALERT_FAULTS, false))
    val alertFaultCodes: StateFlow<Boolean> = _alertFaultCodes.asStateFlow()

    private val _serviceRemindersEnabled = MutableStateFlow(prefs.getBoolean(KEY_SERVICE_REMINDER, false))
    val serviceRemindersEnabled: StateFlow<Boolean> = _serviceRemindersEnabled.asStateFlow()

    private val _autoTrips = MutableStateFlow(prefs.getBoolean(KEY_AUTO_TRIPS, true))
    val autoTrips: StateFlow<Boolean> = _autoTrips.asStateFlow()

    private val _autoReconnectAdapter = MutableStateFlow(prefs.getBoolean(KEY_AUTO_RECONNECT, true))
    val autoReconnectAdapter: StateFlow<Boolean> = _autoReconnectAdapter.asStateFlow()

    private val _dashboardLayout = MutableStateFlow(
        DashboardLayout.decode(prefs.getString(KEY_DASHBOARD_LAYOUT, null)),
    )
    val dashboardLayout: StateFlow<DashboardLayout> = _dashboardLayout.asStateFlow()

    var lastAdapterAddress: String?
        get() = prefs.getString(KEY_LAST_ADAPTER, null)
        set(value) = prefs.edit().putString(KEY_LAST_ADAPTER, value).apply()

    fun setProfile(id: VehicleProfileId) {
        _selectedProfile.value = id
        prefs.edit().putString(KEY_PROFILE, id.name).apply()
    }

    /** Records the catalog row picked in Settings; null falls back to the profile's own name. */
    fun setSelectedModel(id: String?, displayName: String?) {
        _selectedModelId.value = id
        _selectedModelName.value = displayName
        prefs.edit().putString(KEY_MODEL_ID, id).putString(KEY_MODEL_NAME, displayName).apply()
    }

    fun setDistanceUnit(unit: DistanceUnit) {
        _distanceUnit.value = unit
        prefs.edit().putString(KEY_DISTANCE, unit.name).apply()
    }

    fun setTemperatureUnit(unit: TemperatureUnit) {
        _temperatureUnit.value = unit
        prefs.edit().putString(KEY_TEMPERATURE, unit.name).apply()
    }

    fun setPowerUnit(unit: PowerUnit) {
        _powerUnit.value = unit
        prefs.edit().putString(KEY_POWER, unit.name).apply()
    }

    fun setChargeTargetPercent(percent: Int) {
        _chargeTargetPercent.value = percent.coerceIn(50, 100)
        prefs.edit().putInt(KEY_CHARGE_TARGET, _chargeTargetPercent.value).apply()
    }

    fun setTripCostPerKWh(value: Double) {
        _tripCostPerKWh.value = value
        prefs.edit().putFloat(KEY_TRIP_COST, value.toFloat()).apply()
    }

    fun setChargingStatusEnabled(enabled: Boolean) {
        _chargingStatusEnabled.value = enabled
        prefs.edit().putBoolean(KEY_CHARGING_STATUS, enabled).apply()
    }

    fun setAlertChargeTargetReached(enabled: Boolean) {
        _alertChargeTargetReached.value = enabled
        prefs.edit().putBoolean(KEY_ALERT_TARGET, enabled).apply()
    }

    fun setAlertChargingFinished(enabled: Boolean) {
        _alertChargingFinished.value = enabled
        prefs.edit().putBoolean(KEY_ALERT_FINISHED, enabled).apply()
    }

    fun setAlertAdapterDisconnected(enabled: Boolean) {
        _alertAdapterDisconnected.value = enabled
        prefs.edit().putBoolean(KEY_ALERT_ADAPTER, enabled).apply()
    }

    fun setAlertFaultCodes(enabled: Boolean) {
        _alertFaultCodes.value = enabled
        prefs.edit().putBoolean(KEY_ALERT_FAULTS, enabled).apply()
    }

    fun setServiceRemindersEnabled(enabled: Boolean) {
        _serviceRemindersEnabled.value = enabled
        prefs.edit().putBoolean(KEY_SERVICE_REMINDER, enabled).apply()
    }

    fun setAutoTrips(enabled: Boolean) {
        _autoTrips.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_TRIPS, enabled).apply()
    }

    fun setAutoReconnectAdapter(enabled: Boolean) {
        _autoReconnectAdapter.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_RECONNECT, enabled).apply()
    }

    fun setDashboardLayout(layout: DashboardLayout) {
        _dashboardLayout.value = layout
        prefs.edit().putString(KEY_DASHBOARD_LAYOUT, layout.encode()).apply()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(stored: String?, default: T): T =
        stored?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    companion object {
        private const val KEY_PROFILE = "selected_profile"
        private const val KEY_MODEL_ID = "selected_model_id"
        private const val KEY_MODEL_NAME = "selected_model_name"
        private const val KEY_DISTANCE = "distance_unit"
        private const val KEY_TEMPERATURE = "temperature_unit"
        private const val KEY_POWER = "power_unit"
        private const val KEY_CHARGE_TARGET = "charge_target"
        private const val KEY_TRIP_COST = "trip_cost_per_kwh"
        private const val KEY_CHARGING_STATUS = "notifications_enabled"
        private const val KEY_ALERT_TARGET = "alert_charge_target"
        private const val KEY_ALERT_FINISHED = "alert_charging_finished"
        private const val KEY_ALERT_ADAPTER = "alert_adapter_disconnected"
        private const val KEY_ALERT_FAULTS = "alert_fault_codes"
        private const val KEY_SERVICE_REMINDER = "service_reminder_enabled"
        private const val KEY_AUTO_TRIPS = "auto_trips_enabled"
        private const val KEY_AUTO_RECONNECT = "auto_reconnect_adapter"
        private const val KEY_DASHBOARD_LAYOUT = "dashboard_layout"
        private const val KEY_LAST_ADAPTER = "last_adapter"
    }
}

/** Display-unit conversions. Telemetry stays SI; exports always use SI. */
object UnitFormatter {
    fun speed(kmh: Double, unit: DistanceUnit): Double = UnitConversion.speed(kmh, unit)

    fun distance(km: Double, unit: DistanceUnit): Double = UnitConversion.distance(km, unit)

    fun temperature(celsius: Double, unit: TemperatureUnit): Double =
        UnitConversion.temperature(celsius, unit)

    fun power(kw: Double, unit: PowerUnit): Double = UnitConversion.power(kw, unit)

    fun speedLabel(unit: DistanceUnit): String = UnitConversion.speedSymbol(unit)

    fun distanceLabel(unit: DistanceUnit): String = UnitConversion.distanceSymbol(unit)

    fun powerLabel(unit: PowerUnit): String = UnitConversion.powerSymbol(unit)
}
