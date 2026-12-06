import SwiftUI
import StrandDesign
import WhoopProtocol
import WhoopStore

/// iOS/macOS parity twin of Android's 5/MG Raw Data Collector screen.
struct RawDataCollectorView: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var live: LiveState
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var store = RawDataSessionStore.shared

    @State private var exportingId: String?
    @State private var deleteCandidate: RawDataSessionStore.Session?
    @State private var confirmDeleteAll = false
    @State private var exportError: String?
    @State private var deleteError: String?
    @State private var setMarkerFailed = false
    @State private var imuCoverage: [String: String] = [:]
    @State private var historicalFrom = Date().addingTimeInterval(-3_600)
    @State private var historicalTo = Date()
    @State private var markerDraft: MarkerDraft?
    @State private var liveSignal: ImuSessionFileStore.SignalSecond?
    @State private var liveCoverage: String?

    private struct MarkerDraft: Identifiable {
        let id = UUID()
        let sessionId: String
        let markerId: String?
        var at: Date
        var type: String
        var text: String
    }

    var body: some View {
        ScreenScaffold(
            title: "Sensor recording"
        ) {
            VStack(alignment: .leading, spacing: NoopMetrics.sectionSpacing) {
                if let active = store.active {
                    RecordingHeroCard(session: active)
                    StrandCard {
                        VStack(alignment: .leading, spacing: NoopMetrics.space2) {
                            if let liveCoverage {
                                Text(verbatim: liveCoverage).font(StrandFont.caption).foregroundStyle(StrandPalette.textSecondary)
                            }
                            SensorSignalPreview(signal: liveSignal)
                        }
                    }
                } else {
                    StrandCard {
                        VStack(alignment: .leading, spacing: NoopMetrics.space2) {
                            Text(live.rawCollectorReady ? "Ready to record" : "Connect a WHOOP 5/MG")
                                .font(StrandFont.headline).foregroundStyle(StrandPalette.textPrimary)
                            Text("100 Hz accelerometer and gyroscope")
                                .font(StrandFont.subhead).foregroundStyle(StrandPalette.textSecondary)
                        }
                    }
                }
                controls
                sessionsSection
                DisclosureGroup("Diagnostics and historical export") {
                    VStack(alignment: .leading, spacing: NoopMetrics.space3) {
                        coverageCard
                        historicalRangeCard
                    }
                }
            }
        }
        .task(id: scenePhase == .active ? store.active?.id : nil) {
            liveSignal = nil
            liveCoverage = nil
            guard scenePhase == .active else { return }
            await refreshImuCoverage()
            guard let active = store.active else { return }
            while !Task.isCancelled {
                let from = (active.startedAtMs + 999) / 1_000
                liveSignal = ImuSessionFileStore.shared.signalSecond(active.id, from: from, to: Int64.max)
                if let latest = liveSignal?.timestamp {
                    let stats = ImuSessionFileStore.shared.stats(active.id, from: Int(from), to: Int(latest))
                    liveCoverage = String(localized: "\(stats.coveredSeconds) s captured")
                }
                try? await Task.sleep(for: .seconds(1))
            }
        }
        .confirmationDialog("Delete this session?", isPresented: Binding(
            get: { deleteCandidate != nil }, set: { if !$0 { deleteCandidate = nil } }
        ), titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                guard let session = deleteCandidate else { return }
                deleteCandidate = nil
                Task { await delete(session) }
            }
            Button("Cancel", role: .cancel) { deleteCandidate = nil }
        } message: {
            if let session = deleteCandidate {
                Text("The session \(Self.range(session)) and its captured raw data will be deleted permanently.")
            }
        }
        .confirmationDialog("Delete all sessions?", isPresented: $confirmDeleteAll,
                            titleVisibility: .visible) {
            Button("Delete all", role: .destructive) { Task { await deleteAll() } }
            Button("Cancel", role: .cancel) { }
        } message: {
            Text("All \(store.sessions.count) recorded sessions and their captured raw data will be deleted permanently.")
        }
        .alert("Couldn't export session", isPresented: Binding(
            get: { exportError != nil }, set: { if !$0 { exportError = nil } }
        )) {
            Button("OK", role: .cancel) { exportError = nil }
        } message: { Text(exportError ?? "Unknown error") }
        .alert("Couldn't delete session", isPresented: Binding(
            get: { deleteError != nil }, set: { if !$0 { deleteError = nil } }
        )) {
            Button("OK", role: .cancel) { deleteError = nil }
        } message: { Text(deleteError ?? "Unknown error") }
        .alert("Couldn’t save the set marker.", isPresented: $setMarkerFailed) {
            Button("OK", role: .cancel) { }
        }
        .sheet(item: $markerDraft) { draft in markerSheet(draft) }
    }

    private var coverageCard: some View {
        StrandCard {
            VStack(alignment: .leading, spacing: NoopMetrics.space2) {
                Text("Capture coverage").font(StrandFont.headline).foregroundStyle(StrandPalette.textPrimary)
                Text(live.connected ? "Band: connected\(live.bonded ? " + paired" : "; pairing")"
                                    : "Band: disconnected")
                    .foregroundStyle(live.connected ? StrandPalette.statusPositive : StrandPalette.statusCritical)
                Text(live.backfilling
                     ? "History sync: running (\(live.syncChunksThisSession) chunks)"
                     : "History sync: idle")
                    .foregroundStyle(StrandPalette.textSecondary)
                if let error = live.lastSyncError {
                    Text(verbatim: error).foregroundStyle(StrandPalette.textSecondary)
                }
                if !live.rawCollectorStatus.isEmpty {
                    Text(verbatim: live.rawCollectorStatus).foregroundStyle(StrandPalette.accent)
                } else if let active = store.active {
                    Text("Realtime IMU: session active since \(Self.time(active.startedAtMs))")
                        .foregroundStyle(StrandPalette.accent)
                }
                if !live.rawCollectorDiagnostics.isEmpty {
                    Text(verbatim: live.rawCollectorDiagnostics)
                        .font(StrandFont.subhead)
                        .foregroundStyle(StrandPalette.textSecondary)
                }
            }
            .font(StrandFont.subhead)
        }
    }

    @ViewBuilder private var controls: some View {
        if let active = store.active {
            let setInProgress = active.setInProgress
            NoopButton(setInProgress ? "End set" : "Start set",
                       systemImage: setInProgress ? "flag.checkered" : "flag.fill",
                       kind: .primary, fullWidth: true) {
                if store.markSetBoundary(sessionId: active.id) == nil {
                    setMarkerFailed = true
                }
            }
            NoopButton("Add marker", systemImage: "mappin.and.ellipse", kind: .secondary,
                       fullWidth: true) { editMarker(nil, in: active) }
            NoopButton("Stop session", systemImage: "stop.fill", kind: .destructive,
                       fullWidth: true) { Task { await stop() } }
        } else {
            NoopButton("Start raw-data session", systemImage: "record.circle", kind: .primary,
                       fullWidth: true) { start() }
                .disabled(!live.rawCollectorReady)
        }
    }

    private var historicalRangeCard: some View {
        StrandCard {
            VStack(alignment: .leading, spacing: NoopMetrics.space3) {
                Text("Historical export window").font(StrandFont.headline)
                Text("Create a session from synchronized history without starting a live capture. 100 Hz coverage is included wherever it still exists in the rolling buffer.")
                    .font(StrandFont.caption).foregroundStyle(StrandPalette.textTertiary)
                DatePicker("From", selection: $historicalFrom)
                DatePicker("To", selection: $historicalTo, in: historicalFrom...)
                NoopButton("Add historical session", systemImage: "clock.arrow.circlepath",
                           kind: .secondary, fullWidth: true) {
                    _ = store.createHistorical(deviceId: model.ble.deviceId,
                                               from: historicalFrom, to: historicalTo)
                }
                .disabled(historicalTo <= historicalFrom || historicalTo.timeIntervalSince(historicalFrom) > 7 * 86_400)
            }
        }
    }

    private var sessionsSection: some View {
        VStack(alignment: .leading, spacing: NoopMetrics.space3) {
            Text("Recorded sessions").font(StrandFont.title2).foregroundStyle(StrandPalette.textPrimary)
            if store.sessions.isEmpty {
                Text("No sessions recorded yet.").font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
            } else {
                NoopButton("Delete all sessions", systemImage: "trash", kind: .destructive,
                           fullWidth: true) { confirmDeleteAll = true }
                    .disabled(store.active != nil)
                ForEach(store.sessions) { session in sessionCard(session) }
            }
        }
    }

    private func sessionCard(_ session: RawDataSessionStore.Session) -> some View {
        let coverageText = imuCoverage[session.id, default: "no complete seconds"]
        return StrandCard {
            VStack(alignment: .leading, spacing: NoopMetrics.space3) {
                if !session.active, let end = session.endedAtMs {
                    DisclosureGroup("View signals") {
                        SavedSensorSignalPreview(sessionID: session.id, startMs: session.startedAtMs, endMs: end)
                    }
                }
                Text(Self.range(session)).font(StrandFont.headline).foregroundStyle(StrandPalette.textPrimary)
                if !session.active, let endMs = session.endedAtMs {
                    DatePicker("From", selection: Binding(
                        get: { Date(timeIntervalSince1970: Double(session.startedAtMs) / 1_000) },
                        set: { store.setRange(sessionId: session.id, from: $0,
                                              to: Date(timeIntervalSince1970: Double(endMs) / 1_000)) }
                    ))
                    DatePicker("To", selection: Binding(
                        get: { Date(timeIntervalSince1970: Double(endMs) / 1_000) },
                        set: { store.setRange(sessionId: session.id,
                                              from: Date(timeIntervalSince1970: Double(session.startedAtMs) / 1_000), to: $0) }
                    ))
                }
                Text(session.active ? String(localized: "Export status: recording")
                     : String(localized: "IMU: \(coverageText)"))
                    .font(StrandFont.caption)
                    .foregroundStyle(session.active ? StrandPalette.statusWarning : StrandPalette.statusPositive)
                if let exportedAt = session.lastExportedAtMs {
                    Text(String(localized: "Last exported \(Self.time(exportedAt)) · export remains available"))
                        .font(StrandFont.caption)
                        .foregroundStyle(StrandPalette.textSecondary)
                }
                TextField("Session comment", text: Binding(
                    get: { store.sessions.first(where: { $0.id == session.id })?.comment ?? session.comment },
                    set: { store.setComment($0, sessionId: session.id) }
                ), axis: .vertical)
                    .textFieldStyle(.roundedBorder).lineLimit(2...4)
                NoopButton("Add marker", systemImage: "mappin.and.ellipse", kind: .secondary,
                           fullWidth: true) { editMarker(nil, in: session) }
                ForEach(session.markers) { marker in
                    Button { editMarker(marker, in: session) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: NoopMetrics.space1) {
                                (Text(Self.markerLabel(marker.markerType))
                                    + Text(verbatim: " · \(Self.time(marker.atMs))"))
                                    .font(StrandFont.subhead).foregroundStyle(StrandPalette.textPrimary)
                                if let text = marker.text, !text.isEmpty {
                                    Text(text).font(StrandFont.caption).foregroundStyle(StrandPalette.textSecondary)
                                }
                            }
                            Spacer()
                            Image(systemName: "chevron.right").foregroundStyle(StrandPalette.textTertiary)
                        }
                    }
                    .buttonStyle(.plain)
                }
                NoopButton(exportingId == session.id ? "Building export…" : "Export session",
                           systemImage: "square.and.arrow.up", kind: .secondary, fullWidth: true) {
                    Task { await export(session) }
                }
                .disabled(session.active || exportingId != nil)
                NoopButton("Delete session", systemImage: "trash", kind: .destructive,
                           fullWidth: true) { deleteCandidate = session }
                    .disabled(session.active || exportingId != nil)
            }
        }
    }

    private func markerSheet(_ initial: MarkerDraft) -> some View {
        NavigationStack {
            if let binding = Binding($markerDraft) {
                let session = store.sessions.first(where: { $0.id == binding.wrappedValue.sessionId })
                Form {
                    Section {
                        TimelineView(.periodic(from: .now, by: 1)) { timeline in
                            let current = Self.markerCurrentTime(session: session, now: timeline.date)
                            Text("Marker: \(binding.wrappedValue.at.formatted(date: .omitted, time: .standard))")
                            Text("Current time: \(current.formatted(date: .omitted, time: .standard))")
                                .foregroundStyle(.secondary)
                            HStack {
                                Button { binding.wrappedValue.at.addTimeInterval(-10) } label: { Text(verbatim: "−10 s") }
                                Spacer()
                                Button("0") {
                                    binding.wrappedValue.at = Self.markerCurrentTime(session: session, now: Date())
                                }
                                Spacer()
                                Button { binding.wrappedValue.at.addTimeInterval(10) } label: { Text(verbatim: "+10 s") }
                            }
                        }
                    }
                    Section("Marker type") {
                        Picker("Marker type", selection: binding.type) {
                            ForEach(RawDataSessionStore.markerTypes, id: \.self) { type in
                                Text(Self.markerLabel(type)).tag(type)
                            }
                        }.pickerStyle(.menu)
                    }
                    Section("Marker note") {
                        TextField("Marker note", text: binding.text, axis: .vertical).lineLimit(2...4)
                    }
                    if let markerId = binding.wrappedValue.markerId {
                        Section {
                            Button("Delete marker", role: .destructive) {
                                store.deleteMarker(sessionId: binding.wrappedValue.sessionId, markerId: markerId)
                                markerDraft = nil
                            }
                        }
                    }
                }
                .navigationTitle(initial.markerId == nil ? "Add marker" : "Edit marker")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { markerDraft = nil } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") { saveMarker(binding.wrappedValue) }
                    }
                }
            }
        }
    }

    private func editMarker(_ marker: RawDataSessionStore.Event?, in session: RawDataSessionStore.Session) {
        let currentMs = session.endedAtMs ?? Int64(Date().timeIntervalSince1970 * 1_000)
        markerDraft = MarkerDraft(sessionId: session.id, markerId: marker?.markerId,
                                  at: Date(timeIntervalSince1970: Double(marker?.atMs ?? currentMs) / 1_000),
                                  type: marker?.markerType?.lowercased() ?? "moment", text: marker?.text ?? "")
    }

    private func saveMarker(_ draft: MarkerDraft) {
        if let markerId = draft.markerId {
            store.updateMarker(sessionId: draft.sessionId, markerId: markerId,
                               at: draft.at, type: draft.type, text: draft.text)
        } else {
            store.addMarker(sessionId: draft.sessionId, at: draft.at, type: draft.type, text: draft.text)
        }
        markerDraft = nil
    }

    private func start() {
        guard live.rawCollectorReady, let session = store.start(deviceId: model.ble.deviceId) else { return }
        _ = model.ble.startGroundTruthRawCapture(sessionId: session.id)
    }

    private func stop() async {
        await model.ble.stopGroundTruthRawCapture()
        store.stop()
        await refreshImuCoverage()
    }

    private func export(_ session: RawDataSessionStore.Session) async {
        guard let end = session.endedAtMs else { return }
        exportingId = session.id
        let bounds = Self.fullSecondBounds(fromMs: session.startedAtMs, toMs: end)
        let from = bounds?.from ?? 1, to = bounds?.to ?? 0
        let segments = bounds.map {
            ImuSessionFileStore.shared.exportSegments(session.id, from: $0.from, to: $0.to)
        } ?? []
        let history = bounds == nil ? Data("stream,unix_s,v1,v2,v3,v4\n".utf8)
            : await model.ble.groundTruthHistoryCSV(deviceId: session.deviceId, from: from, to: to)
        let sensorAvailable = !segments.isEmpty || history.split(separator: 0x0A).count > 1
        var entries = store.exportEntries(for: session, sensorAvailable: sensorAvailable)
        entries.append(.init(name: "history-sensors.csv", data: history))
        // A live capture can only produce its first complete one-second frame after startup.
        // Historical windows must still cover the exact requested start.
        let firstImuTs = segments.map(\.startTs).min().flatMap { $0 <= from + 1 ? $0 : nil }
        let coverageFrom = session.capturedStartedAtMs == nil ? from : max(from, firstImuTs ?? from)
        let imuComplete = Self.covers(segments, from: coverageFrom, to: to)
        let coverage: [String: Any] = [
            "requested_start_ts": from, "requested_end_ts": to,
            "required_start_ts": coverageFrom,
            "startup_seconds": max(0, coverageFrom - from),
            "complete": imuComplete,
            "segments": segments.map { ["file": $0.name, "start_ts": $0.startTs, "end_ts": $0.endTs,
                                         "sample_count": $0.sampleCount] }
        ]
        if let data = try? JSONSerialization.data(withJSONObject: coverage, options: [.prettyPrinted, .sortedKeys]) {
            entries.append(.init(name: "imu-coverage.json", data: data))
        }
        for segment in segments { entries.append(.init(name: "imu/\(segment.name)", data: segment.data)) }
        let result = await FileExport.exportBundle(entries: entries,
                                                    suggestedName: "noop-5mg-raw-\(session.id).zip")
        if result == nil { exportError = "The export file could not be created or shared." }
        else {
            store.markExported(session.id)
        }
        exportingId = nil
    }

    private func delete(_ session: RawDataSessionStore.Session) async {
        guard session.endedAtMs != nil else { return }
        guard store.removeMetadata(session.id) else {
            deleteError = "The captured data could not be deleted. The session was kept so you can retry."
            return
        }
        imuCoverage[session.id] = nil
    }

    private func deleteAll() async {
        for session in store.sessions where !session.active { await delete(session) }
    }

    private func refreshImuCoverage() async {
        for session in store.sessions {
            guard let end = session.endedAtMs,
                  let bounds = Self.fullSecondBounds(fromMs: session.startedAtMs, toMs: end) else { continue }
            let stats = ImuSessionFileStore.shared.stats(session.id, from: bounds.from, to: bounds.to)
            let first = stats.firstTs.flatMap { $0 <= Int64(bounds.from + 1) ? Int($0) : nil }
            let from = session.capturedStartedAtMs == nil ? bounds.from : max(bounds.from, first ?? bounds.from)
            let expected = max(0, bounds.to - from + 1)
            let bytes = ByteCountFormatter.string(fromByteCount: stats.bytes, countStyle: .file)
            let readiness = expected > 0 && stats.coveredSeconds == expected ? "ready" : "incomplete"
            imuCoverage[session.id] = "\(stats.coveredSeconds)/\(expected) s · \(bytes) · \(readiness)"
        }
    }

    private static func time(_ ms: Int64) -> String {
        Date(timeIntervalSince1970: Double(ms) / 1_000)
            .formatted(Date.FormatStyle(date: .omitted, time: .shortened)
                .locale(AppClock.formattingLocale))   // #1821
    }

    static func fullSecondBounds(fromMs: Int64, toMs: Int64) -> (from: Int, to: Int)? {
        let from = Int((fromMs + 999) / 1_000), to = Int(toMs / 1_000) - 1
        return from <= to ? (from, to) : nil
    }

    static func markerCurrentTime(session: RawDataSessionStore.Session?, now: Date) -> Date {
        session?.endedAtMs.map { Date(timeIntervalSince1970: Double($0) / 1_000) } ?? now
    }

    private static func range(_ session: RawDataSessionStore.Session) -> String {
        let start = Date(timeIntervalSince1970: Double(session.startedAtMs) / 1_000)
        let date = start.formatted(date: .numeric, time: .omitted)
        let end = session.endedAtMs.map(time) ?? "…"
        return "\(date) · \(time(session.startedAtMs))–\(end)"
    }

    private static func markerLabel(_ type: String?) -> LocalizedStringKey {
        switch type?.lowercased() {
        case "start": "Start"
        case "end": "End"
        case RawDataSessionStore.setStartMarkerType: "Start set"
        case RawDataSessionStore.setEndMarkerType: "End set"
        case "issue": "Issue"
        default: "Moment"
        }
    }

    private static func covers(_ chunks: [ImuSessionFileStore.ExportSegment], from: Int, to: Int) -> Bool {
        var cursor = from
        for chunk in chunks.sorted(by: { $0.startTs < $1.startTs }) {
            let start = chunk.startTs, end = chunk.endTs
            if chunk.sampleCount < (end - start + 1) * ImuSessionFileStore.sampleRate { continue }
            if start > cursor { return false }
            if end >= cursor { cursor = end + 1 }
            if cursor > to { return true }
        }
        return cursor > to
    }
}


private struct SavedSensorSignalPreview: View {
    let sessionID: String
    let startMs: Int64
    let endMs: Int64
    @State private var offset = 0.0
    @State private var signal: ImuSessionFileStore.SignalSecond?

    private var start: Int64 { (startMs + 999) / 1_000 }
    private var end: Int64 { endMs / 1_000 - 1 }
    private var selected: Int64 { start + Int64(offset.rounded()) }
    private var selection: String { "\(sessionID)/\(start)/\(end)" }

    var body: some View {
        VStack(alignment: .leading, spacing: NoopMetrics.space2) {
            if end > start {
                Slider(value: $offset, in: 0...Double(end - start), step: 1) {
                    Text("Recorded time")
                }
            }
            SensorSignalPreview(signal: signal, second: end >= start ? selected : nil)
        }
        .task(id: selection) {
            let latest = ImuSessionFileStore.shared.signalSecond(sessionID, from: start, to: end)
            offset = Double((latest?.timestamp ?? start) - start)
            signal = latest
        }
        .onChangeCompat(of: selected) { second in
            signal = ImuSessionFileStore.shared.signalSecond(sessionID, from: second, to: second)
        }
    }
}

private struct SensorSignalPreview: View {
    let signal: ImuSessionFileStore.SignalSecond?
    var second: Int64? = nil

    private var colors: [Color] { [StrandPalette.accent, StrandPalette.effortColor, StrandPalette.restColor] }

    var body: some View {
        if let timestamp = second ?? signal?.timestamp {
            Text(Date(timeIntervalSince1970: TimeInterval(timestamp)).formatted(date: .omitted, time: .standard))
                .font(StrandFont.caption).foregroundStyle(StrandPalette.textSecondary)
        }
        if let signal {
            HStack(spacing: NoopMetrics.space3) {
                ForEach(Array(["X", "Y", "Z"].enumerated()), id: \.offset) { index, axis in
                    Text(verbatim: axis).font(StrandFont.captionNumber).foregroundStyle(colors[index])
                }
            }
            trace("Accelerometer (g)", columns: signal.columns, firstAxis: 0, scale: Whoop5RawImu.accelScale)
            trace("Gyroscope (°/s)", columns: signal.columns, firstAxis: 3, scale: Whoop5RawImu.gyroScale)
        } else {
            Text("No motion samples for this second").font(StrandFont.subhead)
                .foregroundStyle(StrandPalette.textSecondary)
        }
    }

    private func trace(_ title: LocalizedStringKey, columns: [Int16], firstAxis: Int, scale: Double) -> some View {
        let count = Whoop5RawImu.sampleCount
        let peak = columns[(firstAxis * count)..<((firstAxis + 3) * count)].map { abs(Double($0)) * scale }.max() ?? scale
        let limit = max(scale, peak)
        return VStack(alignment: .leading, spacing: NoopMetrics.space1) {
            Text(title).font(StrandFont.subhead).foregroundStyle(StrandPalette.textPrimary)
            Canvas { context, size in
                let midY = size.height / 2
                let baseline = Path { path in
                    path.move(to: CGPoint(x: 0, y: midY))
                    path.addLine(to: CGPoint(x: size.width, y: midY))
                }
                context.stroke(baseline, with: .color(StrandPalette.hairline))
                for axis in 0..<3 {
                    let values = columns[((firstAxis + axis) * count)..<((firstAxis + axis + 1) * count)]
                    let path = Path { path in
                        for (index, value) in values.enumerated() {
                            let point = CGPoint(x: size.width * CGFloat(index) / CGFloat(count - 1),
                                                y: midY - CGFloat(Double(value) * scale / limit) * midY)
                            if index == 0 { path.move(to: point) } else { path.addLine(to: point) }
                        }
                    }
                    context.stroke(path, with: .color(colors[axis]), lineWidth: NoopMetrics.hairlineWidth)
                }
            }
            .frame(height: NoopMetrics.space8 * 2)
            .accessibilityHidden(true)
        }
    }
}
