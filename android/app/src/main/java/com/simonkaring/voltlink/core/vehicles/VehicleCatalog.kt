package com.simonkaring.voltlink.core.vehicles

import android.content.Context
import java.time.LocalDate
import java.util.Locale
import uniffi.voltlink_core.CatalogPowertrain
import uniffi.voltlink_core.CatalogTelemetrySupport
import uniffi.voltlink_core.VehicleCatalogModel as BoundVehicleCatalogModel
import uniffi.voltlink_core.vehicleCatalogDefaultModel
import uniffi.voltlink_core.vehicleCatalogEqaObdbModel
import uniffi.voltlink_core.vehicleCatalogFamilyYears
import uniffi.voltlink_core.vehicleCatalogGenericEvModel
import uniffi.voltlink_core.vehicleCatalogMatchesQuery
import uniffi.voltlink_core.vehicleCatalogModelFamilies
import uniffi.voltlink_core.vehicleCatalogModelYears
import uniffi.voltlink_core.vehicleCatalogParse
import uniffi.voltlink_core.vehicleCatalogProfileAlternatives
import uniffi.voltlink_core.vehicleCatalogProfileOptions

/** Drivetrain of a catalog row; the raw values are the dataset's labels. */
enum class Powertrain(val label: String) {
    EV("Electric (BEV)"),
    PHEV("Plug-in Hybrid (PHEV)"),
    ICE("Gasoline / Diesel (ICE)"),
    ;

    companion object {
        fun from(raw: String?): Powertrain? = entries.firstOrNull { it.label == raw }
    }
}

/** Describes the best telemetry path the dataset claims for a row. */
enum class TelemetrySupport(val label: String) {
    VERIFIED("Verified live telemetry"),
    COMMUNITY("Community live telemetry"),
    GENERIC("Generic OBD telemetry"),
    ;

    companion object {
        fun from(raw: String?): TelemetrySupport =
            when (raw?.lowercase(Locale.US)) {
                "verified" -> VERIFIED
                "community" -> COMMUNITY
                else -> GENERIC
            }
    }
}

/**
 * One row of the catalog. Static specifications are always shown; live values still depend
 * on the car and on the profile the app actually runs — [profileId] is the Android profile
 * the row maps to, which falls back to a generic decoder for brands without one.
 */
data class VehicleModelEntry(
    val id: String,
    val brandName: String,
    val modelName: String,
    val years: String,
    val powertrain: Powertrain,
    val batteryCapacityKWh: Double,
    val profileId: VehicleProfileId,
    val telemetrySupport: TelemetrySupport = TelemetrySupport.GENERIC,
    val estimatedRangeKm: Double? = null,
    val notes: String? = null,
    val modelFamilyId: String? = null,
    val modelFamilyName: String? = null,
    val variantDisplayName: String? = null,
) {
    val fullName: String get() = "$brandName $modelName"

    val resolvedVariantDisplayName: String get() = variantDisplayName ?: modelName

    /** True when this app has a dedicated decoder for the row instead of the generic fallback. */
    val hasDedicatedProfile: Boolean
        get() = profileId != VehicleProfileId.GENERIC_EV && profileId != VehicleProfileId.GENERIC_OBD2

    /**
     * Expand the catalog's year labels, preserving gaps such as "2023, 2025".
     * Open-ended entries include the next model year; closed ranges stay exact.
     */
    fun modelYears(through: Int = VehicleCatalog.latestModelYear): List<Int> =
        vehicleCatalogModelYears(years, through)

    /**
     * Matches a free-text query against the fields the picker advertises: brand, model family,
     * model, variant name and model year. Year labels are ranges ("2020-2023", "2019+"), so a
     * bare year is matched through the expanded year list rather than as a substring.
     */
    fun matchesCatalogQuery(query: String): Boolean =
        vehicleCatalogMatchesQuery(toBoundModel(), query, VehicleCatalog.latestModelYear)
}

data class VehicleModelFamily(
    val id: String,
    val name: String,
    val variants: List<VehicleModelEntry>,
) {
    val modelYears: List<Int>
        get() = vehicleCatalogFamilyYears(variants.map { it.years }, VehicleCatalog.latestModelYear)

    fun variantsFor(year: Int): List<VehicleModelEntry> = variants.filter { year in it.modelYears() }
}

data class VehicleBrand(
    val id: String,
    val name: String,
    val models: List<VehicleModelEntry>,
) {
    val modelFamilies: List<VehicleModelFamily> get() = VehicleCatalog.modelFamilies(models)
}

/**
 * The OpenEV / Iternio derived model list shown by the vehicle picker.
 *
 * The JSON ships as an asset and is parsed once through the shared Rust core; [parse] is pure
 * so the JVM tests can run it against the real asset file without an Android runtime.
 */
object VehicleCatalog {
    const val assetName = "vehicle_catalog.json"
    const val dataSource = "OpenEV Data Dataset & Iternio EV-OBD-PIDs"

    val latestModelYear: Int get() = LocalDate.now().year + 1

    val defaultModel: VehicleModelEntry = vehicleCatalogDefaultModel().toEntryModel()

    val eqaOBDbModel: VehicleModelEntry = vehicleCatalogEqaObdbModel().toEntryModel()

    val genericEVModel: VehicleModelEntry = vehicleCatalogGenericEvModel().toEntryModel()

    /** All models of the checked-in dataset, with the hand-maintained EQA rows merged in. */
    val brands: List<VehicleBrand> by lazy { load(null) }

    val allModels: List<VehicleModelEntry> get() = brands.flatMap { it.models }

    fun load(context: Context?): List<VehicleBrand> {
        val text = context?.let { ctx ->
            runCatching { ctx.assets.open(assetName).bufferedReader().use { it.readText() } }.getOrNull()
        }
        return parse(text ?: "")
    }

    fun modelFor(id: String?, models: List<VehicleModelEntry> = allModels): VehicleModelEntry? =
        id?.let { wanted -> models.firstOrNull { it.id == wanted } }

    /** Parses the catalog JSON. A blank or malformed document yields the minimal fallback. */
    fun parse(jsonText: String): List<VehicleBrand> =
        vehicleCatalogParse(jsonText).map { brand ->
            VehicleBrand(brand.id, brand.name, brand.models.map { it.toEntryModel() })
        }

    /**
     * The catalog rows that offer a decoder for the same car as [selectedModelId], one row per
     * distinct profile. Rows are grouped by `modelFamilyId`, so the EQA's verified and OBDb
     * entries come back together while a car with a single decoder returns nothing extra.
     * Without a picked row the anchor is whichever row already carries [currentProfileId].
     */
    fun profileOptions(
        models: List<VehicleModelEntry>,
        selectedModelId: String?,
        currentProfileId: VehicleProfileId,
    ): List<VehicleModelEntry> =
        vehicleCatalogProfileOptions(
            models.map { it.toBoundModel() },
            selectedModelId,
            profileKey(currentProfileId),
        ).map { it.toEntryModel() }

    /**
     * ABRP tables that decode cars the catalog binds to a compiled-in profile, so they have no
     * catalog row of their own. Settings offers them next to the car's row for comparison.
     */
    fun profileAlternatives(profileId: VehicleProfileId): List<VehicleProfileId> =
        vehicleCatalogProfileAlternatives(profileKey(profileId)).map { resolveProfile(it) }

    /** Groups variants that share an explicit family, or identical display metadata for legacy rows. */
    fun modelFamilies(models: List<VehicleModelEntry>): List<VehicleModelFamily> =
        vehicleCatalogModelFamilies(models.map { it.toBoundModel() }).map { family ->
            VehicleModelFamily(family.id, family.name, family.variants.map { it.toEntryModel() })
        }

    /**
     * Maps a catalog profile identifier onto the profile this app can actually run.
     *
     * Canonical keys match the iOS `VehicleProfileID` raw values; the dataset's ABRP file names
     * are still accepted so callers can pass either form.
     */
    fun profileFor(rawProfileId: String?): VehicleProfileId = resolveProfile(rawProfileId)
}

private fun canonicalProfileKey(raw: String?): String =
    when (raw) {
        "hkmc_Ioniq5" -> "hyundaiKiaEGMP"
        "volkswagen_MEB" -> "volkswagenMEB"
        "nissanLeafZE1" -> "nissan_leaf"
        else -> raw.orEmpty()
    }

private fun resolveProfile(rawProfileId: String?): VehicleProfileId =
    when (canonicalProfileKey(rawProfileId)) {
        "mercedesEQA250" -> VehicleProfileId.MERCEDES_EQ_A250
        "mercedesEQAOBDb" -> VehicleProfileId.MERCEDES_EQ_A_OBDb
        "hyundaiKiaEGMP" -> VehicleProfileId.HYUNDAI_KIA_EGMP
        "hkmc_Ioniq5_abrp" -> VehicleProfileId.HYUNDAI_KIA_EGMP_ABRP
        "hkmc_hkmc2019" -> VehicleProfileId.HYUNDAI_KIA_2019
        "hkmc_hkmc2017" -> VehicleProfileId.HYUNDAI_KIA_2017
        "volkswagenMEB" -> VehicleProfileId.VOLKSWAGEN_MEB
        "volkswagen_MEB_abrp" -> VehicleProfileId.VOLKSWAGEN_MEB_ABRP
        "volkswagen_eGolf" -> VehicleProfileId.VOLKSWAGEN_E_GOLF
        "volkswagen_eUP" -> VehicleProfileId.VOLKSWAGEN_E_UP
        "ford_MachE" -> VehicleProfileId.FORD_MACH_E
        "Mini_MiniCooperSE" -> VehicleProfileId.MINI_COOPER_SE
        "renault_zoe2" -> VehicleProfileId.RENAULT_ZOE_ZE50
        "renault_zoe" -> VehicleProfileId.RENAULT_ZOE_ZE40
        "mg_mgzsev" -> VehicleProfileId.MG_ZS_EV
        "jaguar_ipace2021" -> VehicleProfileId.JAGUAR_I_PACE
        "jaguar_ipace2019" -> VehicleProfileId.JAGUAR_I_PACE_2019
        "gmc_bolt19" -> VehicleProfileId.CHEVROLET_BOLT
        "gmc_bolt17" -> VehicleProfileId.CHEVROLET_BOLT_2017
        "honda_eny1" -> VehicleProfileId.HONDA_E_NY1
        "nissan_leaf" -> VehicleProfileId.NISSAN_LEAF_ZE1
        "aiways_u5" -> VehicleProfileId.AIWAYS_U5
        "byd_atto3" -> VehicleProfileId.BYD_ATTO3
        "bmw_i3" -> VehicleProfileId.BMW_I3
        "deepal_s05" -> VehicleProfileId.DEEPAL_S05
        "genericOBD2" -> VehicleProfileId.GENERIC_OBD2
        else -> VehicleProfileId.GENERIC_EV
    }

private fun profileKey(profileId: VehicleProfileId): String =
    when (profileId) {
        VehicleProfileId.MERCEDES_EQ_A250 -> "mercedesEQA250"
        VehicleProfileId.MERCEDES_EQ_A_OBDb -> "mercedesEQAOBDb"
        VehicleProfileId.HYUNDAI_KIA_EGMP -> "hyundaiKiaEGMP"
        VehicleProfileId.HYUNDAI_KIA_EGMP_ABRP -> "hkmc_Ioniq5_abrp"
        VehicleProfileId.HYUNDAI_KIA_2019 -> "hkmc_hkmc2019"
        VehicleProfileId.HYUNDAI_KIA_2017 -> "hkmc_hkmc2017"
        VehicleProfileId.VOLKSWAGEN_MEB -> "volkswagenMEB"
        VehicleProfileId.VOLKSWAGEN_MEB_ABRP -> "volkswagen_MEB_abrp"
        VehicleProfileId.VOLKSWAGEN_E_GOLF -> "volkswagen_eGolf"
        VehicleProfileId.VOLKSWAGEN_E_UP -> "volkswagen_eUP"
        VehicleProfileId.FORD_MACH_E -> "ford_MachE"
        VehicleProfileId.MINI_COOPER_SE -> "Mini_MiniCooperSE"
        VehicleProfileId.RENAULT_ZOE_ZE50 -> "renault_zoe2"
        VehicleProfileId.RENAULT_ZOE_ZE40 -> "renault_zoe"
        VehicleProfileId.MG_ZS_EV -> "mg_mgzsev"
        VehicleProfileId.JAGUAR_I_PACE -> "jaguar_ipace2021"
        VehicleProfileId.JAGUAR_I_PACE_2019 -> "jaguar_ipace2019"
        VehicleProfileId.CHEVROLET_BOLT -> "gmc_bolt19"
        VehicleProfileId.CHEVROLET_BOLT_2017 -> "gmc_bolt17"
        VehicleProfileId.HONDA_E_NY1 -> "honda_eny1"
        VehicleProfileId.NISSAN_LEAF_ZE1 -> "nissan_leaf"
        VehicleProfileId.AIWAYS_U5 -> "aiways_u5"
        VehicleProfileId.BYD_ATTO3 -> "byd_atto3"
        VehicleProfileId.BMW_I3 -> "bmw_i3"
        VehicleProfileId.DEEPAL_S05 -> "deepal_s05"
        VehicleProfileId.GENERIC_OBD2 -> "genericOBD2"
        VehicleProfileId.GENERIC_EV -> "genericEV"
    }

private fun VehicleModelEntry.toBoundModel(): BoundVehicleCatalogModel =
    BoundVehicleCatalogModel(
        id = id,
        brandName = brandName,
        modelName = modelName,
        years = years,
        powertrain = when (powertrain) {
            Powertrain.EV -> CatalogPowertrain.EV
            Powertrain.PHEV -> CatalogPowertrain.PHEV
            Powertrain.ICE -> CatalogPowertrain.ICE
        },
        batteryCapacityKwh = batteryCapacityKWh,
        profileId = profileKey(profileId),
        telemetrySupport = when (telemetrySupport) {
            TelemetrySupport.VERIFIED -> CatalogTelemetrySupport.VERIFIED
            TelemetrySupport.COMMUNITY -> CatalogTelemetrySupport.COMMUNITY
            TelemetrySupport.GENERIC -> CatalogTelemetrySupport.GENERIC
        },
        estimatedRangeKm = estimatedRangeKm,
        notes = notes,
        modelFamilyId = modelFamilyId,
        modelFamilyName = modelFamilyName,
        variantDisplayName = variantDisplayName,
    )

private fun BoundVehicleCatalogModel.toEntryModel(): VehicleModelEntry =
    VehicleModelEntry(
        id = id,
        brandName = brandName,
        modelName = modelName,
        years = years,
        powertrain = when (powertrain) {
            CatalogPowertrain.EV -> Powertrain.EV
            CatalogPowertrain.PHEV -> Powertrain.PHEV
            CatalogPowertrain.ICE -> Powertrain.ICE
        },
        batteryCapacityKWh = batteryCapacityKwh,
        profileId = resolveProfile(profileId),
        telemetrySupport = when (telemetrySupport) {
            CatalogTelemetrySupport.VERIFIED -> TelemetrySupport.VERIFIED
            CatalogTelemetrySupport.COMMUNITY -> TelemetrySupport.COMMUNITY
            CatalogTelemetrySupport.GENERIC -> TelemetrySupport.GENERIC
        },
        estimatedRangeKm = estimatedRangeKm,
        notes = notes,
        modelFamilyId = modelFamilyId,
        modelFamilyName = modelFamilyName,
        variantDisplayName = variantDisplayName,
    )
