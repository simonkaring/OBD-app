import Foundation
import CoreTransferable
import UniformTypeIdentifiers

/// File exports for recorded trips and charging sessions.
///
/// The document types are built from a snapshot of the model's values so the
/// `Transferable` representation never touches a `ModelContext` off the main actor.
/// CSV/GPX layout, formatting and escaping live in the shared Rust core.
public enum TripExport {

    // MARK: - CSV

    public static func csv(for trip: TripModel) -> String {
        RustCore.tripCSV(exportData(for: trip))
    }

    public static func chargingCSV(for session: ChargingSessionModel) -> String {
        RustCore.chargingCSV(exportData(for: session))
    }

    // MARK: - GPX

    public static func gpx(for trip: TripModel, timeZone: TimeZone = .current) -> String {
        RustCore.tripGPX(
            exportData(for: trip),
            utcOffsetMinutes: utcOffsetMinutes(for: trip.startTime, in: timeZone))
    }

    // MARK: - Filenames

    public static func filename(
        for trip: TripModel,
        extension ext: String,
        timeZone: TimeZone = .current
    ) -> String {
        RustCore.tripFilename(
            startTimeMs: milliseconds(trip.startTime),
            fileExtension: ext,
            utcOffsetMinutes: utcOffsetMinutes(for: trip.startTime, in: timeZone))
    }

    public static func filename(
        for session: ChargingSessionModel,
        extension ext: String,
        timeZone: TimeZone = .current
    ) -> String {
        RustCore.chargingFilename(
            startTimeMs: milliseconds(session.startTime),
            fileExtension: ext,
            utcOffsetMinutes: utcOffsetMinutes(for: session.startTime, in: timeZone))
    }

    // MARK: - Model snapshots

    private static func exportData(for trip: TripModel) -> TripExportData {
        TripExportData(
            vehicleName: trip.vehicleName,
            startTimeMs: milliseconds(trip.startTime),
            samples: trip.samplePoints.map { sample in
                TripExportSample(
                    timestampMs: milliseconds(sample.timestamp),
                    latitude: sample.latitude,
                    longitude: sample.longitude,
                    speedKmh: sample.speedKmH,
                    powerKw: sample.powerKW,
                    socPct: sample.socPct,
                    batteryTempC: sample.batteryTempC)
            })
    }

    private static func exportData(for session: ChargingSessionModel) -> ChargingExportData {
        ChargingExportData(
            startTimeMs: milliseconds(session.startTime),
            endTimeMs: session.endTime.map(milliseconds),
            startSocPct: session.startSocPct,
            endSocPct: session.endSocPct,
            totalKwhDelivered: session.totalKWhDelivered,
            peakPowerKw: session.peakPowerKW,
            averagePowerKw: session.averagePowerKW,
            locationName: session.locationName,
            latitude: session.latitude,
            longitude: session.longitude)
    }

    private static func milliseconds(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded(.towardZero))
    }

    private static func utcOffsetMinutes(for date: Date, in timeZone: TimeZone) -> Int {
        timeZone.secondsFromGMT(for: date) / 60
    }
}

// MARK: - Transferable documents

/// GPX share document. `FileRepresentation` writes lazily, only when the share sheet
/// actually asks for the file, so rendering a trip detail view never touches disk.
public struct TripGPXExport: Transferable, Sendable {
    private let filename: String
    private let data: Data

    public init(trip: TripModel) {
        filename = TripExport.filename(for: trip, extension: "gpx")
        data = Data(TripExport.gpx(for: trip).utf8)
    }

    public static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: UTType(filenameExtension: "gpx") ?? .xml) { document in
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(document.filename)
            try document.data.write(to: url, options: .atomic)
            return SentTransferredFile(url)
        }
    }
}

public struct TripCSVExport: Transferable, Sendable {
    private let filename: String
    private let data: Data

    public init(trip: TripModel) {
        filename = TripExport.filename(for: trip, extension: "csv")
        data = Data(TripExport.csv(for: trip).utf8)
    }

    public static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .commaSeparatedText) { document in
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(document.filename)
            try document.data.write(to: url, options: .atomic)
            return SentTransferredFile(url)
        }
    }
}

public struct ChargingCSVExport: Transferable, Sendable {
    private let filename: String
    private let data: Data

    public init(session: ChargingSessionModel) {
        filename = TripExport.filename(for: session, extension: "csv")
        data = Data(TripExport.chargingCSV(for: session).utf8)
    }

    public static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .commaSeparatedText) { document in
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(document.filename)
            try document.data.write(to: url, options: .atomic)
            return SentTransferredFile(url)
        }
    }
}
