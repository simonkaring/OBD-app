package com.simonkaring.voltlink.core

import com.simonkaring.voltlink.core.export.TripExport
import com.simonkaring.voltlink.core.history.ChargingHistoryInsights
import com.simonkaring.voltlink.core.history.TripHistoryInsights
import com.simonkaring.voltlink.core.obd.DtcDecoding
import com.simonkaring.voltlink.core.obd.FreezeFrameSignal
import com.simonkaring.voltlink.core.obd.UdsDiagnostics
import com.simonkaring.voltlink.core.obd.IsoTp
import com.simonkaring.voltlink.core.obd.TelemetryUpdate
import com.simonkaring.voltlink.core.obd.hexBytesAfter
import com.simonkaring.voltlink.core.telemetry.ChargePowerSource
import com.simonkaring.voltlink.core.telemetry.ChargingCurveSample
import com.simonkaring.voltlink.core.telemetry.ChargingPowerEstimator
import com.simonkaring.voltlink.core.telemetry.ChargingSessionMath
import com.simonkaring.voltlink.core.telemetry.ChargingTimeEstimator
import com.simonkaring.voltlink.core.telemetry.TelemetryMetric
import com.simonkaring.voltlink.core.telemetry.TelemetryPlausibility
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.core.telemetry.TripMath
import com.simonkaring.voltlink.core.units.UnitConversion
import com.simonkaring.voltlink.core.vehicles.GenericObd2Profile
import com.simonkaring.voltlink.core.vehicles.BuiltInProfileConfiguration
import com.simonkaring.voltlink.core.vehicles.HyundaiKiaEgmpProfile
import com.simonkaring.voltlink.core.vehicles.MercedesEqa250Profile
import com.simonkaring.voltlink.core.vehicles.MercedesEqaObdbProfile
import com.simonkaring.voltlink.core.vehicles.NissanLeafZe1Profile
import com.simonkaring.voltlink.core.vehicles.VehicleProfile
import com.simonkaring.voltlink.core.vehicles.VolkswagenMebProfile
import com.simonkaring.voltlink.core.vehicles.AbrpExpression
import com.simonkaring.voltlink.core.vehicles.CommunityPidContribution
import com.simonkaring.voltlink.core.vehicles.Powertrain
import com.simonkaring.voltlink.core.vehicles.ServiceReminderMonitor
import com.simonkaring.voltlink.core.vehicles.TelemetrySupport
import com.simonkaring.voltlink.core.vehicles.VehicleCatalog
import com.simonkaring.voltlink.core.vehicles.VehicleModelEntry
import com.simonkaring.voltlink.data.ChargingSessionRecord
import com.simonkaring.voltlink.data.DistanceUnit
import com.simonkaring.voltlink.data.PowerUnit
import com.simonkaring.voltlink.data.TemperatureUnit
import com.simonkaring.voltlink.data.TripRecord
import com.simonkaring.voltlink.data.TripSample
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.math.roundToLong
import uniffi.voltlink_core.DemoScenarioKind
import uniffi.voltlink_core.DemoSimulationState
import uniffi.voltlink_core.VehicleProfileKind
import uniffi.voltlink_core.communityCleanedResponse
import uniffi.voltlink_core.communityIsFailureResponse
import uniffi.voltlink_core.demoSimulateStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the shared `core/fixtures` corpus against the app-facing parser and evaluator
 * (which delegate to the Rust core). Each failure names the case.
 */
class CoreParityTest {
    private fun fixtureText(name: String): String {
        val dir = System.getProperty("core.fixtures") ?: error("core.fixtures system property not set")
        return File(dir, name).readText()
    }

    private fun fixture(name: String): JsonObject =
        Json.parseToJsonElement(fixtureText(name)).jsonObject

    private fun cases(name: String): List<JsonObject> =
        Json.parseToJsonElement(fixtureText(name)).jsonArray.map { it.jsonObject }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.name() = str("name")
    private fun JsonObject.dbl(key: String) = getValue(key).jsonPrimitive.double
    private fun JsonObject.optionalDbl(key: String): Double? {
        val element = get(key)
        return if (element == null || element is JsonNull) null else element.jsonPrimitive.double
    }
    private fun bytes(element: Any?): List<Byte>? =
        if (element == null || element is JsonNull) null
        else (element as JsonArray).map { it.jsonPrimitive.int.toByte() }
    private fun JsonObject.curve(key: String = "observed_curve"): List<ChargingCurveSample> =
        getValue(key).jsonArray.map {
            val point = it.jsonObject
            ChargingCurveSample(point.dbl("soc_pct"), point.dbl("power_kw"))
        }

    @Test
    fun coreVersionLoads() {
        assertTrue(uniffi.voltlink_core.coreVersion().isNotEmpty())
    }

    @Test
    fun cleanResponse() {
        for (case in cases("clean_elm_response.json")) {
            assertEquals("app: ${case.name()}", case.str("expected"), IsoTp.cleanElmResponse(case.str("raw")))
        }
    }

    @Test
    fun isoTp() {
        for (case in cases("isotp.json")) {
            val raw = case.str("raw")
            val expected = case.getValue("expected").jsonArray.map {
                IsoTp.EcuPayload(it.jsonObject.str("ecu"), it.jsonObject.str("payload"))
            }
            assertEquals("app: ${case.name()}", expected, IsoTp.assemblePayloads(raw))
        }
    }

    @Test
    fun hexBytes() {
        for (case in cases("hex_bytes.json")) {
            val expected = bytes(case["expected"])
            assertEquals("app: ${case.name()}", expected, IsoTp.hexBytes(case.str("hex")).toList())
        }
    }

    @Test
    fun hexBytesAfter() {
        for (case in cases("hex_bytes_after.json")) {
            val hex = case.str("hex")
            val marker = case.str("marker")
            val expected = bytes(case["expected"])
            assertEquals("app: ${case.name()}", expected, hex.hexBytesAfter(marker)?.toList())
        }
    }

    @Test
    fun abrpEvaluate() {
        for (case in cases("abrp_expr.json")) {
            val equation = case.str("equation")
            val input = bytes(case["bytes"])!!.toByteArray()
            val expected = case.getValue("expected").jsonPrimitive.doubleOrNull
            val actual = AbrpExpression.evaluate(equation, input)
            if (expected == null || actual == null) {
                assertEquals("app: ${case.name()}", expected, actual)
            } else {
                assertEquals("app: ${case.name()}", expected, actual, 1e-9)
            }
        }
    }

    @Test
    fun chargingTimeEstimator() {
        val fixture = fixture("charging_time_estimator.json")

        for (case in fixture.getValue("seconds_to_target").jsonArray.map { it.jsonObject }) {
            val actual = ChargingTimeEstimator.secondsToTarget(
                currentSoc = case.dbl("current_soc"),
                targetSoc = case.dbl("target_soc"),
                currentPowerKW = case.dbl("current_power_kw"),
                capacityKWh = case.dbl("capacity_kwh"),
                observedCurve = case.curve(),
            )
            val expected = case.optionalDbl("expected")
            if (expected == null || actual == null) {
                assertEquals("app: ${case.name()}", expected, actual)
            } else {
                assertEquals("app: ${case.name()}", expected, actual, 1e-6)
            }
        }

        for (case in fixture.getValue("projected_power").jsonArray.map { it.jsonObject }) {
            val actual = ChargingTimeEstimator.projectedPowerKW(
                soc = case.dbl("soc"),
                currentSoc = case.dbl("current_soc"),
                currentPowerKW = case.dbl("current_power_kw"),
                observedCurve = case.curve(),
            )
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }

        for (case in fixture.getValue("observed_taper_slope").jsonArray.map { it.jsonObject }) {
            val actual = ChargingTimeEstimator.observedTaperSlope(case.curve())
            val expected = case.optionalDbl("expected")
            if (expected == null || actual == null) {
                assertEquals("app: ${case.name()}", expected, actual)
            } else {
                assertEquals("app: ${case.name()}", expected, actual, 1e-9)
            }
        }
    }

    private fun JsonElement.plausibilityDouble(): Double? {
        if (this is JsonNull) return null
        val primitive = jsonPrimitive
        if (!primitive.isString) return primitive.double
        return when (val text = primitive.content) {
            "NaN" -> Double.NaN
            "Infinity" -> Double.POSITIVE_INFINITY
            "-Infinity" -> Double.NEGATIVE_INFINITY
            else -> error("unknown number text $text")
        }
    }

    private fun plausibilityMetric(name: String): TelemetryMetric = when (name) {
        "frontLeftWheelSpeed" -> TelemetryMetric.FRONT_LEFT_WHEEL_SPEED
        "frontRightWheelSpeed" -> TelemetryMetric.FRONT_RIGHT_WHEEL_SPEED
        "rearLeftWheelSpeed" -> TelemetryMetric.REAR_LEFT_WHEEL_SPEED
        "rearRightWheelSpeed" -> TelemetryMetric.REAR_RIGHT_WHEEL_SPEED
        "longitudinalAcceleration" -> TelemetryMetric.LONGITUDINAL_ACCELERATION
        "lateralAcceleration" -> TelemetryMetric.LATERAL_ACCELERATION
        "yawRate" -> TelemetryMetric.YAW_RATE
        "steeringAngle" -> TelemetryMetric.STEERING_ANGLE
        "brakeCylinderPressure" -> TelemetryMetric.BRAKE_CYLINDER_PRESSURE
        "vacuumBrakePressure" -> TelemetryMetric.VACUUM_BRAKE_PRESSURE
        "aux12VHighDefinition" -> TelemetryMetric.AUX_12V_HIGH_DEFINITION
        "converterRequestedVoltage" -> TelemetryMetric.CONVERTER_REQUESTED_VOLTAGE
        "serviceDistance" -> TelemetryMetric.SERVICE_DISTANCE
        "driveUnitTemp" -> TelemetryMetric.DRIVE_UNIT_TEMP
        "motorTemp" -> TelemetryMetric.MOTOR_TEMP
        "instantEfficiency" -> TelemetryMetric.INSTANT_EFFICIENCY
        "speed" -> TelemetryMetric.SPEED
        else -> error("unknown metric $name")
    }

    private fun plausibilityUpdate(case: JsonObject): TelemetryUpdate {
        val values = case.getValue("values").jsonArray
        fun number(index: Int): Double =
            values[index].plausibilityDouble() ?: error("${case.name()}: missing number at $index")
        return when (val update = case.str("update")) {
            "speed" -> TelemetryUpdate.Speed(number(0))
            "power" -> TelemetryUpdate.Power(number(0), number(1), number(2))
            "packVoltage" -> TelemetryUpdate.PackVoltage(number(0))
            "packCurrent" -> TelemetryUpdate.PackCurrent(number(0))
            "soc" -> TelemetryUpdate.Soc(number(0))
            "soh" -> TelemetryUpdate.Soh(number(0))
            "batteryTemp" -> TelemetryUpdate.BatteryTemp(number(0), number(1), number(2))
            "aux12V" -> TelemetryUpdate.Aux12V(number(0))
            "motorStats" -> TelemetryUpdate.MotorStats(number(0), number(1))
            "motorRpm" -> TelemetryUpdate.MotorRpm(number(0))
            "motorTorque" -> TelemetryUpdate.MotorTorque(number(0))
            "hvacPower" -> TelemetryUpdate.HvacPower(number(0))
            "chargingStats" -> TelemetryUpdate.ChargingStats(
                values.firstOrNull()?.plausibilityDouble(),
                case["acOrDc"]?.jsonPrimitive?.content ?: "AC",
            )
            "genericPid" -> TelemetryUpdate.GenericPid("01", "0C", "1AF8")
            "fuelLevel" -> TelemetryUpdate.FuelLevel(number(0))
            "throttlePosition" -> TelemetryUpdate.ThrottlePosition(number(0))
            "engineLoad" -> TelemetryUpdate.EngineLoad(number(0))
            "coolantTemp" -> TelemetryUpdate.CoolantTemp(number(0))
            "intakeAirTemp" -> TelemetryUpdate.IntakeAirTemp(number(0))
            "ambientAirTemp" -> TelemetryUpdate.AmbientAirTemp(number(0))
            "maf" -> TelemetryUpdate.Maf(number(0))
            "manifoldPressure" -> TelemetryUpdate.ManifoldPressure(number(0))
            "oilTemp" -> TelemetryUpdate.OilTemp(number(0))
            "timingAdvance" -> TelemetryUpdate.TimingAdvance(number(0))
            "barometricPressure" -> TelemetryUpdate.BarometricPressure(number(0))
            "vehicleRange" -> TelemetryUpdate.VehicleRange(number(0))
            "communityMetric" -> TelemetryUpdate.CommunityMetric(
                plausibilityMetric(case.str("metric")),
                number(0),
            )
            else -> error("unknown update $update")
        }
    }

    @Test
    fun telemetryPlausibility() {
        for (case in cases("telemetry_plausibility.json")) {
            val expected = case.getValue("expected").jsonPrimitive.boolean
            assertEquals(
                "app: ${case.name()}",
                expected,
                TelemetryPlausibility.isPlausible(plausibilityUpdate(case)),
            )
        }
    }

    private fun JsonObject.optionalStr(key: String): String? {
        val element = get(key)
        return if (element == null || element is JsonNull) null else element.jsonPrimitive.content
    }

    private fun JsonObject.optionalLong(key: String): Long? =
        optionalStr(key)?.toLong()

    private fun JsonObject.optionalInt(key: String): Int? = optionalStr(key)?.toInt()

    private fun zoneFor(offsetMinutes: Int): ZoneOffset =
        ZoneOffset.ofTotalSeconds(offsetMinutes * 60)

    private fun chargeSource(name: String?): ChargePowerSource? = when (name) {
        null -> null
        "measured" -> ChargePowerSource.MEASURED
        "socEstimate" -> ChargePowerSource.SOC_ESTIMATE
        else -> error("unknown source $name")
    }

    private fun chargeSourceName(source: ChargePowerSource?): String? = when (source) {
        null -> null
        ChargePowerSource.MEASURED -> "measured"
        ChargePowerSource.SOC_ESTIMATE -> "socEstimate"
    }

    @Test
    fun chargingPowerEstimator() {
        for (case in cases("charging_power_estimator.json")) {
            val estimator = ChargingPowerEstimator()
            val initial = case.getValue("initial").jsonObject
            var snapshot = TelemetrySnapshot(
                isCharging = initial.getValue("is_charging").jsonPrimitive.boolean,
                chargePowerKW = initial.dbl("power_kw"),
                chargePowerUpdatedAt = initial.optionalLong("updated_at_ms")?.let(Instant::ofEpochMilli),
                chargePowerSource = chargeSource(initial.optionalStr("source")),
            )
            for ((index, element) in case.getValue("steps").jsonArray.withIndex()) {
                val step = element.jsonObject
                snapshot = estimator.update(
                    soc = step.dbl("soc_pct"),
                    capacityKWh = step.dbl("capacity_kwh"),
                    timestamp = Instant.ofEpochMilli(step.getValue("timestamp_ms").jsonPrimitive.content.toLong()),
                    chargingPermitted = step.getValue("charging_permitted").jsonPrimitive.boolean,
                    snapshot = snapshot,
                )
                val expected = step.getValue("expected").jsonObject
                val label = "app: ${case.name()} step $index"
                assertEquals(
                    "$label source",
                    expected.optionalStr("source"),
                    chargeSourceName(snapshot.chargePowerSource),
                )
                assertEquals(
                    "$label updated",
                    expected.optionalLong("updated_at_ms"),
                    snapshot.chargePowerUpdatedAt?.toEpochMilli(),
                )
                assertEquals(
                    "$label charging",
                    expected.getValue("is_charging").jsonPrimitive.boolean,
                    snapshot.isCharging,
                )
                assertEquals("$label power", expected.dbl("power_kw"), snapshot.chargePowerKW, 1e-6)
            }
        }
    }

    private fun tripSample(case: JsonObject): TripSample = TripSample(
        timestamp = Instant.ofEpochMilli(case.getValue("timestamp_ms").jsonPrimitive.content.toLong()),
        latitude = case.dbl("latitude"),
        longitude = case.dbl("longitude"),
        speedKmH = case.dbl("speed_kmh"),
        powerKW = case.dbl("power_kw"),
        socPct = case.dbl("soc_pct"),
        batteryTempC = case.dbl("battery_temp_c"),
    )

    private fun tripRecord(case: JsonObject): TripRecord = TripRecord(
        startTime = Instant.ofEpochMilli(case.getValue("start_time_ms").jsonPrimitive.content.toLong()),
        vehicleName = case.str("vehicle_name"),
        samples = case.getValue("samples").jsonArray.map { tripSample(it.jsonObject) },
    )

    private fun chargingRecord(case: JsonObject): ChargingSessionRecord = ChargingSessionRecord(
        startTime = Instant.ofEpochMilli(case.getValue("start_time_ms").jsonPrimitive.content.toLong()),
        endTime = case.optionalLong("end_time_ms")?.let(Instant::ofEpochMilli),
        startSocPct = case.dbl("start_soc_pct"),
        endSocPct = case.dbl("end_soc_pct"),
        totalKWhDelivered = case.dbl("total_kwh_delivered"),
        peakPowerKW = case.dbl("peak_power_kw"),
        averagePowerKW = case.dbl("average_power_kw"),
        locationName = case.str("location_name"),
        latitude = case.optionalDbl("latitude"),
        longitude = case.optionalDbl("longitude"),
    )

    @Test
    fun tripExport() {
        val fixture = fixture("trip_export.json")
        for (case in fixture.getValue("trip_csv").jsonArray.map { it.jsonObject }) {
            val trip = tripRecord(case.getValue("trip").jsonObject)
            assertEquals("app: ${case.name()}", case.str("expected"), TripExport.csv(trip))
        }
        for (case in fixture.getValue("trip_gpx").jsonArray.map { it.jsonObject }) {
            val trip = tripRecord(case.getValue("trip").jsonObject)
            val gpx = TripExport.gpx(trip, zone = zoneFor(case.optionalInt("utc_offset_minutes") ?: 0))
            assertEquals("app: ${case.name()}", case.str("expected"), gpx)
        }
        for (case in fixture.getValue("charging_csv").jsonArray.map { it.jsonObject }) {
            val session = chargingRecord(case.getValue("session").jsonObject)
            assertEquals("app: ${case.name()}", case.str("expected"), TripExport.chargingCsv(session))
        }
        for (case in fixture.getValue("filenames").jsonArray.map { it.jsonObject }) {
            val start = Instant.ofEpochMilli(case.getValue("start_time_ms").jsonPrimitive.content.toLong())
            val zone = zoneFor(case.str("utc_offset_minutes").toInt())
            val actual = when (case.str("kind")) {
                "trip" -> TripExport.tripFilename(TripRecord(startTime = start), case.str("extension"), zone)
                "charging" -> TripExport.chargingFilename(ChargingSessionRecord(startTime = start), case.str("extension"), zone)
                else -> error("unknown filename kind")
            }
            assertEquals("app: ${case.name()}", case.str("expected"), actual)
        }
    }

    private fun tripHistoryTrip(case: JsonObject): TripRecord {
        val startMs = case.getValue("start_time_ms").jsonPrimitive.content.toLong()
        return TripRecord(
            startTime = Instant.ofEpochMilli(startMs),
            endTime = if (case.getValue("completed").jsonPrimitive.boolean) {
                Instant.ofEpochMilli(startMs).plusSeconds(600)
            } else {
                null
            },
            distanceKm = case.dbl("distance_km"),
            startSocPct = 80.0,
            totalKWhUsed = case.dbl("total_kwh_used"),
            totalKWhRecovered = case.optionalDbl("total_kwh_recovered"),
            energyComplete = case["energy_complete"]?.jsonPrimitive?.boolean ?: true,
            distanceComplete = case["distance_complete"]?.jsonPrimitive?.boolean ?: true,
        )
    }

    @Test
    fun tripHistoryInsights() {
        for (case in cases("trip_history_insights.json")) {
            val trips = case.getValue("trips").jsonArray.map { tripHistoryTrip(it.jsonObject) }
            val actual = TripHistoryInsights.summarize(
                trips,
                Instant.ofEpochMilli(case.getValue("since_ms").jsonPrimitive.content.toLong()),
                pricePerKWh = case.dbl("price_per_kwh"),
            )
            val expected = case.getValue("expected").jsonObject
            val label = "app: ${case.name()}"
            assertEquals(label, expected.getValue("trip_count").jsonPrimitive.int, actual.tripCount)
            assertEquals(label, expected["energy_complete"]?.jsonPrimitive?.boolean ?: (actual.tripCount > 0), actual.energyComplete)
            assertEquals(label, expected.getValue("has_cost").jsonPrimitive.boolean, actual.hasCost)
            assertEquals(label, expected.dbl("distance_km"), actual.distanceKm, 1e-9)
            assertEquals(label, expected.dbl("energy_kwh"), actual.energyKWh, 1e-9)
            assertEquals(label, expected.dbl("efficiency_kwh_per_100_km"), actual.efficiencyKWhPer100Km, 1e-9)
            assertEquals(label, expected.dbl("cost"), actual.cost, 1e-9)
        }
    }

    private fun freezeFrameSignal(name: String): FreezeFrameSignal = when (name) {
        "engineLoad" -> FreezeFrameSignal.ENGINE_LOAD
        "coolantTemp" -> FreezeFrameSignal.COOLANT_TEMP
        "rpm" -> FreezeFrameSignal.RPM
        "speed" -> FreezeFrameSignal.SPEED
        "intakeAirTemp" -> FreezeFrameSignal.INTAKE_AIR_TEMP
        "throttlePosition" -> FreezeFrameSignal.THROTTLE_POSITION
        "fuelLevel" -> FreezeFrameSignal.FUEL_LEVEL
        "controlModuleVoltage" -> FreezeFrameSignal.CONTROL_MODULE_VOLTAGE
        else -> error("unknown freeze-frame signal $name")
    }

    @Test
    fun freezeFrame() {
        val fixture = fixture("freeze_frame.json")
        for (case in fixture.getValue("signals").jsonArray.map { it.jsonObject }) {
            val signal = freezeFrameSignal(case.str("signal"))
            val label = "app: ${case.str("signal")}"
            assertEquals(label, case.getValue("pid").jsonPrimitive.int, signal.pid)
            assertEquals(label, case.str("label"), signal.label)
            assertEquals(label, case.str("unit"), signal.unit)
            assertEquals(label, case.str("command"), signal.command)
        }
        for (case in fixture.getValue("decode").jsonArray.map { it.jsonObject }) {
            val signal = freezeFrameSignal(case.str("signal"))
            val bytes = case.getValue("bytes").jsonArray.map { it.jsonPrimitive.int.toByte() }.toByteArray()
            val actual = signal.decode(bytes)
            val expected = case.optionalDbl("expected")
            if (actual == null || expected == null) {
                assertEquals("app: ${case.name()}", expected, actual)
            } else {
                assertEquals("app: ${case.name()}", expected, actual, 1e-9)
            }
        }
        for (case in fixture.getValue("parse").jsonArray.map { it.jsonObject }) {
            val signal = freezeFrameSignal(case.str("signal"))
            val actual = signal.parse(case.str("raw"))
            val expected = case.optionalDbl("expected")
            if (actual == null || expected == null) {
                assertEquals("app: ${case.name()}", expected, actual)
            } else {
                assertEquals("app: ${case.name()}", expected, actual, 1e-9)
            }
        }
        for (case in fixture.getValue("display").jsonArray.map { it.jsonObject }) {
            val signal = freezeFrameSignal(case.str("signal"))
            val value = case.getValue("value").plausibilityDouble()!!
            assertEquals("app: ${case.str("signal")}", case.str("expected"), signal.display(value))
        }
        for (case in fixture.getValue("ordered").jsonArray.map { it.jsonObject }) {
            val frames = case.getValue("frames").jsonObject.mapValues { it.value.jsonPrimitive.content }
            val expected = case.getValue("expected").jsonArray.map {
                it.jsonObject.str("label") to it.jsonObject.str("value")
            }
            assertEquals("app: ${case.name()}", expected, FreezeFrameSignal.orderedValues(frames))
        }
    }

    @Test
    fun tripMath() {
        for (case in cases("trip_math.json")) {
            val input = case.getValue("input").jsonObject
            val actual = TripMath.advance(
                distanceKm = input.dbl("distance_km"),
                kWhUsed = input.dbl("kwh_used"),
                kWhRecovered = input.dbl("kwh_recovered"),
                energyComplete = input.getValue("energy_complete").jsonPrimitive.boolean,
                intervalSeconds = input.dbl("interval_seconds"),
                speedKmH = input.dbl("speed_kmh"),
                powerKW = input.dbl("power_kw"),
                hasFreshSpeed = input.getValue("has_fresh_speed").jsonPrimitive.boolean,
                hasFreshPower = input.getValue("has_fresh_power").jsonPrimitive.boolean,
                hasPowerData = input.getValue("has_power_data").jsonPrimitive.boolean,
                isCharging = input.getValue("is_charging").jsonPrimitive.boolean,
            )
            val expected = case.getValue("expected").jsonObject
            val label = "app: ${case.name()}"
            assertEquals(label, expected.dbl("distance_km"), actual.distanceKm, 1e-9)
            assertEquals(label, expected.dbl("kwh_used"), actual.kWhUsed, 1e-9)
            assertEquals(label, expected.dbl("kwh_recovered"), actual.kWhRecovered, 1e-9)
            assertEquals(label, expected.getValue("energy_complete").jsonPrimitive.boolean, actual.energyComplete)
        }
    }

    @Test
    fun serviceReminder() {
        for (case in cases("service_reminder.json")) {
            val remaining = case.getValue("remaining_km").plausibilityDouble()!!
            val threshold = case.getValue("threshold_km").plausibilityDouble()!!
            val lastNotified = case.get("last_notified_at_ms")
                ?.takeIf { it !is JsonNull }
                ?.jsonPrimitive?.content?.toLong()
            val actual = ServiceReminderMonitor.shouldRemind(
                remainingKm = remaining,
                thresholdKm = threshold,
                lastNotifiedAtMillis = lastNotified,
                enabled = case.getValue("enabled").jsonPrimitive.boolean,
                atMillis = case.getValue("at_ms").jsonPrimitive.content.toLong(),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
    }

    private fun distanceUnit(name: String): DistanceUnit = when (name) {
        "kilometers" -> DistanceUnit.KILOMETERS
        "miles" -> DistanceUnit.MILES
        else -> error("unknown distance unit $name")
    }

    private fun temperatureUnit(name: String): TemperatureUnit = when (name) {
        "celsius" -> TemperatureUnit.CELSIUS
        "fahrenheit" -> TemperatureUnit.FAHRENHEIT
        else -> error("unknown temperature unit $name")
    }

    private fun powerUnit(name: String): PowerUnit = when (name) {
        "kilowatts" -> PowerUnit.KILOWATT
        "horsepower" -> PowerUnit.HORSEPOWER
        else -> error("unknown power unit $name")
    }

    @Test
    fun units() {
        val fixture = fixture("units.json")
        for (case in fixture.getValue("distance").jsonArray.map { it.jsonObject }) {
            val actual = UnitConversion.distance(case.dbl("kilometers"), distanceUnit(case.str("unit")))
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }
        for (case in fixture.getValue("speed").jsonArray.map { it.jsonObject }) {
            val actual = UnitConversion.speed(case.dbl("kilometers_per_hour"), distanceUnit(case.str("unit")))
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }
        for (case in fixture.getValue("temperature").jsonArray.map { it.jsonObject }) {
            val actual = UnitConversion.temperature(case.dbl("celsius"), temperatureUnit(case.str("unit")))
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }
        for (case in fixture.getValue("power").jsonArray.map { it.jsonObject }) {
            val actual = UnitConversion.power(case.dbl("kilowatts"), powerUnit(case.str("unit")))
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }
        for (case in fixture.getValue("efficiency").jsonArray.map { it.jsonObject }) {
            val actual = UnitConversion.efficiency(
                case.dbl("kilowatt_hours_per_100_kilometers"),
                distanceUnit(case.str("unit")),
            )
            assertEquals("app: ${case.name()}", case.dbl("expected"), actual, 1e-9)
        }
        for (case in fixture.getValue("symbols").jsonArray.map { it.jsonObject }) {
            val distance = distanceUnit(case.str("distance_unit"))
            val temperature = temperatureUnit(case.str("temperature_unit"))
            val power = powerUnit(case.str("power_unit"))
            assertEquals("app: ${case.name()}", case.str("distance"), UnitConversion.distanceSymbol(distance))
            assertEquals("app: ${case.name()}", case.str("speed"), UnitConversion.speedSymbol(distance))
            assertEquals(
                "app: ${case.name()}",
                case.str("temperature"),
                UnitConversion.temperatureSymbol(temperature),
            )
            assertEquals("app: ${case.name()}", case.str("power"), UnitConversion.powerSymbol(power))
            assertEquals("app: ${case.name()}", case.str("efficiency"), UnitConversion.efficiencySymbol(distance))
        }
    }

    @Test
    fun chargingSessionAveragePower() {
        for (case in cases("charging_session_math.json")) {
            val start = Instant.EPOCH
            val energy = case.getValue("energy_kwh").plausibilityDouble()!!
            val elapsed = case.getValue("elapsed_seconds").plausibilityDouble()!!
            val end = if (elapsed.isFinite()) start.plusMillis((elapsed * 1000.0).roundToLong()) else start
            val actual = ChargingSessionMath.averagePowerKW(energy, start, end)
            val expected = case.optionalDbl("expected")
            val label = "app: ${case.name()}"
            if (actual == null || expected == null) {
                assertEquals(label, expected, actual)
            } else {
                assertEquals(label, expected, actual, 1e-9)
            }
        }
    }

    @Test
    fun communityContribution() {
        val fixture = fixture("community_contribution.json")
        val empty = CommunityPidContribution(
            vehicleName = "x",
            profileId = "p",
            appVersion = "1",
            generatedAt = Instant.EPOCH,
            notes = "",
            entries = emptyList(),
        )
        for (case in fixture.getValue("filenames").jsonArray.map { it.jsonObject }) {
            val contribution = empty.copy(vehicleName = case.str("vehicle_name"))
            assertEquals("app: ${case.name()}", case.str("expected"), contribution.suggestedFilename)
        }
        for (case in fixture.getValue("failures").jsonArray.map { it.jsonObject }) {
            assertEquals(
                "app: ${case.name()}",
                case.getValue("expected").jsonPrimitive.boolean,
                communityIsFailureResponse(case.str("raw")),
            )
        }
        for (case in fixture.getValue("cleaned").jsonArray.map { it.jsonObject }) {
            assertEquals(
                "app: ${case.name()}",
                case.str("expected"),
                communityCleanedResponse(case.str("raw")),
            )
        }
        for (case in fixture.getValue("json").jsonArray.map { it.jsonObject }) {
            val entries = case.getValue("entries").jsonArray.map { element ->
                val entry = element.jsonObject
                CommunityPidContribution.Entry(
                    command = entry.str("command"),
                    response = entry.str("response"),
                    observations = entry.getValue("observations").jsonPrimitive.int,
                    metrics = entry.getValue("metrics").jsonArray.map { metricElement ->
                        val metric = metricElement.jsonObject
                        CommunityPidContribution.Metric(
                            name = metric.str("name"),
                            unit = metric.str("unit"),
                            value = metric.dbl("value"),
                        )
                    },
                )
            }
            val contribution = CommunityPidContribution(
                vehicleName = case.str("vehicle_name"),
                profileId = case.str("profile_id"),
                appVersion = case.str("app_version"),
                generatedAt = Instant.ofEpochMilli(case.getValue("generated_at_ms").jsonPrimitive.content.toLong()),
                notes = case.str("notes"),
                entries = entries,
            )
            assertEquals("app: ${case.name()}", case.str("expected"), contribution.json())
        }
    }

    private fun demoScenario(name: String): DemoScenarioKind = when (name) {
        "cityDriving" -> DemoScenarioKind.CITY_DRIVING
        "highwayCruising" -> DemoScenarioKind.HIGHWAY_CRUISING
        "dcFastCharging" -> DemoScenarioKind.DC_FAST_CHARGING
        "faultInjection" -> DemoScenarioKind.FAULT_INJECTION
        else -> error("unknown demo scenario $name")
    }

    private fun demoState(case: JsonObject): DemoSimulationState = DemoSimulationState(
        speedKmh = case.dbl("speed_kmh"),
        powerKw = case.dbl("power_kw"),
        currentA = case.dbl("current_a"),
        voltageV = case.dbl("voltage_v"),
        stateOfChargePct = case.dbl("state_of_charge_pct"),
        motorRpm = case.dbl("motor_rpm"),
        motorTorqueNm = case.dbl("motor_torque_nm"),
        batteryTempC = case.dbl("battery_temp_c"),
        fuelLevelPct = case.dbl("fuel_level_pct"),
        coolantTempC = case.dbl("coolant_temp_c"),
        intakeAirTempC = case.dbl("intake_air_temp_c"),
        throttlePositionPct = case.dbl("throttle_position_pct"),
        engineLoadPct = case.dbl("engine_load_pct"),
        isCharging = case.getValue("is_charging").jsonPrimitive.boolean,
        chargePowerKw = case.dbl("charge_power_kw"),
        vehicleRangeKm = 0.0,
    )

    @Test
    fun demoSimulation() {
        for (case in cases("demo_simulation.json")) {
            val actual = demoSimulateStep(
                state = demoState(case.getValue("state").jsonObject),
                scenario = demoScenario(case.str("scenario")),
                simulationStep = case.dbl("simulation_step"),
                speedOverride = case.optionalDbl("speed_override"),
                throttleOverride = case.optionalDbl("throttle_override"),
                regenOverride = case.optionalDbl("regen_override"),
            )
            val expected = case.getValue("expected").jsonObject
            val label = "app: ${case.name()}"
            assertEquals(label, expected.dbl("speed_kmh"), actual.speedKmh, 1e-9)
            assertEquals(label, expected.dbl("power_kw"), actual.powerKw, 1e-9)
            assertEquals(label, expected.dbl("current_a"), actual.currentA, 1e-9)
            assertEquals(label, expected.dbl("voltage_v"), actual.voltageV, 1e-9)
            assertEquals(label, expected.dbl("state_of_charge_pct"), actual.stateOfChargePct, 1e-9)
            assertEquals(label, expected.dbl("motor_rpm"), actual.motorRpm, 1e-9)
            assertEquals(label, expected.dbl("motor_torque_nm"), actual.motorTorqueNm, 1e-9)
            assertEquals(label, expected.dbl("battery_temp_c"), actual.batteryTempC, 1e-9)
            assertEquals(label, expected.dbl("fuel_level_pct"), actual.fuelLevelPct, 1e-9)
            assertEquals(label, expected.dbl("coolant_temp_c"), actual.coolantTempC, 1e-9)
            assertEquals(label, expected.dbl("intake_air_temp_c"), actual.intakeAirTempC, 1e-9)
            assertEquals(label, expected.dbl("throttle_position_pct"), actual.throttlePositionPct, 1e-9)
            assertEquals(label, expected.dbl("engine_load_pct"), actual.engineLoadPct, 1e-9)
            assertEquals(label, expected.dbl("charge_power_kw"), actual.chargePowerKw, 1e-9)
            assertEquals(label, expected.dbl("vehicle_range_km"), actual.vehicleRangeKm, 1e-9)
            assertEquals(
                label,
                expected.getValue("is_charging").jsonPrimitive.boolean,
                actual.isCharging,
            )
        }
    }

    private fun catalogEntry(case: JsonObject): VehicleModelEntry =
        VehicleModelEntry(
            id = case.str("id"),
            brandName = case.str("brand_name"),
            modelName = case.str("model_name"),
            years = case.str("years"),
            powertrain = when (case.str("powertrain")) {
                "ev" -> Powertrain.EV
                "phev" -> Powertrain.PHEV
                else -> Powertrain.ICE
            },
            batteryCapacityKWh = case.dbl("battery_capacity_kwh"),
            profileId = VehicleCatalog.profileFor(case.str("profile_id")),
            telemetrySupport = when (case.str("telemetry_support")) {
                "verified" -> TelemetrySupport.VERIFIED
                "community" -> TelemetrySupport.COMMUNITY
                else -> TelemetrySupport.GENERIC
            },
            estimatedRangeKm = case.optionalDbl("estimated_range_km"),
            notes = case.strOrNull("notes"),
            modelFamilyId = case.strOrNull("model_family_id"),
            modelFamilyName = case.strOrNull("model_family_name"),
            variantDisplayName = case.strOrNull("variant_display_name"),
        )

    private fun JsonObject.strOrNull(key: String): String? {
        val element = get(key)
        return if (element == null || element is JsonNull) null else element.jsonPrimitive.content
    }

    @Test
    fun vehicleCatalog() {
        val fixture = fixture("vehicle_catalog.json")
        val defaults = fixture.getValue("defaults").jsonObject
        assertEquals(catalogEntry(defaults.getValue("default_model").jsonObject), VehicleCatalog.defaultModel)
        assertEquals(catalogEntry(defaults.getValue("eqa_obdb_model").jsonObject), VehicleCatalog.eqaOBDbModel)
        assertEquals(catalogEntry(defaults.getValue("generic_ev_model").jsonObject), VehicleCatalog.genericEVModel)

        for (case in fixture.getValue("years").jsonArray.map { it.jsonObject }) {
            val model = VehicleCatalog.genericEVModel.copy(years = case.str("label"))
            assertEquals(
                "app: ${case.name()}",
                case.getValue("expected").jsonArray.map { it.jsonPrimitive.int },
                model.modelYears(case.getValue("latest_year").jsonPrimitive.int),
            )
        }

        val models = fixture.getValue("models").jsonObject.mapValues { catalogEntry(it.value.jsonObject) }
        for (case in fixture.getValue("queries").jsonArray.map { it.jsonObject }) {
            val model = models.getValue(case.str("model"))
            assertEquals(
                "app: ${case.name()}",
                case.getValue("expected").jsonPrimitive.boolean,
                model.matchesCatalogQuery(case.str("query")),
            )
        }

        for (case in fixture.getValue("parse").jsonArray.map { it.jsonObject }) {
            val brands = VehicleCatalog.parse(case.str("json"))
            val label = "app: ${case.name()}"
            assertEquals(
                label,
                case.getValue("expected_brand_ids").jsonArray.map { it.jsonPrimitive.content },
                brands.map { it.id },
            )
            val models = brands.flatMap { brand -> brand.models }
            assertEquals(
                label,
                case.getValue("expected_model_ids").jsonArray.map { it.jsonPrimitive.content },
                models.map { it.id },
            )
            assertEquals(
                label,
                VehicleCatalog.genericEVModel,
                models.first { it.id == VehicleCatalog.genericEVModel.id },
            )
        }

        for (case in fixture.getValue("families").jsonArray.map { it.jsonObject }) {
            val label = "app: ${case.name()}"
            val families = VehicleCatalog.modelFamilies(
                case.getValue("models").jsonArray.map { catalogEntry(it.jsonObject) },
            )
            val expected = case.getValue("expected").jsonArray.map { it.jsonObject }
            assertEquals(label, expected.map { it.str("id") }, families.map { it.id })
            for ((family, item) in families.zip(expected)) {
                assertEquals(label, item.str("name"), family.name)
                assertEquals(
                    label,
                    item.getValue("variant_ids").jsonArray.map { it.jsonPrimitive.content },
                    family.variants.map { it.id },
                )
                assertEquals(
                    label,
                    item.getValue("model_years").jsonArray.map { it.jsonPrimitive.int },
                    family.modelYears,
                )
            }
        }

        for (case in fixture.getValue("profile_options").jsonArray.map { it.jsonObject }) {
            val options = VehicleCatalog.profileOptions(
                case.getValue("models").jsonArray.map { catalogEntry(it.jsonObject) },
                case.strOrNull("selected_model_id"),
                VehicleCatalog.profileFor(case.str("current_profile_id")),
            )
            assertEquals(
                "app: ${case.name()}",
                case.getValue("expected_ids").jsonArray.map { it.jsonPrimitive.content },
                options.map { it.id },
            )
        }

        for (case in fixture.getValue("profile_alternatives").jsonArray.map { it.jsonObject }) {
            val profile = VehicleCatalog.profileFor(case.str("profile_id"))
            val expected = case.getValue("expected").jsonArray.map {
                VehicleCatalog.profileFor(it.jsonPrimitive.content)
            }
            assertEquals("app: ${case.name()}", expected, VehicleCatalog.profileAlternatives(profile))
        }
    }

    private fun updateMap(update: TelemetryUpdate): Map<String, Any?> = when (update) {
        is TelemetryUpdate.Speed -> mapOf("kind" to "speed", "kmh" to update.kmh)
        is TelemetryUpdate.Power ->
            mapOf("kind" to "power", "voltage" to update.voltage, "current" to update.current, "power_kw" to update.powerKW)
        is TelemetryUpdate.PackVoltage -> mapOf("kind" to "pack_voltage", "volts" to update.volts)
        is TelemetryUpdate.PackCurrent -> mapOf("kind" to "pack_current", "amps" to update.amps)
        is TelemetryUpdate.Soc -> mapOf("kind" to "soc", "percent" to update.percent)
        is TelemetryUpdate.Soh -> mapOf("kind" to "soh", "percent" to update.percent)
        is TelemetryUpdate.Aux12V -> mapOf("kind" to "aux12_v", "volts" to update.volts)
        is TelemetryUpdate.MotorStats -> mapOf("kind" to "motor_stats", "rpm" to update.rpm, "torque" to update.torqueNm)
        is TelemetryUpdate.MotorRpm -> mapOf("kind" to "motor_rpm", "rpm" to update.rpm)
        is TelemetryUpdate.MotorTorque -> mapOf("kind" to "motor_torque", "torque" to update.torqueNm)
        is TelemetryUpdate.ChargingStats ->
            mapOf("kind" to "charging_stats", "kw_rate" to update.kwRate, "ac_or_dc" to update.acOrDc)
        is TelemetryUpdate.FuelLevel -> mapOf("kind" to "fuel_level", "percent" to update.percent)
        is TelemetryUpdate.ThrottlePosition -> mapOf("kind" to "throttle_position", "percent" to update.percent)
        is TelemetryUpdate.EngineLoad -> mapOf("kind" to "engine_load", "percent" to update.percent)
        is TelemetryUpdate.CoolantTemp -> mapOf("kind" to "coolant_temp", "celsius" to update.celsius)
        is TelemetryUpdate.IntakeAirTemp -> mapOf("kind" to "intake_air_temp", "celsius" to update.celsius)
        is TelemetryUpdate.AmbientAirTemp -> mapOf("kind" to "ambient_air_temp", "celsius" to update.celsius)
        is TelemetryUpdate.Maf -> mapOf("kind" to "maf", "grams_per_sec" to update.gramsPerSec)
        is TelemetryUpdate.ManifoldPressure -> mapOf("kind" to "manifold_pressure", "kpa" to update.kPa)
        is TelemetryUpdate.OilTemp -> mapOf("kind" to "oil_temp", "celsius" to update.celsius)
        is TelemetryUpdate.TimingAdvance -> mapOf("kind" to "timing_advance", "degrees" to update.degrees)
        is TelemetryUpdate.BarometricPressure -> mapOf("kind" to "barometric_pressure", "kpa" to update.kPa)
        is TelemetryUpdate.VehicleRange -> mapOf("kind" to "vehicle_range", "km" to update.km)
        is TelemetryUpdate.CommunityMetric ->
            mapOf("kind" to "community_metric", "metric" to metricFixtureName(update.metric), "value" to update.value)
        is TelemetryUpdate.GenericPid -> mapOf("kind" to "unexpected")
        is TelemetryUpdate.HvacPower -> mapOf("kind" to "unexpected")
        is TelemetryUpdate.BatteryTemp -> mapOf("kind" to "unexpected")
    }

    private fun metricFixtureName(metric: TelemetryMetric): String = when (metric) {
        TelemetryMetric.FRONT_LEFT_WHEEL_SPEED -> "front_left_wheel_speed"
        TelemetryMetric.FRONT_RIGHT_WHEEL_SPEED -> "front_right_wheel_speed"
        TelemetryMetric.REAR_LEFT_WHEEL_SPEED -> "rear_left_wheel_speed"
        TelemetryMetric.REAR_RIGHT_WHEEL_SPEED -> "rear_right_wheel_speed"
        TelemetryMetric.LONGITUDINAL_ACCELERATION -> "longitudinal_acceleration"
        TelemetryMetric.LATERAL_ACCELERATION -> "lateral_acceleration"
        TelemetryMetric.YAW_RATE -> "yaw_rate"
        TelemetryMetric.STEERING_ANGLE -> "steering_angle"
        TelemetryMetric.BRAKE_CYLINDER_PRESSURE -> "brake_cylinder_pressure"
        TelemetryMetric.VACUUM_BRAKE_PRESSURE -> "vacuum_brake_pressure"
        TelemetryMetric.AUX_12V_HIGH_DEFINITION -> "aux_12v_high_definition"
        TelemetryMetric.CONVERTER_REQUESTED_VOLTAGE -> "converter_requested_voltage"
        TelemetryMetric.SERVICE_DISTANCE -> "service_distance"
        TelemetryMetric.DRIVE_UNIT_TEMP -> "drive_unit_temp"
        TelemetryMetric.MOTOR_TEMP -> "motor_temp"
        else -> metric.name
    }

    private fun expectedValue(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonObject -> element.mapValues { expectedValue(it.value) }
        is JsonArray -> element.map { expectedValue(it) }
        else -> {
            val primitive = element.jsonPrimitive
            when {
                primitive.isString -> primitive.content
                primitive.content == "true" || primitive.content == "false" -> primitive.boolean
                else -> primitive.double
            }
        }
    }

    private fun assertValueClose(label: String, expected: Any?, actual: Any?) {
        when (expected) {
            null -> assertEquals(label, null, actual)
            is Map<*, *> -> {
                val map = actual as? Map<*, *> ?: error("$label: $actual is not an object")
                assertEquals(label, expected.size, map.size)
                for ((key, value) in expected) assertValueClose("$label.$key", value, map[key])
            }
            is List<*> -> {
                val list = actual as? List<*> ?: error("$label: $actual is not a list")
                assertEquals(label, expected.size, list.size)
                expected.zip(list).forEachIndexed { index, (e, a) -> assertValueClose("$label[$index]", e, a) }
            }
            is Double -> {
                val value = (actual as? Number)?.toDouble() ?: error("$label: $actual is not a number")
                assertTrue("$label: $value != $expected", kotlin.math.abs(value - expected) <= 1e-9 * maxOf(1.0, kotlin.math.abs(expected)))
            }
            else -> assertEquals(label, expected, actual)
        }
    }

    private fun profileByName(name: String): VehicleProfile = when (name) {
        "generic_obd2" -> GenericObd2Profile()
        "mercedes_eqa250" -> MercedesEqa250Profile()
        "mercedes_eqa_obdb" -> MercedesEqaObdbProfile()
        "volkswagen_meb" -> VolkswagenMebProfile()
        "hyundai_kia_egmp" -> HyundaiKiaEgmpProfile()
        "nissan_leaf_ze1" -> NissanLeafZe1Profile()
        else -> error("unknown profile $name")
    }

    @Test
    fun dtcFixture() {
        val root = fixture("dtc.json")
        for (case in root.getValue("parse_response").jsonArray.map { it.jsonObject }) {
            val service = case.getValue("service_byte").jsonPrimitive.int
            assertEquals(
                case.name(),
                case.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                DtcDecoding.parseResponse(case.str("hex"), service),
            )
        }
        for (case in root.getValue("buckets_valid").jsonArray.map { it.jsonObject }) {
            val service = case.getValue("service_byte").jsonPrimitive.int
            assertEquals(
                case.name(),
                case.getValue("expected").jsonPrimitive.boolean,
                DtcDecoding.bucketsValid(case.str("hex"), service),
            )
        }
        for (case in root.getValue("failure_responses").jsonArray.map { it.jsonObject }) {
            assertEquals(
                case.name(),
                case.getValue("expected").jsonPrimitive.boolean,
                DtcDecoding.isFailureResponse(case.str("raw")),
            )
        }
        for (case in root.getValue("uds_codes").jsonArray.map { it.jsonObject }) {
            val actual = UdsDiagnostics.codes(case.str("payload"))?.map {
                mapOf("sae_code" to it.saeCode, "failure_type" to it.failureType.toDouble(), "status" to it.status.toDouble())
            }
            assertValueClose(case.name(), expectedValue(case.getValue("expected")), actual)
        }
        for (case in root.getValue("uds_negative_response").jsonArray.map { it.jsonObject }) {
            val expected = case.getValue("expected").let { if (it is JsonNull) null else it.jsonPrimitive.int }
            assertEquals(case.name(), expected, UdsDiagnostics.negativeResponseCode(case.str("payload")))
        }
        for (case in root.getValue("uds_sae_code").jsonArray.map { it.jsonObject }) {
            assertEquals(
                case.name(),
                case.str("expected"),
                UdsDiagnostics.saeCode(case.getValue("first").jsonPrimitive.int, case.getValue("second").jsonPrimitive.int),
            )
        }
        for (case in root.getValue("uds_failure_type").jsonArray.map { it.jsonObject }) {
            assertEquals(
                case.name(),
                case.str("expected"),
                UdsDiagnostics.failureTypeDescription(case.getValue("failure_type").jsonPrimitive.int),
            )
        }
        for (case in root.getValue("uds_status").jsonArray.map { it.jsonObject }) {
            assertEquals(
                case.name(),
                case.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                UdsDiagnostics.statusDescriptions(case.getValue("status").jsonPrimitive.int),
            )
        }
    }

    @Test
    fun chargingHistoryFixture() {
        val root = fixture("history_summaries.json")
        for (case in root.getValue("charging_history").jsonArray.map { it.jsonObject }) {
            val since = case.getValue("since_ms").jsonPrimitive.long
            val price = case.getValue("price_per_kwh").jsonPrimitive.double
            val sessions = case.getValue("sessions").jsonArray.map { element ->
                val session = element.jsonObject
                val startMs = session.getValue("start_ms").jsonPrimitive.long
                val end = session.getValue("end_ms")
                ChargingSessionRecord(
                    startTime = Instant.ofEpochMilli(startMs),
                    endTime = if (end is JsonNull) null else Instant.ofEpochMilli(end.jsonPrimitive.long),
                    totalKWhDelivered = session.getValue("total_kwh_delivered").jsonPrimitive.double,
                    isDC = session.getValue("is_dc_charging").jsonPrimitive.boolean,
                )
            }
            val insights = ChargingHistoryInsights.summarize(sessions, Instant.ofEpochMilli(since), price)
            val actual = mapOf(
                "session_count" to insights.sessionCount.toDouble(),
                "energy_kwh" to insights.energyKWh,
                "cost" to insights.cost,
                "has_cost" to insights.hasCost,
                "dc_sessions" to insights.dcSessions.toDouble(),
                "ac_sessions" to insights.acSessions.toDouble(),
                "average_power_kw" to insights.averagePowerKW,
            )
            assertValueClose(case.name(), expectedValue(case.getValue("expected")), actual)
        }
    }

    @Test
    fun vehicleProfilesFixture() {
        for (case in cases("vehicle_profiles.json")) {
            val name = case.name()
            val profile = profileByName(case.str("profile"))
            val expected = case.getValue("expected").jsonArray.map { expectedValue(it) }
            val actual = profile.parseResponses(case.str("command"), case.str("raw_response")).map { updateMap(it) }
            assertEquals("$name: count", expected.size, actual.size)
            for ((index, pair) in expected.zip(actual).withIndex()) {
                assertValueClose("$name[$index]", pair.first, pair.second)
            }
        }
    }

    @Test
    fun vehicleProfileMetadataMatchesNativeBaselineFixture() {
        val cases = cases("vehicle_profile_metadata.json")
        val metricByName = TelemetryMetric.entries.associateBy { it.name.replace("_", "").lowercase() }
        assertEquals(6, cases.size)
        for (case in cases) {
            val name = case.str("profile")
            val kind = VehicleProfileKind.valueOf(name.uppercase())
            val profile = profileByName(name)
            val config = BuiltInProfileConfiguration.get(kind)
            val initialization = case.getValue("initialization_commands").jsonArray.map { it.jsonPrimitive.content }
            val polling = case.getValue("polling_commands").jsonArray.map { it.jsonPrimitive.content }
            val metricNames = case.getValue("supported_metrics").jsonArray.map { it.jsonPrimitive.content }
            val expectedMetrics = metricNames.mapNotNull { metricByName[it.lowercase()] }
            assertEquals("$name unknown expected metric", metricNames.size, expectedMetrics.size)
            assertEquals("$name initialization", initialization, profile.initializationCommands)
            assertEquals("$name polling", polling, profile.pollingCommands)
            assertEquals("$name metrics", expectedMetrics.toSet(), profile.supportedMetrics)
            assertEquals("$name dropped metric", metricNames.size, profile.supportedMetrics.size)
            assertEquals("$name Rust metric baseline", metricNames, config.supportedMetrics)
            assertEquals("$name usable capacity", case.dbl("battery_usable_capacity_kwh"), profile.batteryUsableCapacityKWh, 0.0)
            assertEquals("$name gross capacity", case.optionalDbl("battery_gross_capacity_kwh"), config.batteryGrossCapacityKwh)
            assertEquals("$name range", case.optionalDbl("estimated_full_range_km"), profile.estimatedFullRangeKm)
            assertEquals("$name retention", case.getValue("retain_unverified_polling_commands").jsonPrimitive.boolean, profile.retainUnverifiedPollingCommands)
            val modules = case.getValue("diagnostic_modules").jsonArray.map { it.jsonObject }
            assertEquals("$name modules", modules.size, profile.diagnosticModules.size)
            assertEquals("$name Rust modules", modules.size, config.diagnosticModules.size)
            for ((expected, actual) in modules.zip(profile.diagnosticModules)) {
                assertEquals(expected.str("name"), actual.name)
                assertEquals(expected.str("request_header"), actual.requestHeader)
                assertEquals(expected.str("response_header"), actual.responseHeader)
            }
        }
    }

    @Test
    fun chargingSessionRules() {
        val root = fixture("charging_session.json")
        for (case in root.getValue("active").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.isActivelyCharging(
                isCharging = case.getValue("is_charging").jsonPrimitive.boolean,
                hasFreshSpeed = case.getValue("has_fresh_speed").jsonPrimitive.boolean,
                speedKmH = case.dbl("speed_kmh"),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("confirmation").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.confirmationReady(
                isDemo = case.getValue("is_demo").jsonPrimitive.boolean,
                firstSeenMillis = case.getValue("first_seen_ms").jsonPrimitive.long,
                nowMillis = case.getValue("now_ms").jsonPrimitive.long,
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("energy_increment").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.energyIncrementKWh(
                powerKW = case.dbl("power_kw"),
                intervalSeconds = case.dbl("interval_seconds"),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.double, actual, 1e-9)
        }
        for (case in root.getValue("curve_sample").jsonArray.map { it.jsonObject }) {
            val lastAt = case.get("last_at_ms")?.takeIf { it !is JsonNull }?.jsonPrimitive?.long
            val actual = ChargingSessionMath.curveSampleDue(
                lastSocPct = case.optionalDbl("last_soc_pct"),
                lastAtMillis = lastAt,
                socPct = case.dbl("soc_pct"),
                nowMillis = case.getValue("now_ms").jsonPrimitive.long,
                minIntervalSeconds = case.dbl("min_interval_seconds"),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("trivial").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.isTrivial(
                durationSeconds = case.dbl("duration_seconds"),
                energyKWh = case.dbl("energy_kwh"),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("battery_temp").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.batteryTempPlausible(
                case.optionalDbl("value") ?: Double.NaN,
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("range").jsonArray.map { it.jsonObject }) {
            val actual = ChargingSessionMath.rangePlausible(case.optionalDbl("value"))
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        assertEquals(720, ChargingSessionMath.maxCurveSamples)
    }

    @Test
    fun tripSessionRules() {
        val root = fixture("trip_session.json")
        for (case in root.getValue("auto_start").jsonArray.map { it.jsonObject }) {
            val actual = TripMath.shouldAutoStart(
                hasFreshSpeed = case.getValue("has_fresh_speed").jsonPrimitive.boolean,
                speedKmH = case.dbl("speed_kmh"),
                hasPowerData = case.getValue("has_power_data").jsonPrimitive.boolean,
                requiresPowerForAutoStart = case.getValue("requires_power_for_auto_start").jsonPrimitive.boolean,
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("stationary").jsonArray.map { it.jsonObject }) {
            val actual = TripMath.isStationary(
                isCharging = case.getValue("is_charging").jsonPrimitive.boolean,
                hasFreshSpeed = case.getValue("has_fresh_speed").jsonPrimitive.boolean,
                speedKmH = case.dbl("speed_kmh"),
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.boolean, actual)
        }
        for (case in root.getValue("countdown").jsonArray.map { it.jsonObject }) {
            val actual = TripMath.stationarySecondsRemaining(
                delaySeconds = case.getValue("delay_seconds").jsonPrimitive.long,
                elapsedSeconds = case.getValue("elapsed_seconds").jsonPrimitive.long,
            )
            assertEquals("app: ${case.name()}", case.getValue("expected").jsonPrimitive.long, actual)
        }
    }
}
