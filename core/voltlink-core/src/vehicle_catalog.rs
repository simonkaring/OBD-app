//! Vehicle catalog parsing and query logic shared by iOS and Android. The catalog JSON is
//! loaded by each app from its bundled asset and passed in as text; this module owns the
//! validation, normalization, defaults, year expansion, family grouping, search and
//! decoder-option rules.

use serde::Deserialize;
use std::collections::{BTreeSet, HashMap};

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CatalogPowertrain {
    Ev,
    Phev,
    Ice,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CatalogTelemetrySupport {
    Verified,
    Community,
    Generic,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Deserialize)]
pub struct VehicleCatalogModel {
    pub id: String,
    pub brand_name: String,
    pub model_name: String,
    pub years: String,
    pub powertrain: CatalogPowertrain,
    pub battery_capacity_kwh: f64,
    /// Canonical profile key; platforms map this onto their own profile enum.
    pub profile_id: String,
    pub telemetry_support: CatalogTelemetrySupport,
    pub estimated_range_km: Option<f64>,
    pub notes: Option<String>,
    pub model_family_id: Option<String>,
    pub model_family_name: Option<String>,
    pub variant_display_name: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct VehicleCatalogBrand {
    pub id: String,
    pub name: String,
    pub icon_symbol: String,
    pub models: Vec<VehicleCatalogModel>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct VehicleCatalogFamily {
    pub id: String,
    pub name: String,
    pub variants: Vec<VehicleCatalogModel>,
}

const DEFAULT_MODEL_ID: &str = "mb-eqa-250";
const EQA_OBDB_MODEL_ID: &str = "mb-eqa-250-obdb";
const GENERIC_EV_MODEL_ID: &str = "generic-ev-can";

pub fn default_model() -> VehicleCatalogModel {
    VehicleCatalogModel {
        id: DEFAULT_MODEL_ID.to_string(),
        brand_name: "Mercedes-Benz".to_string(),
        model_name: "EQA 250".to_string(),
        years: "2021".to_string(),
        powertrain: CatalogPowertrain::Ev,
        battery_capacity_kwh: 66.5,
        profile_id: "mercedesEQA250".to_string(),
        telemetry_support: CatalogTelemetrySupport::Verified,
        estimated_range_km: Some(426.0),
        notes: Some(
            "Pack-voltage decoding only. SOC and SOC-derived charging are unavailable; DID 0x0210 is retained for raw capture pending validation."
                .to_string(),
        ),
        model_family_id: Some("mercedes_benz-eqa".to_string()),
        model_family_name: Some("EQA".to_string()),
        variant_display_name: Some("EQA 250 · 2021".to_string()),
    }
}

pub fn eqa_obdb_model() -> VehicleCatalogModel {
    VehicleCatalogModel {
        id: EQA_OBDB_MODEL_ID.to_string(),
        brand_name: "Mercedes-Benz".to_string(),
        model_name: "EQA 250 (OBDb community)".to_string(),
        years: "2021 · experimental".to_string(),
        powertrain: CatalogPowertrain::Ev,
        battery_capacity_kwh: 66.5,
        profile_id: "mercedesEQAOBDb".to_string(),
        telemetry_support: CatalogTelemetrySupport::Community,
        estimated_range_km: Some(426.0),
        notes: Some(
            "Experimental 11-bit OBDb requests. SOC, voltage, current, wheel speed, 12 V and HV coolant temperature. Validate readings and current direction on your car; coolant is not cell temperature."
                .to_string(),
        ),
        model_family_id: Some("mercedes_benz-eqa".to_string()),
        model_family_name: Some("EQA".to_string()),
        variant_display_name: Some("EQA 250 · OBDb community (experimental)".to_string()),
    }
}

pub fn generic_ev_model() -> VehicleCatalogModel {
    VehicleCatalogModel {
        id: GENERIC_EV_MODEL_ID.to_string(),
        brand_name: "Generic".to_string(),
        model_name: "EV / Vehicle Not Listed".to_string(),
        years: "2015+".to_string(),
        powertrain: CatalogPowertrain::Ev,
        battery_capacity_kwh: 0.0,
        profile_id: "genericEV".to_string(),
        telemetry_support: CatalogTelemetrySupport::Generic,
        estimated_range_km: None,
        notes: Some(
            "Standard OBD readings only, where available. Battery SOC, power and charging telemetry are not guaranteed. Battery capacity and range are unknown."
                .to_string(),
        ),
        model_family_id: Some("generic-ev".to_string()),
        model_family_name: Some("Generic EV".to_string()),
        variant_display_name: None,
    }
}

#[derive(Deserialize)]
struct CatalogContainer {
    #[serde(default)]
    brands: Vec<BrandDto>,
}

#[derive(Deserialize)]
struct BrandDto {
    #[serde(default)]
    id: String,
    #[serde(default)]
    name: String,
    #[serde(rename = "iconSymbol", default = "default_icon_symbol")]
    icon_symbol: String,
    #[serde(default)]
    models: Vec<ModelDto>,
}

fn default_icon_symbol() -> String {
    "car.fill".to_string()
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ModelDto {
    #[serde(default)]
    id: String,
    brand_name: Option<String>,
    model_name: Option<String>,
    years: Option<String>,
    powertrain: Option<String>,
    #[serde(alias = "batteryCapacityKWh")]
    battery_capacity_kwh: Option<f64>,
    #[serde(rename = "profileID")]
    profile_id: Option<String>,
    telemetry_support: Option<String>,
    estimated_range_km: Option<f64>,
    notes: Option<String>,
    #[serde(rename = "modelFamilyID")]
    model_family_id: Option<String>,
    model_family_name: Option<String>,
    variant_display_name: Option<String>,
}

fn canonical_profile_id(raw: &str) -> &str {
    match raw {
        "hkmc_Ioniq5" => "hyundaiKiaEGMP",
        "volkswagen_MEB" => "volkswagenMEB",
        "mercedesEQA250" | "mercedesEQAOBDb" | "hkmc_hkmc2019" | "hkmc_hkmc2017"
        | "volkswagen_eGolf" | "volkswagen_eUP" | "ford_MachE" | "Mini_MiniCooperSE"
        | "renault_zoe2" | "renault_zoe" | "mg_mgzsev" | "jaguar_ipace2021"
        | "jaguar_ipace2019" | "gmc_bolt19" | "gmc_bolt17" | "honda_eny1" | "nissan_leaf"
        | "aiways_u5" | "byd_atto3" | "bmw_i3" | "deepal_s05" | "genericOBD2" | "genericEV" => raw,
        _ => "genericEV",
    }
}

fn parse_powertrain(raw: Option<&str>) -> Option<CatalogPowertrain> {
    match raw {
        Some("Electric (BEV)") => Some(CatalogPowertrain::Ev),
        Some("Plug-in Hybrid (PHEV)") => Some(CatalogPowertrain::Phev),
        Some("Gasoline / Diesel (ICE)") => Some(CatalogPowertrain::Ice),
        _ => None,
    }
}

fn parse_telemetry_support(raw: Option<&str>) -> CatalogTelemetrySupport {
    match raw.map(str::to_lowercase).as_deref() {
        Some("verified") => CatalogTelemetrySupport::Verified,
        Some("community") => CatalogTelemetrySupport::Community,
        _ => CatalogTelemetrySupport::Generic,
    }
}

fn model_from_dto(dto: ModelDto, brand_name: &str) -> Option<VehicleCatalogModel> {
    let model_name = dto.model_name.filter(|name| !name.trim().is_empty())?;
    let powertrain = parse_powertrain(dto.powertrain.as_deref())?;
    let brand_name = dto
        .brand_name
        .filter(|name| !name.trim().is_empty())
        .unwrap_or_else(|| brand_name.to_string());
    let profile_id = canonical_profile_id(dto.profile_id.as_deref().unwrap_or(""));
    Some(VehicleCatalogModel {
        id: dto.id,
        brand_name,
        model_name,
        years: dto.years.unwrap_or_default(),
        powertrain,
        battery_capacity_kwh: dto.battery_capacity_kwh.unwrap_or(0.0),
        profile_id: profile_id.to_string(),
        telemetry_support: parse_telemetry_support(dto.telemetry_support.as_deref()),
        estimated_range_km: dto.estimated_range_km,
        notes: dto.notes,
        model_family_id: dto.model_family_id,
        model_family_name: dto.model_family_name,
        variant_display_name: dto.variant_display_name,
    })
}

fn sort_models(models: &mut [VehicleCatalogModel]) {
    models.sort_by(|a, b| {
        a.model_name
            .to_lowercase()
            .cmp(&b.model_name.to_lowercase())
    });
}

fn parse_brand(brand: BrandDto) -> Option<VehicleCatalogBrand> {
    let brand_name = brand.name.clone();
    let mut models: Vec<VehicleCatalogModel> = brand
        .models
        .into_iter()
        .filter_map(|dto| model_from_dto(dto, &brand_name))
        .filter(|model| {
            // A zero pack size means a bad dataset row for a BEV/PHEV, but is correct for
            // an ICE entry. Only the hand-maintained EQA row keeps the EQA250 profile.
            (model.battery_capacity_kwh > 0.0
                || model.powertrain == CatalogPowertrain::Ice
                || model.id == GENERIC_EV_MODEL_ID)
                && (model.profile_id != "mercedesEQA250" || model.id == DEFAULT_MODEL_ID)
        })
        .collect();
    for model in &mut models {
        if model.id == GENERIC_EV_MODEL_ID {
            *model = generic_ev_model();
        }
    }
    if models.is_empty() {
        return None;
    }
    sort_models(&mut models);
    Some(VehicleCatalogBrand {
        id: brand.id,
        name: brand.name,
        icon_symbol: brand.icon_symbol,
        models,
    })
}

fn fallback_brands() -> Vec<VehicleCatalogBrand> {
    let generic = VehicleCatalogBrand {
        id: "generic".to_string(),
        name: "Generic OBD-II & Others".to_string(),
        icon_symbol: "wrench.and.screwdriver.fill".to_string(),
        models: vec![
            generic_ev_model(),
            VehicleCatalogModel {
                id: "generic-sae-j1979".to_string(),
                brand_name: "Generic".to_string(),
                model_name: "Standard SAE J1979 (Gas / Hybrid)".to_string(),
                years: "1996+".to_string(),
                powertrain: CatalogPowertrain::Ice,
                battery_capacity_kwh: 0.0,
                profile_id: "genericOBD2".to_string(),
                telemetry_support: CatalogTelemetrySupport::Generic,
                estimated_range_km: None,
                notes: None,
                model_family_id: None,
                model_family_name: None,
                variant_display_name: None,
            },
        ],
    };
    let mercedes = VehicleCatalogBrand {
        id: "mercedes".to_string(),
        name: "Mercedes-Benz".to_string(),
        icon_symbol: "star.circle.fill".to_string(),
        models: vec![default_model(), eqa_obdb_model()],
    };
    let mut brands = vec![generic, mercedes];
    brands.sort_by_key(|brand| brand.name.to_lowercase());
    brands
}

/// Parses the bundled catalog JSON. A blank or malformed document yields the minimal
/// fallback list; hand-maintained EQA rows and the Generic EV row are always merged in.
pub fn parse_catalog(json: &str) -> Vec<VehicleCatalogBrand> {
    let parsed = serde_json::from_str::<CatalogContainer>(json)
        .ok()
        .map(|container| {
            container
                .brands
                .into_iter()
                .filter_map(parse_brand)
                .collect::<Vec<_>>()
        })
        .unwrap_or_default();
    if parsed.is_empty() {
        return fallback_brands();
    }

    let mut brands: Vec<VehicleCatalogBrand> = parsed
        .into_iter()
        .map(|brand| {
            if brand.name == "Mercedes-Benz" {
                let mut models: Vec<VehicleCatalogModel> = [default_model(), eqa_obdb_model()]
                    .into_iter()
                    .filter(|model| !brand.models.iter().any(|existing| existing.id == model.id))
                    .collect();
                models.extend(brand.models);
                sort_models(&mut models);
                VehicleCatalogBrand { models, ..brand }
            } else {
                brand
            }
        })
        .collect();

    if !brands.iter().any(|brand| {
        brand
            .models
            .iter()
            .any(|model| model.id == GENERIC_EV_MODEL_ID)
    }) {
        brands.push(VehicleCatalogBrand {
            id: "generic-ev-fallback".to_string(),
            name: "Generic EV".to_string(),
            icon_symbol: "bolt.car".to_string(),
            models: vec![generic_ev_model()],
        });
    }
    brands.sort_by_key(|brand| brand.name.to_lowercase());
    brands
}

/// Expands a catalog year label such as `2021`, `2020+`, `2024-2025` or `2023, 2025`.
/// Open-ended labels include `latest_year`; any malformed segment yields an empty list.
pub fn model_years(years: &str, latest_year: i32) -> Vec<i32> {
    let base = years.split('·').next().unwrap_or("");
    let mut result = BTreeSet::new();
    for segment in base.split(',') {
        let label: String = segment
            .chars()
            .filter(|c| !c.is_whitespace())
            .collect::<String>()
            .replace('–', "-");
        let bytes = label.as_bytes();
        let valid = match bytes.len() {
            4 | 5 => {
                bytes[..4].iter().all(u8::is_ascii_digit) && (bytes.len() == 4 || bytes[4] == b'+')
            }
            9 => {
                bytes[..4].iter().all(u8::is_ascii_digit)
                    && bytes[4] == b'-'
                    && bytes[5..].iter().all(u8::is_ascii_digit)
            }
            _ => false,
        };
        if !valid {
            return Vec::new();
        }
        let first: i32 = match label[..4].parse() {
            Ok(value) => value,
            Err(_) => return Vec::new(),
        };
        let last = if label.ends_with('+') {
            first.max(latest_year)
        } else if label.len() == 9 {
            match label[5..].parse() {
                Ok(value) => value,
                Err(_) => return Vec::new(),
            }
        } else {
            first
        };
        if first > last || last > 9999 {
            return Vec::new();
        }
        result.extend(first..=last);
    }
    result.into_iter().rev().collect()
}

/// Union of model years across a family's variant labels, newest first.
pub fn family_years(years: &[String], latest_year: i32) -> Vec<i32> {
    let mut result = BTreeSet::new();
    for label in years {
        result.extend(model_years(label, latest_year));
    }
    result.into_iter().rev().collect()
}

fn resolved_variant_name(model: &VehicleCatalogModel) -> &str {
    model
        .variant_display_name
        .as_deref()
        .unwrap_or(&model.model_name)
}

fn contains_ci(haystack: &str, needle: &str) -> bool {
    haystack.to_lowercase().contains(&needle.to_lowercase())
}

/// Free-text search over brand, model, variant, family name, years label and expanded years.
pub fn matches_query(model: &VehicleCatalogModel, query: &str, latest_year: i32) -> bool {
    let wanted = query.trim();
    if wanted.is_empty() {
        return true;
    }
    if contains_ci(&model.brand_name, wanted)
        || contains_ci(&model.model_name, wanted)
        || contains_ci(resolved_variant_name(model), wanted)
        || model
            .model_family_name
            .as_deref()
            .filter(|name| !name.trim().is_empty())
            .is_some_and(|name| contains_ci(name, wanted))
        || contains_ci(&model.years, wanted)
    {
        return true;
    }
    match wanted.parse::<i32>() {
        Ok(year) => model_years(&model.years, latest_year).contains(&year),
        Err(_) => false,
    }
}

/// Groups variants by explicit family ID, or by lowercased display metadata for legacy rows.
pub fn model_families(models: &[VehicleCatalogModel]) -> Vec<VehicleCatalogFamily> {
    #[derive(PartialEq, Eq, Hash)]
    enum FamilyKey {
        Explicit(String),
        Legacy(String),
    }

    let mut order: Vec<FamilyKey> = Vec::new();
    let mut grouped: HashMap<FamilyKey, Vec<VehicleCatalogModel>> = HashMap::new();
    for model in models {
        let key = match model.model_family_id.as_deref() {
            Some(id) if !id.is_empty() => FamilyKey::Explicit(id.to_string()),
            _ => FamilyKey::Legacy(
                model
                    .model_family_name
                    .as_deref()
                    .unwrap_or(&model.model_name)
                    .to_lowercase(),
            ),
        };
        if !grouped.contains_key(&key) {
            order.push(match &key {
                FamilyKey::Explicit(id) => FamilyKey::Explicit(id.clone()),
                FamilyKey::Legacy(name) => FamilyKey::Legacy(name.clone()),
            });
        }
        grouped.entry(key).or_default().push(model.clone());
    }

    let mut families: Vec<VehicleCatalogFamily> = order
        .into_iter()
        .map(|key| {
            let mut variants = grouped.remove(&key).unwrap_or_default();
            variants.sort_by(|a, b| {
                resolved_variant_name(a)
                    .to_lowercase()
                    .cmp(&resolved_variant_name(b).to_lowercase())
                    .then_with(|| a.id.cmp(&b.id))
            });
            let first = &variants[0];
            let explicit_id = first.model_family_id.clone().filter(|id| !id.is_empty());
            let min_id = variants
                .iter()
                .map(|variant| variant.id.as_str())
                .min()
                .unwrap_or(first.id.as_str());
            let name = first
                .model_family_name
                .clone()
                .unwrap_or_else(|| first.model_name.clone());
            VehicleCatalogFamily {
                id: explicit_id.unwrap_or_else(|| format!("legacy:{min_id}")),
                name,
                variants,
            }
        })
        .collect();
    families.sort_by(|a, b| {
        a.name
            .to_lowercase()
            .cmp(&b.name.to_lowercase())
            .then_with(|| a.id.cmp(&b.id))
    });
    families
}

/// Catalog rows that offer a decoder for the same car as `selected_model_id`, one row per
/// distinct profile. Generic-bound rows are dropped when the family has dedicated decoders.
pub fn profile_options(
    models: &[VehicleCatalogModel],
    selected_model_id: Option<&str>,
    current_profile_id: &str,
) -> Vec<VehicleCatalogModel> {
    let anchor = selected_model_id
        .and_then(|id| models.iter().find(|model| model.id == id))
        .or_else(|| {
            models
                .iter()
                .find(|model| model.profile_id == current_profile_id)
        });
    let Some(anchor) = anchor else {
        return Vec::new();
    };
    let Some(family_id) = anchor
        .model_family_id
        .as_deref()
        .filter(|id| !id.is_empty())
    else {
        return Vec::new();
    };
    let family_models: Vec<&VehicleCatalogModel> = models
        .iter()
        .filter(|model| model.model_family_id.as_deref() == Some(family_id))
        .collect();
    let dedicated: Vec<&VehicleCatalogModel> = family_models
        .iter()
        .copied()
        .filter(|model| model.profile_id != "genericEV" && model.profile_id != "genericOBD2")
        .collect();
    let source = if dedicated.is_empty() {
        family_models
    } else {
        dedicated
    };
    let mut seen = BTreeSet::new();
    let mut options: Vec<VehicleCatalogModel> = source
        .into_iter()
        .filter(|model| seen.insert(model.profile_id.clone()))
        .cloned()
        .collect();
    options.sort_by(|a, b| {
        resolved_variant_name(a)
            .to_lowercase()
            .cmp(&resolved_variant_name(b).to_lowercase())
    });
    options
}

/// ABRP tables offered next to a compiled-in decoder for the same car.
pub fn profile_alternatives(profile_id: &str) -> Vec<String> {
    match profile_id {
        "volkswagenMEB" => vec!["volkswagen_MEB_abrp".to_string()],
        "volkswagen_MEB_abrp" => vec!["volkswagenMEB".to_string()],
        "hyundaiKiaEGMP" => vec!["hkmc_Ioniq5_abrp".to_string()],
        "hkmc_Ioniq5_abrp" => vec!["hyundaiKiaEGMP".to_string()],
        _ => Vec::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn year_labels_expand_and_reject_bad_input() {
        assert_eq!(model_years("2021", 2027), vec![2021]);
        assert_eq!(model_years("2020+", 2027).len(), 8);
        assert_eq!(model_years("2024-2025", 2027), vec![2025, 2024]);
        assert_eq!(model_years("2021 · experimental", 2027), vec![2021]);
        assert_eq!(model_years("2023, 2025", 2027), vec![2025, 2023]);
        assert_eq!(model_years("2023–2025", 2027), vec![2025, 2024, 2023]);
        assert!(model_years("TBD", 2027).is_empty());
        assert!(model_years("2025-2021", 2027).is_empty());
        assert!(model_years("2023, invalid", 2027).is_empty());
    }

    #[test]
    fn blank_catalog_uses_the_minimal_fallback() {
        let brands = parse_catalog("");
        let models: Vec<&VehicleCatalogModel> =
            brands.iter().flat_map(|brand| &brand.models).collect();
        assert!(models.iter().any(|model| model.id == GENERIC_EV_MODEL_ID));
        assert!(models.iter().any(|model| model.id == "generic-sae-j1979"));
        assert!(models.iter().any(|model| model.id == DEFAULT_MODEL_ID));
    }
}
