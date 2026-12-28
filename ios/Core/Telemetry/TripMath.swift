/// Distance and energy integration for the trip recorder. The arithmetic and freshness
/// rules live in the shared Rust core so iOS and Android advance trips identically.
public enum TripMath {
    public struct Progress: Sendable, Equatable {
        public let distanceKm: Double
        public let kWhUsed: Double
        public let kWhRecovered: Double
        public let energyComplete: Bool

        public init(distanceKm: Double, kWhUsed: Double, kWhRecovered: Double, energyComplete: Bool) {
            self.distanceKm = distanceKm
            self.kWhUsed = kWhUsed
            self.kWhRecovered = kWhRecovered
            self.energyComplete = energyComplete
        }
    }

    /// Adds one interval of travel and energy. Stale speed or power readings are never
    /// integrated, and gaps of five minutes or more invalidate the energy total.
    public static func advance(
        distanceKm: Double,
        kWhUsed: Double,
        kWhRecovered: Double,
        energyComplete: Bool,
        intervalSeconds: Double,
        speedKmH: Double,
        powerKW: Double,
        hasFreshSpeed: Bool,
        hasFreshPower: Bool,
        hasPowerData: Bool,
        isCharging: Bool
    ) -> Progress {
        let progress = RustCore.tripMathStep(
            distanceKm: distanceKm,
            kwhUsed: kWhUsed,
            kwhRecovered: kWhRecovered,
            energyComplete: energyComplete,
            intervalSeconds: intervalSeconds,
            speedKmh: speedKmH,
            powerKw: powerKW,
            hasFreshSpeed: hasFreshSpeed,
            hasFreshPower: hasFreshPower,
            hasPowerData: hasPowerData,
            isCharging: isCharging)
        return Progress(
            distanceKm: progress.distanceKm,
            kWhUsed: progress.kwhUsed,
            kWhRecovered: progress.kwhRecovered,
            energyComplete: progress.energyComplete)
    }
}
