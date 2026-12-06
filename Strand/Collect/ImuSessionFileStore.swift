import Compression
import Foundation

/// Canonical decoded 100 Hz IMU storage: UTC half-hour files with appendable 30-second zlib blocks.
@MainActor
final class ImuSessionFileStore {
    struct Stats { let bytes: Int64; let coveredSeconds: Int; let firstTs: Int64? }
    struct ExportSegment { let name: String; let data: Data; let startTs, endTs: Int; let sampleCount: Int }
    struct SignalSecond {
        let timestamp: Int64
        let columns: [Int16]
    }
    private struct Window: Codable { let id, deviceId: String; let from: Int64; var to: Int64? }
    private struct Record { let ts, receivedAtMs: Int64; let columns: [Int16] }
    static let shared = ImuSessionFileStore()
    static let sampleRate = 100, axes = 6, blockSeconds = 30
    static let segmentSeconds: Int64 = 30 * 60
    private static let payloadBytes = sampleRate * axes * 2
    private static let magic = Data("NOOPIMU2".utf8)
    private let defaults = UserDefaults.standard
    private let key = "imu-session-windows-v1"
    private let directory: URL
    private var seen: [String: Set<Int64>] = [:]
    private var pending: [String: [Record]] = [:]
    #if os(iOS)
    private var protectedSegments = Set<URL>()
    #endif

    private init() {
        let fm = FileManager.default
        let base = (try? fm.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                appropriateFor: nil, create: true)) ?? fm.temporaryDirectory
        directory = base.appendingPathComponent("OpenWhoop/RawImuSessions", isDirectory: true)
        try? fm.createDirectory(at: directory, withIntermediateDirectories: true)
        #if os(iOS)
        try? fm.setAttributes(Self.captureProtection, ofItemAtPath: directory.path)
        #endif
    }

    func start(id: String, deviceId: String, fromMs: Int64) {
        var value = windows().filter { $0.id != id }
        value.append(Window(id: id, deviceId: deviceId, from: fromMs / 1_000, to: nil)); save(value)
        try? FileManager.default.createDirectory(at: sessionDirectory(id), withIntermediateDirectories: true)
    }
    func complete(id: String, toMs: Int64) {
        flushSession(id); var value = windows()
        if let index = value.firstIndex(where: { $0.id == id }) { value[index].to = toMs / 1_000; save(value) }
    }
    func register(id: String, deviceId: String, fromMs: Int64, toMs: Int64) {
        var value = windows().filter { $0.id != id }
        value.append(Window(id: id, deviceId: deviceId, from: fromMs / 1_000, to: toMs / 1_000)); save(value)
        try? FileManager.default.createDirectory(at: sessionDirectory(id), withIntermediateDirectories: true)
    }
    func remove(id: String) {
        pending.keys.filter { $0.hasPrefix("\(id)/") }.forEach { pending[$0] = nil }
        seen.keys.filter { $0.hasPrefix(sessionDirectory(id).path) }.forEach { seen[$0] = nil }
        save(windows().filter { $0.id != id })
    }

    func deleteFiles(_ id: String, removeItem: (URL) throws -> Void = { try FileManager.default.removeItem(at: $0) }) -> Bool {
        flushSession(id); let dir = sessionDirectory(id)
        guard FileManager.default.fileExists(atPath: dir.path) else { return true }
        do { try removeItem(dir); return true } catch { return false }
    }

    func deleteDevice(_ deviceId: String) -> Bool {
        let owned = windows().filter { $0.deviceId == deviceId }.map(\.id)
        guard owned.allSatisfy({ deleteFiles($0) }) else { return false }
        owned.forEach { remove(id: $0) }; return true
    }

    @discardableResult
    func append(deviceId: String, ts: Int64, columns: [Int16], receivedAtMs: Int64) -> Set<String> {
        var writtenSessions = Set<String>()
        for window in windows() where window.deviceId == deviceId && ts >= window.from
            && ts <= (window.to ?? Int64.max) {
            let bucket = Self.bucketStart(ts), url = segmentFile(window.id, bucket)
            var timestamps = seen[url.path] ?? scan(url)
            guard timestamps.insert(ts).inserted else { continue }
            seen[url.path] = timestamps
            let pendingKey = "\(window.id)/\(bucket)"
            pending[pendingKey, default: []].append(Record(ts: ts, receivedAtMs: receivedAtMs, columns: columns))
            if pending[pendingKey]!.count >= Self.blockSeconds { flushKey(pendingKey) }
            writtenSessions.insert(window.id)
        }
        return writtenSessions
    }

    /// The latest recorded second in this window. A single-second request leaves gaps visible.
    func signalSecond(_ id: String, from: Int64, to: Int64) -> SignalSecond? {
        guard from <= to else { return nil }
        let queued = pending.lazy.filter { $0.key.hasPrefix("\(id)/") }.flatMap { $0.value }
            .filter { $0.ts >= from && $0.ts <= to }.max { $0.ts < $1.ts }
        let files = from == to ? [segmentFile(id, Self.bucketStart(from))] : Array(segmentFiles(id).reversed())
        for file in files {
            let timestamps = indexedTimestamps(file)
            guard let latest = timestamps.filter({ $0 >= from && $0 <= to }).max() else { continue }
            if let queued, queued.ts >= latest { return SignalSecond(timestamp: queued.ts, columns: queued.columns) }
            let records = decode((try? Data(contentsOf: file)) ?? Data())
            if let row = records.first(where: { $0.ts == latest }) {
                return SignalSecond(timestamp: row.ts, columns: row.columns)
            }
        }
        return queued.map { SignalSecond(timestamp: $0.ts, columns: $0.columns) }
    }

    #if os(iOS)
    private static let captureProtection: [FileAttributeKey: Any] = [
        .protectionKey: FileProtectionType.completeUntilFirstUserAuthentication
    ]

    /// Repair the directory and existing segments of a session started by an older build.
    func prepareForLockedCapture(_ id: String) {
        let dir = sessionDirectory(id)
        try? FileManager.default.setAttributes(Self.captureProtection, ofItemAtPath: dir.path)
        for file in segmentFiles(id) { prepareSegmentProtection(file) }
    }

    private func prepareSegmentProtection(_ file: URL) {
        guard !protectedSegments.contains(file) else { return }
        if (try? FileManager.default.setAttributes(Self.captureProtection, ofItemAtPath: file.path)) != nil {
            protectedSegments.insert(file)
        }
    }
    #endif

    /// Why `append` stored nothing for strap second `ts`: nil when every session window holding it already
    /// has that second (a history replay of realtime data), otherwise the routing gap — no session for
    /// `deviceId`, or the nearest session window and how far `ts` falls outside it. Reads routing state only.
    /// Kotlin twin: `ImuSessionFileStore.routingGap`.
    func routingGap(deviceId: String, ts: Int64) -> String? {
        let all = windows()
        let owned = all.filter { $0.deviceId == deviceId }
        guard !owned.isEmpty else {
            let owners = Set(all.map(\.deviceId)).sorted().joined(separator: ", ")
            return "no session for strap \(deviceId); sessions belong to \(owners.isEmpty ? "no strap" : owners)"
        }
        if owned.contains(where: { ts >= $0.from && ts <= ($0.to ?? Int64.max) }) { return nil }
        let distance = { (window: Window) -> Int64 in ts < window.from ? window.from - ts : ts - (window.to ?? ts) }
        guard let nearest = owned.min(by: { distance($0) < distance($1) }) else { return nil }
        let window = "\(nearest.from)..\(nearest.to.map { "\($0)" } ?? "open")"
        return ts < nearest.from
            ? "strap time \(ts) is \(nearest.from - ts) s before session window \(window)"
            : "strap time \(ts) is \(ts - (nearest.to ?? ts)) s after session window \(window)"
    }

    func stats(_ id: String, from: Int, to: Int) -> Stats {
        let files = segmentFiles(id)
        let records = pending.filter { $0.key.hasPrefix("\(id)/") }.values.flatMap { $0 }
        var covered = Set(records.map(\.ts).filter { $0 >= from && $0 <= to })
        for file in files { covered.formUnion(indexedTimestamps(file).filter { $0 >= from && $0 <= to }) }
        let disk = files.reduce(Int64(0)) { value, url in
            value + Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        let queued = records.reduce(Int64(0)) { $0 + Int64($1.columns.count * 2 + 20) }
        return Stats(bytes: disk + queued, coveredSeconds: covered.count, firstTs: covered.min())
    }

    func exportSegments(_ id: String, from: Int, to: Int) -> [ExportSegment] {
        flushSession(id)
        let records = Dictionary(grouping: readRecords(id, from: from, to: to, includePending: false), by: \.ts)
            .compactMap { $0.value.first }.sorted { $0.ts < $1.ts }
        return Dictionary(grouping: records) { Self.bucketStart($0.ts) }.sorted { $0.key < $1.key }.compactMap { element in
            let (bucket, rows) = element
            guard let first = rows.first, let last = rows.last else { return nil }
            return ExportSegment(name: "imu-\(Self.utcName(bucket)).imus", data: encode(bucket: bucket, records: rows),
                startTs: Int(first.ts), endTs: Int(last.ts), sampleCount: rows.count * Self.sampleRate)
        }
    }

    private func readRecords(_ id: String, from: Int, to: Int, includePending: Bool) -> [Record] {
        var rows = segmentFiles(id).flatMap { decode((try? Data(contentsOf: $0)) ?? Data()) }
            .filter { $0.ts >= from && $0.ts <= to }
        if includePending { rows += pending.filter { $0.key.hasPrefix("\(id)/") }.values.flatMap { $0 }
            .filter { $0.ts >= from && $0.ts <= to } }
        return rows
    }

    private func encode(bucket: Int64, records: [Record]) -> Data {
        var result = header(bucket)
        for start in stride(from: 0, to: records.count, by: Self.blockSeconds) {
            result.append(block(Array(records[start..<min(start + Self.blockSeconds, records.count)])))
        }
        return result
    }
    private func decode(_ data: Data) -> [Record] {
        guard data.count >= 24, data.prefix(8) == Self.magic else { return [] }
        let bytes = [UInt8](data); var offset = 8
        _ = Int64(bigEndianBytes: bytes, at: offset); offset += 8
        guard int32(bytes, offset) == Self.sampleRate, int32(bytes, offset + 4) == Self.axes else { return [] }
        offset += 8; var result: [Record] = []
        while offset + 12 <= bytes.count {
            let count = int32(bytes, offset), rawSize = int32(bytes, offset + 4), compressedSize = int32(bytes, offset + 8)
            offset += 12
            guard count > 0, count <= Self.blockSeconds, rawSize > 0, compressedSize > 0,
                  offset + compressedSize <= bytes.count,
                  let raw = inflate(Data(bytes[offset..<offset + compressedSize]), size: rawSize) else { break }
            offset += compressedSize; let rawBytes = [UInt8](raw); var rawOffset = 0
            for _ in 0..<count {
                guard rawOffset + 20 + Self.payloadBytes <= rawBytes.count else { break }
                let ts = Int64(bigEndianBytes: rawBytes, at: rawOffset)
                let received = Int64(bigEndianBytes: rawBytes, at: rawOffset + 8)
                let length = int32(rawBytes, rawOffset + 16); rawOffset += 20
                guard length == Self.payloadBytes, rawOffset + length <= rawBytes.count else { break }
                var columns: [Int16] = []; columns.reserveCapacity(Self.sampleRate * Self.axes)
                for index in stride(from: rawOffset, to: rawOffset + length, by: 2) {
                    columns.append(Int16(bitPattern: UInt16(rawBytes[index]) | UInt16(rawBytes[index + 1]) << 8))
                }
                rawOffset += length; result.append(Record(ts: ts, receivedAtMs: received, columns: columns))
            }
        }
        return result
    }

    private func flushSession(_ id: String) {
        for key in pending.keys.filter({ $0.hasPrefix("\(id)/") }) { _ = flushKey(key) }
    }

    func flushDevice(_ deviceId: String) -> Bool {
        let ids = Set(windows().filter { $0.deviceId == deviceId }.map(\.id))
        return pending.keys.filter { ids.contains(String($0.prefix(while: { $0 != "/" }))) }
            .allSatisfy(flushKey)
    }

    @discardableResult
    private func flushKey(_ key: String) -> Bool {
        guard let records = pending[key],
              let tail = key.split(separator: "/").last,
              let bucket = Int64(String(tail)) else { return false }
        let id = String(key.split(separator: "/")[0]), url = segmentFile(id, bucket)
        try? FileManager.default.createDirectory(at: sessionDirectory(id), withIntermediateDirectories: true)
        let fm = FileManager.default
        if !fm.fileExists(atPath: url.path) {
            #if os(iOS)
            fm.createFile(atPath: url.path, contents: header(bucket), attributes: Self.captureProtection)
            #else
            fm.createFile(atPath: url.path, contents: header(bucket))
            #endif
        }
        #if os(iOS)
        prepareSegmentProtection(url)
        #endif
        guard let handle = try? FileHandle(forWritingTo: url) else { return false }
        defer { try? handle.close() }
        var written = 0
        while written < records.count {
            let end = min(written + Self.blockSeconds, records.count)
            let data = block(Array(records[written..<end]))
            guard !data.isEmpty, let offset = try? handle.seekToEnd() else { break }
            do {
                if offset == 0 { try handle.write(contentsOf: header(bucket)) }
                try handle.write(contentsOf: data)
                try handle.synchronize()
                written = end
            } catch {
                try? handle.truncate(atOffset: offset)
                break
            }
        }
        if written == records.count {
            pending[key] = nil
            return true
        }
        pending[key] = Array(records.dropFirst(written))
        return false
    }
    private func header(_ bucket: Int64) -> Data {
        var data = Self.magic; data.appendBigEndian(bucket); data.appendBigEndian(Int32(Self.sampleRate)); data.appendBigEndian(Int32(Self.axes)); return data
    }
    private func block(_ records: [Record]) -> Data {
        var raw = Data()
        for record in records {
            raw.appendBigEndian(record.ts); raw.appendBigEndian(record.receivedAtMs); raw.appendBigEndian(Int32(Self.payloadBytes))
            for value in record.columns { raw.append(UInt8(truncatingIfNeeded: value)); raw.append(UInt8(truncatingIfNeeded: value >> 8)) }
        }
        guard let compressed = deflate(raw) else { return Data() }
        var data = Data(); data.appendBigEndian(Int32(records.count)); data.appendBigEndian(Int32(raw.count))
        data.appendBigEndian(Int32(compressed.count)); data.append(compressed); return data
    }

    private func windows() -> [Window] { defaults.data(forKey: key).flatMap { try? JSONDecoder().decode([Window].self, from: $0) } ?? [] }
    private func save(_ value: [Window]) { defaults.set(try? JSONEncoder().encode(value), forKey: key) }
    private func sessionDirectory(_ id: String) -> URL { directory.appendingPathComponent(id, isDirectory: true) }
    private func segmentFile(_ id: String, _ bucket: Int64) -> URL { sessionDirectory(id).appendingPathComponent("imu-\(Self.utcName(bucket)).imus") }
    private func segmentFiles(_ id: String) -> [URL] { ((try? FileManager.default.contentsOfDirectory(at: sessionDirectory(id), includingPropertiesForKeys: nil)) ?? []).filter { $0.pathExtension == "imus" }.sorted { $0.lastPathComponent < $1.lastPathComponent } }
    private func scan(_ url: URL) -> Set<Int64> { Set(decode((try? Data(contentsOf: url)) ?? Data()).map(\.ts)) }
    private func indexedTimestamps(_ file: URL) -> Set<Int64> {
        if let timestamps = seen[file.path] { return timestamps }
        let timestamps = scan(file)
        if !timestamps.isEmpty { seen[file.path] = timestamps }
        return timestamps
    }
    private static func bucketStart(_ ts: Int64) -> Int64 { ts >= 0 ? ts / segmentSeconds * segmentSeconds : ((ts - segmentSeconds + 1) / segmentSeconds) * segmentSeconds }
    private static func utcName(_ ts: Int64) -> String { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(secondsFromGMT: 0); f.dateFormat = "yyyyMMdd'T'HHmmss'Z'"; return f.string(from: Date(timeIntervalSince1970: TimeInterval(ts))) }
    private func int32(_ bytes: [UInt8], _ offset: Int) -> Int { Int(bytes[offset]) << 24 | Int(bytes[offset + 1]) << 16 | Int(bytes[offset + 2]) << 8 | Int(bytes[offset + 3]) }
    private func deflate(_ input: Data) -> Data? {
        let capacity = input.count + 128
        var compressed = Data(count: capacity)
        let written = compressed.withUnsafeMutableBytes { dst in
            input.withUnsafeBytes { src in
                compression_encode_buffer(dst.bindMemory(to: UInt8.self).baseAddress!, capacity,
                                          src.bindMemory(to: UInt8.self).baseAddress!, input.count,
                                          nil, COMPRESSION_ZLIB)
            }
        }
        guard written > 0 else { return nil }
        // Apple's Compression API emits raw DEFLATE. NOOPIMU2 exports use the zlib wrapper.
        var wrapped = Data([0x78, 0x5E])
        wrapped.append(compressed.prefix(written))
        wrapped.appendBigEndian(Self.adler32(input))
        return wrapped
    }

    private func inflate(_ input: Data, size: Int) -> Data? {
        if input.count > 6, input.first == 0x78,
           let flags = input.dropFirst().first, (0x7800 + Int(flags)) % 31 == 0, flags & 0x20 == 0,
           let output = inflateRaw(Data(input.dropFirst(2).dropLast(4)), size: size),
           input.suffix(4).reduce(UInt32(0), { ($0 << 8) | UInt32($1) }) == Self.adler32(output) {
            return output
        }
        // Read segments created by earlier Apple builds, which wrote raw DEFLATE under the same magic.
        return inflateRaw(input, size: size)
    }

    private func inflateRaw(_ input: Data, size: Int) -> Data? {
        var output = Data(count: size)
        let written = output.withUnsafeMutableBytes { dst in
            input.withUnsafeBytes { src in
                compression_decode_buffer(dst.bindMemory(to: UInt8.self).baseAddress!, size,
                                          src.bindMemory(to: UInt8.self).baseAddress!, input.count,
                                          nil, COMPRESSION_ZLIB)
            }
        }
        return written == size ? output : nil
    }

    private static func adler32(_ bytes: Data) -> UInt32 {
        var a: UInt32 = 1
        var b: UInt32 = 0
        for byte in bytes {
            a = (a + UInt32(byte)) % 65_521
            b = (b + a) % 65_521
        }
        return (b << 16) | a
    }
}

private extension Int64 { init(bigEndianBytes bytes: [UInt8], at offset: Int) { self = bytes[offset..<(offset + 8)].reduce(0) { ($0 << 8) | Int64($1) } } }
private extension Data { mutating func appendBigEndian<T: FixedWidthInteger>(_ value: T) { var value = value.bigEndian; Swift.withUnsafeBytes(of: &value) { append(contentsOf: $0) } } }
