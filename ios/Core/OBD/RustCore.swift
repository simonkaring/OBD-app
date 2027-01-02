import Foundation

/// Plain Swift face of the generated voltlink-core bindings.
///
/// The generated free functions share names with members such as
/// `ISO15765Parser.hexBytes`, which would shadow them, and use UniFFI's own value types.
/// Call Rust through this enum from app code.
enum RustCore {
    private static let profileConfigurations: [VehicleProfileKind: VehicleProfileConfiguration] =
        Dictionary(uniqueKeysWithValues: [
            VehicleProfileKind.genericObd2, .mercedesEqa250, .mercedesEqaObdb,
            .volkswagenMeb, .hyundaiKiaEgmp, .nissanLeafZe1,
        ].map { ($0, profileConfiguration(profile: $0)) })

    static func builtInConfiguration(_ profile: VehicleProfileKind) -> VehicleProfileConfiguration {
        profileConfigurations[profile]!
    }

    static func clean(_ raw: String) -> String {
        cleanElmResponse(raw: raw)
    }

    static func payloads(_ raw: String) -> [(ecu: String, payload: String)] {
        assembleIsotpPayloads(raw: raw).map { (ecu: $0.ecu, payload: $0.payload) }
    }

    static func bytes(hex: String) -> [UInt8] {
        [UInt8](hexBytes(hex: hex))
    }

    static func bytes(hex: String, after marker: String) -> [UInt8]? {
        hexBytesAfter(hex: hex, marker: marker).map { [UInt8]($0) }
    }

    static func abrp(_ equation: String, bytes: [UInt8]) -> Double? {
        abrpEvaluate(equation: equation, bytes: Data(bytes))
    }

    static let dcPowerThresholdKW = chargingDcPowerThresholdKw()
    static let taperStartSOC = chargingTaperStartSoc()
    static let taperFloorRatio = chargingTaperFloorRatio()
    static let taperDecaySOC = chargingTaperDecaySoc()
    static let maximumEstimate = chargingMaximumEstimate()

    static func chargingSeconds(
        currentSOC: Double,
        targetSOC: Double,
        currentPowerKW: Double,
        capacityKWh: Double,
        observedCurve: [ChargingCurvePoint]
    ) -> Double? {
        chargingSecondsToTarget(
            currentSoc: currentSOC,
            targetSoc: targetSOC,
            currentPowerKw: currentPowerKW,
            capacityKwh: capacityKWh,
            observedCurve: observedCurve)
    }

    static func chargingPowerKW(
        soc: Double,
        currentSOC: Double,
        currentPowerKW: Double,
        observedCurve: [ChargingCurvePoint]
    ) -> Double {
        chargingProjectedPowerKw(
            soc: soc,
            currentSoc: currentSOC,
            currentPowerKw: currentPowerKW,
            observedCurve: observedCurve)
    }

    static func chargingSlope(observedCurve: [ChargingCurvePoint]) -> Double? {
        chargingObservedTaperSlope(curve: observedCurve)
    }

    static func plausible(_ update: TelemetryCheck) -> Bool {
        telemetryIsPlausible(update: update)
    }

    static func chargingPower(
        history: [ChargingPowerSample],
        socPct: Double,
        capacityKWH: Double,
        timestampMs: Int64,
        chargingPermitted: Bool,
        measuredAtMS: Int64?
    ) -> ChargingPowerResult {
        chargingPowerUpdate(
            history: history,
            socPct: socPct,
            capacityKwh: capacityKWH,
            timestampMs: timestampMs,
            chargingPermitted: chargingPermitted,
            measuredAtMs: measuredAtMS)
    }

    static func tripCSV(_ trip: TripExportData) -> String {
        tripExportCsv(trip: trip)
    }

    static func tripGPX(_ trip: TripExportData, utcOffsetMinutes: Int) -> String {
        tripExportGpx(trip: trip, utcOffsetMinutes: Int32(utcOffsetMinutes))
    }

    static func chargingCSV(_ session: ChargingExportData) -> String {
        chargingExportCsv(session: session)
    }

    static func tripFilename(
        startTimeMs: Int64,
        fileExtension: String,
        utcOffsetMinutes: Int
    ) -> String {
        tripExportFilename(
            startTimeMs: startTimeMs,
            fileExtension: fileExtension,
            utcOffsetMinutes: Int32(utcOffsetMinutes))
    }

    static func chargingFilename(
        startTimeMs: Int64,
        fileExtension: String,
        utcOffsetMinutes: Int
    ) -> String {
        chargingExportFilename(
            startTimeMs: startTimeMs,
            fileExtension: fileExtension,
            utcOffsetMinutes: Int32(utcOffsetMinutes))
    }

    static func tripHistorySummary(
        _ trips: [TripHistoryEntry],
        sinceMs: Int64,
        pricePerKwh: Double
    ) -> TripHistorySummary {
        tripHistorySummarize(trips: trips, sinceMs: sinceMs, pricePerKwh: pricePerKwh)
    }

    static func freezeFrameSignalPid(_ signal: FreezeFrameSignalKind) -> UInt8 {
        freezeFramePid(signal: signal)
    }

    static func freezeFrameSignalLabel(_ signal: FreezeFrameSignalKind) -> String {
        freezeFrameLabel(signal: signal)
    }

    static func freezeFrameSignalUnit(_ signal: FreezeFrameSignalKind) -> String? {
        freezeFrameUnit(signal: signal)
    }

    static func freezeFrameSignalCommand(_ signal: FreezeFrameSignalKind) -> String {
        freezeFrameCommand(signal: signal)
    }

    static func freezeFrameSignalDecode(_ signal: FreezeFrameSignalKind, bytes: [UInt8]) -> Double? {
        freezeFrameDecode(signal: signal, bytes: Data(bytes))
    }

    static func freezeFrameSignalDisplay(_ signal: FreezeFrameSignalKind, value: Double) -> String {
        freezeFrameDisplay(signal: signal, value: value)
    }

    static func freezeFrameSignalParse(_ signal: FreezeFrameSignalKind, rawResponse: String) -> Double? {
        freezeFrameParse(signal: signal, rawResponse: rawResponse)
    }

    static func freezeFrameSignalOrderedValues(_ frames: [String: String]) -> [FreezeFrameOrderedValue] {
        freezeFrameOrderedValues(frames: frames)
    }

    static func tripMathStep(
        distanceKm: Double,
        kwhUsed: Double,
        kwhRecovered: Double,
        energyComplete: Bool,
        intervalSeconds: Double,
        speedKmh: Double,
        powerKw: Double,
        hasFreshSpeed: Bool,
        hasFreshPower: Bool,
        hasPowerData: Bool,
        isCharging: Bool
    ) -> TripMathProgress {
        tripMathAdvance(
            distanceKm: distanceKm,
            kwhUsed: kwhUsed,
            kwhRecovered: kwhRecovered,
            energyComplete: energyComplete,
            intervalSeconds: intervalSeconds,
            speedKmh: speedKmh,
            powerKw: powerKw,
            hasFreshSpeed: hasFreshSpeed,
            hasFreshPower: hasFreshPower,
            hasPowerData: hasPowerData,
            isCharging: isCharging)
    }

    static func tripUsesGPSDistance(hasFreshVehicleSpeed: Bool, hasGPSDistance: Bool) -> Bool {
        tripUseGpsDistance(hasFreshVehicleSpeed: hasFreshVehicleSpeed, hasGpsDistance: hasGPSDistance)
    }

    static func distanceIntervalComplete(intervalSeconds: Double, hasSpeedSource: Bool) -> Bool {
        tripDistanceIntervalComplete(intervalSeconds: intervalSeconds, hasSpeedSource: hasSpeedSource)
    }

    static func serviceReminderDecision(
        remainingKm: Double,
        thresholdKm: Double,
        lastNotifiedAtMs: Int64?,
        enabled: Bool,
        atMs: Int64
    ) -> Bool {
        serviceReminderShouldRemind(
            remainingKm: remainingKm,
            thresholdKm: thresholdKm,
            lastNotifiedAtMs: lastNotifiedAtMs,
            enabled: enabled,
            atMs: atMs)
    }

    static func chargingAveragePower(energyKWh: Double, elapsedSeconds: Double) -> Double? {
        chargingAveragePowerKw(energyKwh: energyKWh, elapsedSeconds: elapsedSeconds)
    }

    static let maxChargingCurveSamples = Int(chargingCurveMaxSamples())

    static func activeCharging(isCharging: Bool, hasFreshSpeed: Bool, speedKmh: Double) -> Bool {
        chargingIsActivelyCharging(
            isCharging: isCharging,
            hasFreshSpeed: hasFreshSpeed,
            speedKmh: speedKmh)
    }

    static func chargeStartConfirmed(isDemo: Bool, firstSeenMs: Int64, nowMs: Int64) -> Bool {
        chargingConfirmationReady(isDemo: isDemo, firstSeenMs: firstSeenMs, nowMs: nowMs)
    }

    static func chargingEnergyIncrement(powerKW: Double, intervalSeconds: Double) -> Double {
        chargingEnergyIncrementKwh(powerKw: powerKW, intervalSeconds: intervalSeconds)
    }

    static func curveSampleDue(
        lastSOC: Double?,
        lastAtMs: Int64?,
        soc: Double,
        nowMs: Int64,
        minIntervalSeconds: Double
    ) -> Bool {
        chargingCurveSampleDue(
            lastSocPct: lastSOC,
            lastAtMs: lastAtMs,
            socPct: soc,
            nowMs: nowMs,
            minIntervalSeconds: minIntervalSeconds)
    }

    static func sessionIsTrivial(durationSeconds: Double, energyKWh: Double) -> Bool {
        chargingSessionIsTrivial(durationSeconds: durationSeconds, energyKwh: energyKWh)
    }

    static func batteryTempPlausible(_ value: Double) -> Bool {
        chargingBatteryTempPlausible(value: value)
    }

    static func rangePlausible(_ value: Double?) -> Bool {
        chargingRangePlausible(value: value)
    }

    static func tripAutoStart(
        hasFreshSpeed: Bool,
        speedKmh: Double,
        hasPowerData: Bool,
        requiresPowerForAutoStart: Bool
    ) -> Bool {
        tripShouldAutoStart(
            hasFreshSpeed: hasFreshSpeed,
            speedKmh: speedKmh,
            hasPowerData: hasPowerData,
            requiresPowerForAutoStart: requiresPowerForAutoStart)
    }

    static func tripStationary(isCharging: Bool, hasFreshSpeed: Bool, speedKmh: Double) -> Bool {
        tripIsStationary(isCharging: isCharging, hasFreshSpeed: hasFreshSpeed, speedKmh: speedKmh)
    }

    static func tripCountdownRemaining(delaySeconds: Int, elapsedSeconds: Int) -> Int {
        Int(
            tripStationarySecondsRemaining(
                delaySeconds: Int64(delaySeconds), elapsedSeconds: Int64(elapsedSeconds)))
    }

    static func demoSimulationStep(
        state: DemoSimulationState,
        scenario: DemoScenarioKind,
        simulationStep: Double,
        speedOverride: Double?,
        throttleOverride: Double?,
        regenOverride: Double?
    ) -> DemoSimulationState {
        demoSimulateStep(
            state: state,
            scenario: scenario,
            simulationStep: simulationStep,
            speedOverride: speedOverride,
            throttleOverride: throttleOverride,
            regenOverride: regenOverride)
    }

    static let communitySchemaVersion = Int(communityCurrentSchemaVersion())
    static let communityMaxResponseLength = Int(communityMaximumResponseLength())

    static func contributionFilename(_ vehicleName: String) -> String {
        communitySuggestedFilename(vehicleName: vehicleName)
    }

    static func isContributionFailure(_ raw: String) -> Bool {
        communityIsFailureResponse(raw: raw)
    }

    static func cleanedContributionResponse(_ raw: String) -> String {
        communityCleanedResponse(raw: raw)
    }

    static func contributionJSON(
        vehicleName: String,
        profileID: String,
        appVersion: String,
        generatedAtMs: Int64,
        notes: String,
        entries: [CommunityContributionEntry]
    ) -> String {
        communityContributionJson(
            vehicleName: vehicleName,
            profileId: profileID,
            appVersion: appVersion,
            generatedAtMs: generatedAtMs,
            notes: notes,
            entries: entries)
    }

    static func catalogDefaultModel() -> VehicleCatalogModel {
        vehicleCatalogDefaultModel()
    }

    static func catalogEqaObdbModel() -> VehicleCatalogModel {
        vehicleCatalogEqaObdbModel()
    }

    static func catalogGenericEvModel() -> VehicleCatalogModel {
        vehicleCatalogGenericEvModel()
    }

    static func catalogParse(_ json: String) -> [VehicleCatalogBrand] {
        vehicleCatalogParse(json: json)
    }

    static func catalogModelYears(years: String, latestYear: Int) -> [Int] {
        vehicleCatalogModelYears(years: years, latestYear: Int32(latestYear)).map(Int.init)
    }

    static func catalogFamilyYears(years: [String], latestYear: Int) -> [Int] {
        vehicleCatalogFamilyYears(years: years, latestYear: Int32(latestYear)).map(Int.init)
    }

    static func catalogMatchesQuery(model: VehicleCatalogModel, query: String, latestYear: Int) -> Bool {
        vehicleCatalogMatchesQuery(model: model, query: query, latestYear: Int32(latestYear))
    }

    static func catalogModelFamilies(models: [VehicleCatalogModel]) -> [VehicleCatalogFamily] {
        vehicleCatalogModelFamilies(models: models)
    }

    static func catalogProfileOptions(
        models: [VehicleCatalogModel],
        selectedModelID: String?,
        currentProfileID: String
    ) -> [VehicleCatalogModel] {
        vehicleCatalogProfileOptions(
            models: models,
            selectedModelId: selectedModelID,
            currentProfileId: currentProfileID)
    }

    static func catalogProfileAlternatives(profileID: String) -> [String] {
        vehicleCatalogProfileAlternatives(profileId: profileID)
    }

    static func dtcFailureResponse(_ raw: String) -> Bool {
        dtcIsFailureResponse(raw: raw)
    }

    static func dtcCodes(hex: String, serviceByte: UInt8) -> [String] {
        dtcParseResponse(hex: hex, serviceByte: serviceByte)
    }

    static func dtcBucketsOk(hex: String, serviceByte: UInt8) -> Bool {
        dtcBucketsValid(hex: hex, serviceByte: serviceByte)
    }

    static func udsCodes(payload: String) -> [UdsDtc]? {
        udsDtcCodes(payload: payload)
    }

    static func udsNRC(payload: String) -> UInt8? {
        udsNegativeResponseCode(payload: payload)
    }

    static func udsCode(first: UInt8, second: UInt8) -> String {
        udsSaeCode(first: first, second: second)
    }

    static func udsFailureDescription(_ failureType: UInt8) -> String {
        udsFailureTypeDescription(failureType: failureType)
    }

    static func udsStatusFlags(_ status: UInt8) -> [String] {
        udsStatusDescriptions(status: status)
    }

    static func profileReadings(
        _ profile: VehicleProfileKind,
        command: String,
        rawResponse: String
    ) -> [ProfileReading] {
        profileParseResponses(profile: profile, command: command, rawResponse: rawResponse)
    }

    static func profilePrimaryReading(
        _ profile: VehicleProfileKind,
        command: String,
        rawResponse: String
    ) -> ProfileReading? {
        profileParseResponse(profile: profile, command: command, rawResponse: rawResponse)
    }

    static let minimumBatteryHealthAnnualizationDays = batteryHealthMinimumAnnualizationDays()

    static func batteryHealthSummary(_ samples: [BatteryHealthSample]) -> BatteryHealthSummary? {
        batteryHealthSummarize(points: samples)
    }

}
