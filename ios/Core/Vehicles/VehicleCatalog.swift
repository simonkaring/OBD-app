import Foundation

public enum PowertrainType: String, Codable, CaseIterable, Identifiable, Sendable {
    case ev = "Electric (BEV)"
    case phev = "Plug-in Hybrid (PHEV)"
    case ice = "Gasoline / Diesel (ICE)"

    public var id: String { rawValue }

    public var badgeIcon: String {
        switch self {
        case .ev: return "bolt.car.fill"
        case .phev: return "bolt.horizontal.fill"
        case .ice: return "fuelpump.fill"
        }
    }
}

/// Describes the best telemetry path available for a catalog vehicle. Static
/// specifications are always available; live values still depend on the car.
public enum LiveTelemetrySupport: String, Codable, Sendable {
    case verified
    case community
    case generic

    public var displayName: String {
        switch self {
        case .verified: return "Verified live telemetry"
        case .community: return "Community live telemetry"
        case .generic: return "Generic OBD telemetry"
        }
    }
}

public struct VehicleModelEntry: Identifiable, Hashable, Codable, Sendable {
    public let id: String
    public let brandName: String
    public let modelName: String
    public let years: String
    public let powertrain: PowertrainType
    public let batteryCapacityKWh: Double
    public let profileID: VehicleProfileID
    public let telemetrySupport: LiveTelemetrySupport
    public let estimatedRangeKm: Double?
    public let notes: String?
    public let modelFamilyID: String?
    public let modelFamilyName: String?
    public let variantDisplayName: String?

    public init(
        id: String,
        brandName: String,
        modelName: String,
        years: String,
        powertrain: PowertrainType,
        batteryCapacityKWh: Double,
        profileID: VehicleProfileID,
        telemetrySupport: LiveTelemetrySupport = .generic,
        estimatedRangeKm: Double? = nil,
        notes: String? = nil,
        modelFamilyID: String? = nil,
        modelFamilyName: String? = nil,
        variantDisplayName: String? = nil
    ) {
        self.id = id
        self.brandName = brandName
        self.modelName = modelName
        self.years = years
        self.powertrain = powertrain
        self.batteryCapacityKWh = batteryCapacityKWh
        self.profileID = profileID
        self.telemetrySupport = telemetrySupport
        self.estimatedRangeKm = estimatedRangeKm
        self.notes = notes
        self.modelFamilyID = modelFamilyID
        self.modelFamilyName = modelFamilyName
        self.variantDisplayName = variantDisplayName
    }

    public var fullName: String {
        "\(brandName) \(modelName)"
    }

    public var resolvedVariantDisplayName: String {
        variantDisplayName ?? modelName
    }

    /// Expand the catalog's year labels, preserving gaps such as "2023, 2025".
    /// Open-ended entries include the next model year; closed ranges stay exact.
    public func modelYears(through latestYear: Int = VehicleCatalog.latestModelYear) -> [Int] {
        RustCore.catalogModelYears(years: years, latestYear: latestYear)
    }

    /// Matches a free-text query against brand, family, model, variant name and model year.
    public func matchesCatalogQuery(_ query: String) -> Bool {
        RustCore.catalogMatchesQuery(
            model: rustModel,
            query: query,
            latestYear: VehicleCatalog.latestModelYear)
    }
}

public struct VehicleModelFamily: Identifiable, Hashable, Sendable {
    public let id: String
    public let name: String
    public let variants: [VehicleModelEntry]

    public var modelYears: [Int] {
        RustCore.catalogFamilyYears(
            years: variants.map(\.years),
            latestYear: VehicleCatalog.latestModelYear)
    }

    public func variants(forModelYear year: Int) -> [VehicleModelEntry] {
        variants.filter { $0.modelYears().contains(year) }
    }
}

public struct VehicleBrand: Identifiable, Hashable, Codable, Sendable {
    public let id: String
    public let name: String
    public let iconSymbol: String
    public let models: [VehicleModelEntry]

    /// Asset image name corresponding to CarBrands in Assets.xcassets
    public var assetImageName: String {
        "CarBrands/\(id.replacingOccurrences(of: "_", with: "-"))"
    }

    public var modelFamilies: [VehicleModelFamily] {
        VehicleCatalog.modelFamilies(for: models)
    }
}

public struct VehicleCatalog {
    public static let dataSource = "OpenEV Data Dataset & Iternio EV-OBD-PIDs"

    public static var latestModelYear: Int {
        Calendar.current.component(.year, from: .now) + 1
    }

    public static let brands: [VehicleBrand] = loadCatalogFromData()

    public static var allModels: [VehicleModelEntry] {
        brands.flatMap { $0.models }
    }

    /// The row the app starts with when nothing is saved: the EQA OBDb community signal set.
    public static var defaultSelection: VehicleModelEntry { eqaOBDbModel }

    /// Catalog rows that offer a decoder for the same car as `selectedModelID`, one row per
    /// distinct profile, so Settings can compare them. Rows are grouped by `modelFamilyID`.
    /// Rows bound to a generic fallback are only kept when the family has
    /// no dedicated decoder: their variant labels describe other cars, not a decoder for this
    /// one. Without a picked row the anchor is the row for `currentProfileID`.
    public static func profileOptions(
        selectedModelID: String?,
        currentProfileID: VehicleProfileID
    ) -> [VehicleModelEntry] {
        RustCore.catalogProfileOptions(
            models: allModels.map(\.rustModel),
            selectedModelID: selectedModelID,
            currentProfileID: currentProfileID.rawValue
        ).map(VehicleModelEntry.init(rust:))
    }

    /// ABRP tables that decode cars the catalog binds to a compiled-in profile, so they have no
    /// catalog row of their own. Settings offers them next to the car's row for comparison.
    public static func profileAlternatives(for profileID: VehicleProfileID) -> [VehicleProfileID] {
        RustCore.catalogProfileAlternatives(profileID: profileID.rawValue)
            .compactMap(VehicleProfileID.init(rawValue:))
    }

    public static func modelFamilies(for models: [VehicleModelEntry]) -> [VehicleModelFamily] {
        RustCore.catalogModelFamilies(models: models.map(\.rustModel)).map { family in
            VehicleModelFamily(
                id: family.id,
                name: family.name,
                variants: family.variants.map(VehicleModelEntry.init(rust:))
            )
        }
    }

    public static let defaultModel = VehicleModelEntry(rust: RustCore.catalogDefaultModel())
    public static let eqaOBDbModel = VehicleModelEntry(rust: RustCore.catalogEqaObdbModel())
    public static let genericEVModel = VehicleModelEntry(rust: RustCore.catalogGenericEvModel())

    private static func loadCatalogFromData() -> [VehicleBrand] {
        #if SWIFT_PACKAGE
        let bundle = Bundle.module
        #else
        let bundle = Bundle.main
        #endif
        let text: String
        if let url = bundle.url(forResource: "vehicle_catalog", withExtension: "json")
            ?? bundle.url(forResource: "vehicle_catalog", withExtension: "json", subdirectory: "Seed"),
            let data = try? Data(contentsOf: url),
            let contents = String(data: data, encoding: .utf8)
        {
            text = contents
        } else {
            text = ""
        }
        return RustCore.catalogParse(text).map { brand in
            VehicleBrand(
                id: brand.id,
                name: brand.name,
                iconSymbol: brand.iconSymbol,
                // The shared catalog still includes Android's raw EQA capture profile.
                models: brand.models.filter { $0.id != defaultModel.id }.map(VehicleModelEntry.init(rust:))
            )
        }
    }
}

extension VehicleModelEntry {
    fileprivate init(rust value: VehicleCatalogModel) {
        self.init(
            id: value.id,
            brandName: value.brandName,
            modelName: value.modelName,
            years: value.years,
            powertrain: PowertrainType(rust: value.powertrain),
            batteryCapacityKWh: value.batteryCapacityKwh,
            profileID: VehicleProfileID(rawValue: value.profileId) ?? .genericEV,
            telemetrySupport: LiveTelemetrySupport(rust: value.telemetrySupport),
            estimatedRangeKm: value.estimatedRangeKm,
            notes: value.notes,
            modelFamilyID: value.modelFamilyId,
            modelFamilyName: value.modelFamilyName,
            variantDisplayName: value.variantDisplayName
        )
    }

    fileprivate var rustModel: VehicleCatalogModel {
        VehicleCatalogModel(
            id: id,
            brandName: brandName,
            modelName: modelName,
            years: years,
            powertrain: powertrain.rustValue,
            batteryCapacityKwh: batteryCapacityKWh,
            profileId: profileID.rawValue,
            telemetrySupport: telemetrySupport.rustValue,
            estimatedRangeKm: estimatedRangeKm,
            notes: notes,
            modelFamilyId: modelFamilyID,
            modelFamilyName: modelFamilyName,
            variantDisplayName: variantDisplayName
        )
    }
}

extension PowertrainType {
    fileprivate init(rust value: CatalogPowertrain) {
        switch value {
        case .ev: self = .ev
        case .phev: self = .phev
        case .ice: self = .ice
        }
    }

    fileprivate var rustValue: CatalogPowertrain {
        switch self {
        case .ev: return .ev
        case .phev: return .phev
        case .ice: return .ice
        }
    }
}

extension LiveTelemetrySupport {
    fileprivate init(rust value: CatalogTelemetrySupport) {
        switch value {
        case .verified: self = .verified
        case .community: self = .community
        case .generic: self = .generic
        }
    }

    fileprivate var rustValue: CatalogTelemetrySupport {
        switch self {
        case .verified: return .verified
        case .community: return .community
        case .generic: return .generic
        }
    }
}
