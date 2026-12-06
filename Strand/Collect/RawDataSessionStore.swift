import Combine
import Foundation
import WhoopStore

/// Persistent, user-controlled 5/MG capture sessions. This is the iOS/macOS twin of Android's
/// GroundTruthCollector: it records bounded raw-data windows with optional comments.
@MainActor
final class RawDataSessionStore: ObservableObject {
    struct Event: Codable, Identifiable, Equatable {
        var id = UUID()
        var atMs: Int64
        let kind: String
        var markerId: String?
        var markerType: String?
        var text: String?
    }

    struct Session: Codable, Identifiable, Equatable {
        let id: String
        let deviceId: String
        let startedAtMs: Int64
        var endedAtMs: Int64?
        var capturedStartedAtMs: Int64?
        var capturedEndedAtMs: Int64?
        var comment: String
        var exported: Bool
        var lastExportedAtMs: Int64?
        var events: [Event]

        var active: Bool { endedAtMs == nil }

        var markers: [Event] {
            events.filter { $0.kind == "marker" }.sorted { $0.atMs < $1.atMs }
        }

        var latestSetBoundary: Event? {
            markers.last { marker in
                guard let type = marker.markerType else { return false }
                return type.caseInsensitiveCompare(RawDataSessionStore.setStartMarkerType) == .orderedSame
                    || type.caseInsensitiveCompare(RawDataSessionStore.setEndMarkerType) == .orderedSame
            }
        }

        var setInProgress: Bool {
            guard active, let type = latestSetBoundary?.markerType else { return false }
            return type.caseInsensitiveCompare(RawDataSessionStore.setStartMarkerType) == .orderedSame
        }
    }

    /// The one app-wide store. The shell's recording pill and the collector screen must read the SAME
    /// session list, or the pill could say "recording" while the collector shows the session stopped.
    static let shared = RawDataSessionStore()

    @Published private(set) var sessions: [Session] = []
    var active: Session? { sessions.first(where: \.active) }

    private let directory: URL
    private let encoder: JSONEncoder
    private let decoder = JSONDecoder()

    init(directory override: URL? = nil, fileManager: FileManager = .default) {
        let base = (try? fileManager.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                         appropriateFor: nil, create: true)) ?? fileManager.temporaryDirectory
        directory = override ?? base.appendingPathComponent("OpenWhoop/RawDataSessions", isDirectory: true)
        try? fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        #if os(iOS)
        let protection: [FileAttributeKey: Any] = [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        try? fileManager.setAttributes(protection, ofItemAtPath: directory.path)
        let children = (try? fileManager.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        for child in children where child.pathExtension == "json" {
            try? fileManager.setAttributes(protection, ofItemAtPath: child.path)
        }
        #endif
        encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        reload()
    }

    func reload() {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory,
                    includingPropertiesForKeys: nil)) ?? []
        sessions = urls.filter { $0.pathExtension == "json" }
            .compactMap { try? Data(contentsOf: $0) }
            .compactMap { try? decoder.decode(Session.self, from: $0) }
            .sorted { $0.startedAtMs > $1.startedAtMs }
    }

    @discardableResult
    func start(deviceId: String, now: Date = Date()) -> Session? {
        guard active == nil else { return nil }
        let millis = Self.millis(now)
        let started = Event(atMs: millis, kind: "start")
        let session = Session(id: String(millis), deviceId: deviceId, startedAtMs: millis,
                              endedAtMs: nil, capturedStartedAtMs: millis, capturedEndedAtMs: nil,
                              comment: "", exported: false, lastExportedAtMs: nil, events: [started])
        sessions.insert(session, at: 0)
        persist(session)
        ImuSessionFileStore.shared.start(id: session.id, deviceId: deviceId, fromMs: millis)
        return session
    }

    func stop(now: Date = Date()) {
        let activeId = active?.id
        var stoppedAtMs: Int64?
        mutateActive { session in
            let latestMarkerAtMs = session.markers.map(\.atMs).max() ?? session.startedAtMs
            let endMs = max(Self.millis(now), max(session.startedAtMs, latestMarkerAtMs))
            session.endedAtMs = endMs
            session.capturedEndedAtMs = endMs
            session.events.append(Event(atMs: endMs, kind: "stop"))
            stoppedAtMs = endMs
        }
        if let activeId, let stoppedAtMs {
            ImuSessionFileStore.shared.complete(id: activeId, toMs: stoppedAtMs)
        }
    }

    @discardableResult
    func createHistorical(deviceId: String, from: Date, to: Date) -> Session? {
        let fromMs = Int64(from.timeIntervalSince1970 * 1_000)
        let toMs = Int64(to.timeIntervalSince1970 * 1_000)
        guard validRange(fromMs, toMs) else { return nil }
        let id = String(Int64(Date().timeIntervalSince1970 * 1_000))
        let events = [Event(atMs: fromMs, kind: "start"), Event(atMs: toMs, kind: "stop")]
        let session = Session(id: id, deviceId: deviceId, startedAtMs: fromMs, endedAtMs: toMs,
                              capturedStartedAtMs: nil, capturedEndedAtMs: nil, comment: "",
                              exported: false, lastExportedAtMs: nil, events: events)
        sessions.insert(session, at: 0); persist(session)
        ImuSessionFileStore.shared.register(id: id, deviceId: deviceId, fromMs: fromMs, toMs: toMs)
        return session
    }

    func setRange(sessionId: String, from: Date, to: Date) {
        let fromMs = Int64(from.timeIntervalSince1970 * 1_000)
        let toMs = Int64(to.timeIntervalSince1970 * 1_000)
        guard validRange(fromMs, toMs) else { return }
        mutate(sessionId) { session in
            guard !session.active else { return }
            session = Session(id: session.id, deviceId: session.deviceId, startedAtMs: fromMs,
                              endedAtMs: toMs, capturedStartedAtMs: session.capturedStartedAtMs,
                              capturedEndedAtMs: session.capturedEndedAtMs, comment: session.comment,
                              exported: false, lastExportedAtMs: nil, events: session.events)
        }
        if let session = sessions.first(where: { $0.id == sessionId }) {
            ImuSessionFileStore.shared.register(id: sessionId, deviceId: session.deviceId, fromMs: fromMs, toMs: toMs)
        }
    }

    func setComment(_ comment: String, sessionId: String) {
        mutate(sessionId) { $0.comment = String(comment.prefix(4_000)) }
    }

    @discardableResult
    func addMarker(sessionId: String, at: Date, type: String, text: String) -> Event? {
        guard Self.markerTypes.contains(type) else { return nil }
        var added: Event?
        mutate(sessionId) { session in
            let atMs = Self.clamp(Self.millis(at), to: session)
            let marker = Event(atMs: atMs, kind: "marker", markerId: UUID().uuidString,
                               markerType: type, text: String(text.prefix(500)))
            session.events.append(marker)
            added = marker
        }
        return added
    }

    /// Mark a set boundary inside the active capture without changing capture state.
    @discardableResult
    func markSetBoundary(sessionId: String, now: Date = Date()) -> Event? {
        guard sessions.first(where: { $0.id == sessionId && $0.active }) != nil else { return nil }
        var added: Event?
        mutate(sessionId) { session in
            guard session.active else { return }
            let type = session.setInProgress ? Self.setEndMarkerType : Self.setStartMarkerType
            let floorMs = max(session.startedAtMs, session.latestSetBoundary?.atMs ?? session.startedAtMs)
            let atMs = max(Self.millis(now), floorMs)
            let marker = Event(atMs: atMs, kind: "marker", markerId: UUID().uuidString,
                               markerType: type, text: "")
            session.events.append(marker)
            added = marker
        }
        return added
    }

    func updateMarker(sessionId: String, markerId: String, at: Date, type: String, text: String) {
        guard Self.markerTypes.contains(type) else { return }
        mutate(sessionId) { session in
            guard let index = session.events.firstIndex(where: { $0.markerId == markerId }) else { return }
            session.events[index].atMs = Self.clamp(Self.millis(at), to: session)
            session.events[index].markerType = type
            session.events[index].text = String(text.prefix(500))
        }
    }

    func deleteMarker(sessionId: String, markerId: String) {
        mutate(sessionId) { $0.events.removeAll { $0.kind == "marker" && $0.markerId == markerId } }
    }

    func markExported(_ sessionId: String, now: Date = Date()) {
        mutate(sessionId) {
            $0.exported = true
            $0.lastExportedAtMs = Int64(now.timeIntervalSince1970 * 1_000)
        }
    }

    @discardableResult
    func removeMetadata(_ sessionId: String,
                        removeItem: (URL) throws -> Void = { try FileManager.default.removeItem(at: $0) }) -> Bool {
        guard sessions.first(where: { $0.id == sessionId })?.active == false else { return false }
        guard ImuSessionFileStore.shared.deleteFiles(sessionId, removeItem: removeItem) else { return false }
        ImuSessionFileStore.shared.remove(id: sessionId)
        do {
            let metadata = file(sessionId)
            if FileManager.default.fileExists(atPath: metadata.path) { try removeItem(metadata) }
        } catch { return false }
        sessions.removeAll { $0.id == sessionId }
        return true
    }

    private func mutateActive(_ body: (inout Session) -> Void) {
        guard let index = sessions.firstIndex(where: \.active) else { return }
        body(&sessions[index])
        persist(sessions[index])
    }

    private func mutate(_ id: String, _ body: (inout Session) -> Void) {
        guard let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        body(&sessions[index])
        persist(sessions[index])
    }

    private func persist(_ session: Session) {
        guard let data = try? encoder.encode(session) else { return }
        #if os(iOS)
        try? data.write(to: file(session.id), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #else
        try? data.write(to: file(session.id), options: .atomic)
        #endif
    }

    private func file(_ id: String) -> URL { directory.appendingPathComponent("session-\(id).json") }

    private func validRange(_ from: Int64, _ to: Int64) -> Bool {
        from > 0 && from <= to && to - from <= 7 * 24 * 60 * 60 * 1_000
    }

    nonisolated static let setStartMarkerType = "set_start"
    nonisolated static let setEndMarkerType = "set_end"
    nonisolated static let markerTypes = ["moment", "start", "end", "issue", setStartMarkerType, setEndMarkerType]

    private static func millis(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1_000).rounded())
    }

    private static func clamp(_ atMs: Int64, to session: Session) -> Int64 {
        let upper = max(session.endedAtMs ?? millis(Date()), session.startedAtMs)
        return min(max(atMs, session.startedAtMs), upper)
    }

    private static func csvField(_ value: String) -> String {
        if value.contains(",") || value.contains("\"") || value.contains("\n") {
            return "\"\(value.replacingOccurrences(of: "\"", with: "\"\""))\""
        }
        return value
    }

    func exportEntries(for session: Session, sensorAvailable: Bool = false) -> [FileExport.BundleEntry] {
        let endMs = session.endedAtMs ?? session.startedAtMs
        let exportedMarkers = session.markers.filter { $0.atMs >= session.startedAtMs && $0.atMs <= endMs }
        var meta: [String: Any] = [
            "schema_version": 3, "capture_kind": "whoop_5mg_raw_data",
            "session_id": session.id, "device_id": session.deviceId,
            "started_at_ms": session.startedAtMs, "ended_at_ms": endMs,
            "comment": session.comment,
            "sensor_export_available": sensorAvailable,
            "device_family": "iOS",
            "app_version": Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?",
            "markers": exportedMarkers.map { marker in
                ["id": marker.markerId ?? "", "at_ms": marker.atMs,
                 "type": marker.markerType ?? "moment", "text": marker.text ?? ""] as [String: Any]
            },
        ]
        if let value = session.capturedStartedAtMs { meta["captured_started_at_ms"] = value }
        if let value = session.capturedEndedAtMs { meta["captured_ended_at_ms"] = value }
        let metaData = (try? JSONSerialization.data(withJSONObject: meta, options: [.prettyPrinted, .sortedKeys])) ?? Data()
        let publicEvents = [Event(atMs: session.startedAtMs, kind: "start")]
            + exportedMarkers
            + [Event(atMs: endMs, kind: "stop")]
        let eventData = publicEvents.compactMap { event -> Data? in
            var row: [String: Any] = ["at_ms": event.atMs, "kind": event.kind]
            if event.kind == "marker" {
                if let value = event.markerId { row["marker_id"] = value }
                if let value = event.markerType { row["marker_type"] = value }
                if let value = event.text { row["text"] = value }
            }
            return try? JSONSerialization.data(withJSONObject: row, options: [.sortedKeys])
        }.reduce(into: Data()) { $0.append($1); $0.append(0x0A) }
        var csv = "at_ms,unix_s,kind,marker_id,marker_type,text\n"
        for event in publicEvents {
            let fields = [
                String(event.atMs),
                String(event.atMs / 1_000),
                event.kind,
                event.markerId ?? "",
                event.markerType ?? "",
                event.text ?? "",
            ]
            csv += fields.map(Self.csvField).joined(separator: ",") + "\n"
        }
        return [
            .init(name: "meta.json", data: metaData),
            .init(name: "events.jsonl", data: eventData),
            .init(name: "events.csv", data: Data(csv.utf8)),
        ]
    }
}
