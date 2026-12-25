import CryptoKit
import Foundation
import Network
import Combine
import Security

struct U30Profile: Codable, Equatable {
    let id: String
    let certificateSHA256: Data
    var valid: Bool { id == "u30pro" && certificateSHA256.count == 32 }

    static func field(_ bytes: Data) -> Data {
        Data([UInt8(bytes.count >> 8), UInt8(truncatingIfNeeded: bytes.count)]) + bytes
    }

    static func proof(_ nonce: Data, key: P256.Signing.PrivateKey, token: Data? = nil) throws -> Data {
        let prefix = token.map { Data([0, 0]) + field($0) } ?? Data()
        return try prefix + field(key.publicKey.derRepresentation) + field(key.signature(for: nonce).derRepresentation)
    }
}

enum U30Route: String, Codable {
    case hotspot
    var host: NWEndpoint.Host { "192.168.0.1" }

    func parameters(pin: Data) -> NWParameters {
        let tls = NWProtocolTLS.Options()
        sec_protocol_options_set_verify_block(tls.securityProtocolOptions, { _, trust, complete in
            let chain = SecTrustCopyCertificateChain(sec_trust_copy_ref(trust).takeRetainedValue()) as? [SecCertificate]
            guard let leaf = chain?.first else { complete(false); return }
            complete(Data(SHA256.hash(data: SecCertificateCopyData(leaf) as Data)) == pin)
        }, .global())
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        let parameters = NWParameters(tls: tls, tcp: tcp)
        parameters.requiredInterfaceType = .wifi
        return parameters
    }
}

enum U30SIM: Equatable {
    case unavailable, absent, unknown, number(String)

    init(report: String) {
        switch report {
        case "absent": self = .absent
        case "unknown": self = .unknown
        default:
            let digits = report.dropFirst(report.hasPrefix("+") ? 1 : 0).utf8
            guard (7...15).contains(digits.count), digits.allSatisfy({ (48...57).contains($0) }),
                  digits.contains(where: { $0 != 48 }) else { self = .unavailable; return }
            self = .number(report)
        }
    }


}

/// A recent idle observation is a display and routing hint, never a live line.
struct U30StatusCache {
    private struct Entry: Codable {
        let scope: Data
        let route: U30Route
        let confirmed: Date
    }

    private static let storageKey = "u30.lastIdle"
    private static let lifetime: TimeInterval = 5 * 60
    private let defaults: UserDefaults
    private let scope: Data
    private var entry: Entry?

    init(scope: Data, defaults: UserDefaults = .standard) {
        self.scope = scope
        self.defaults = defaults
        if let data = defaults.data(forKey: Self.storageKey),
           let saved = try? JSONDecoder().decode(Entry.self, from: data), saved.scope == scope {
            entry = saved
        }
    }

    func recentRoute(at now: Date) -> U30Route? {
        guard let entry, (0..<Self.lifetime).contains(now.timeIntervalSince(entry.confirmed)) else { return nil }
        return entry.route
    }

    mutating func remember(_ route: U30Route, at date: Date) {
        guard entry?.confirmed != date || entry?.route != route else { return }
        let fresh = Entry(scope: scope, route: route, confirmed: date)
        entry = fresh
        defaults.set(try? JSONEncoder().encode(fresh), forKey: Self.storageKey)
    }

    mutating func clear() {
        entry = nil
        defaults.removeObject(forKey: Self.storageKey)
    }
}

/// One authenticated stream owns both control and audio. Never replay commands after a reconnect.
@MainActor
final class U30Link: ObservableObject {
    @Published private(set) var state = ""
    @Published private(set) var route = U30Route.hotspot
    var event: ((String) -> Void)?
    var simUpdate: ((U30SIM) -> Void)?
    private enum SIMWatch { case off, requested, active, unsupported }
    private var simWatch = SIMWatch.off
    var inbox: (([U30InboxRow]) -> Void)?
    var callHistory: (([U30CallRow]) async -> Bool)?
    private var callSync = U30CallSync()
    private var sending: (id: String, reply: CheckedContinuation<Void, Error>)?
    private var sendTimeout: Task<Void, Never>?
    private var service: (id: String, reply: CheckedContinuation<String, Never>)?
    private var serviceTimeout: Task<Void, Never>?
    private var cursor = 0
    private var nextSync = Date.distantPast
    @Published private(set) var inboxFailed = false
    var audio: ((Data) -> Void)?
    private var connection: NWConnection?
    private var timeout: Task<Void, Never>?
    private var profile: U30Profile?
    private var key: P256.Signing.PrivateKey?
    @Published private var visible = true
    private var pendingWrites = 0
    private let defaults: UserDefaults
    private let start: (NWConnection) -> Void
    private var recent: U30StatusCache?
    private var enrollmentToken: Data?
    @Published private(set) var exhausted = false
    @Published private(set) var callsFailed = false
    private var simAbsent = false
    private var lastControl: Date?

    var checking: Bool { state.isEmpty && recent != nil && !exhausted }
    var recentlyIdle: Bool { checking && recent?.recentRoute(at: .now) != nil }

    // The gateway closes an unresponsive client after six seconds.
    private var responsive: Bool {
        guard let lastControl, case .ready? = connection?.state else { return false }
        return (0..<6).contains(Date.now.timeIntervalSince(lastControl))
    }

    var canDial: Bool { visible && state == "idle" && !simAbsent && responsive && service == nil && sending == nil }
    @Published var inCall = false

    init(defaults: UserDefaults = .standard, start: @escaping (NWConnection) -> Void = { $0.start(queue: .main) }) {
        self.defaults = defaults
        self.start = start
    }

    func configure(_ profile: U30Profile?, secret: Data?, token: Data? = nil) {
        guard !inCall else { return }
        enrollmentToken = token
        callsFailed = false
        nextSync = .distantPast
        recent?.clear()
        recent = nil
        cursor = 0
        inboxFailed = false
        self.profile = profile
        key = secret.flatMap { try? P256.Signing.PrivateKey(rawRepresentation: $0) }
        if let profile, profile.valid, let key {
            let scope = Data(SHA256.hash(data: profile.certificateSHA256 + key.publicKey.derRepresentation))
            recent = U30StatusCache(scope: scope, defaults: defaults)
        }
        exhausted = false
        reset()
        if profile != nil { connect(.hotspot) }
    }

    func refresh(_ foreground: Bool) {
        let returning = foreground && !visible
        visible = foreground
        guard !inCall else { return }
        if !foreground {
            // Let iOS suspend normally. Never tear down a working stream on a scene change.
            if connection == nil { reset() }
            else { rememberIdle() }
            return
        }
        if connection != nil {
            // Duplicate path notifications also arrive during the TLS handshake.
            if state.isEmpty { return }
            if responsive {
                if returning && state == "ring" { event?("ring") }
                return
            }
            rememberIdle()
            reset()
        }
        connect(recent?.recentRoute(at: .now) ?? .hotspot)
    }

    func retry() {
        guard !inCall, state.isEmpty else { return }
        exhausted = false
        reset()
        connect(.hotspot)
    }

    #if DEBUG && targetEnvironment(simulator)
    func simulateCall(_ phase: String) {
        guard profile == nil, connection == nil, CommandLine.arguments.contains("-offlineCallTest") else { return }
        inCall = phase != "ring"
        state = phase
        event?(phase)
    }
    #endif

    func finished() {
        inCall = false
    }

    private func reset() {
        timeout?.cancel()
        finishSMS(error: .uncertain)
        finishService(U30Service.unknown)
        connection?.cancel()
        connection = nil
        lastControl = nil
        simAbsent = false
        pendingWrites = 0
        simWatch = .off
        callSync = U30CallSync()
        simUpdate?(.unavailable)
        state = ""
        if inCall { event?("lost") }
    }

    private func rememberIdle() {
        if state == "idle", !simAbsent, let lastControl { recent?.remember(route, at: lastControl) }
    }

    private func failed(_ c: NWConnection) {
        guard connection === c else { return }
        rememberIdle()
        reset()
        guard visible, connection == nil, profile != nil else { return }
        exhausted = true
        timeout = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(4)) } catch { return }
            self?.connect(.hotspot)
        }
    }

    private func deadline(_ c: NWConnection, milliseconds: Int) {
        timeout?.cancel()
        timeout = Task { [weak self] in
            do { try await Task.sleep(for: .milliseconds(milliseconds)) } catch { return }
            self?.failed(c)
        }
    }

    private func connect(_ path: U30Route) {
        guard visible, connection == nil, let profile, profile.valid, key != nil else { return }
        route = path
        let c = NWConnection(host: path.host, port: 29482, using: path.parameters(pin: profile.certificateSHA256))
        connection = c
        deadline(c, milliseconds: 3500)
        c.stateUpdateHandler = { [weak self, weak c] status in
            Task { @MainActor in
                guard let self, let c, self.connection === c else { return }
                switch status {
                case .ready: self.read(c, count: 32, part: .nonce)
                case .failed: self.failed(c)
                default: break
                }
            }
        }
        start(c)
    }

    func submitService(_ code: String) async -> String {
        let id = UUID().uuidString.lowercased()
        guard canDial, !inCall, let packet = U30Service.packet(code: code, id: id) else {
            return U30Service.unavailable
        }
        return await withCheckedContinuation { reply in
            service = (id, reply)
            serviceTimeout = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(35)) } catch { return }
                guard self?.service?.id == id else { return }
                self?.finishService(U30Service.unknown)
            }
            write(packet)
        }
    }

    private func finishService(_ message: String) {
        guard let pending = service else { return }
        service = nil
        serviceTimeout?.cancel()
        serviceTimeout = nil
        pending.reply.resume(returning: message)
    }

    func submitSMS(peer: String, text: String, id: String) async throws {
        guard canDial, !inCall, sending == nil else {
            throw U30SendError.unavailable
        }
        let packet = try U30SMS.packet(id: id, peer: peer, text: text)
        try await withCheckedThrowingContinuation { reply in
            sending = (id, reply)
            sendTimeout = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(32)) } catch { return }
                self?.finishSMS(error: .uncertain)
            }
            write(packet)
        }
    }

    private func finishSMS(error: U30SendError?) {
        guard let pending = sending else { return }
        sending = nil
        sendTimeout?.cancel()
        nextSync = .distantPast
        if let error { pending.reply.resume(throwing: error) }
        else { pending.reply.resume() }
    }

    private func pollCalls() {
        guard visible, !inCall, service == nil, state == "idle", callHistory != nil,
              let command = callSync.request(now: Date()) else { return }
        send(command)
    }

    private func pollInbox() {
        guard visible, !inCall, service == nil, state == "idle", inbox != nil, Date() >= nextSync else { return }
        nextSync = Date().addingTimeInterval(8)
        send("history:" + String(cursor))
    }

    func consumeSIM(_ message: String) -> Bool {
        if message.hasPrefix("sim:") {
            simWatch = .active
            let sim = U30SIM(report: String(message.dropFirst(4)))
            simAbsent = sim == .absent
            if simAbsent { recent?.clear() }
            simUpdate?(sim)
            return true
        }
        // An older gateway rejects sim? with invalid, or reports its normal nosim state.
        if simWatch == .requested, message == "invalid" {
            simWatch = .unsupported
            return true
        }
        return false
    }

    private enum Part { case nonce, length, control, pcm, inboxLength, inboxBody, callLength, callBody, serviceLength, serviceBody }
    private func read(_ c: NWConnection, count: Int, part: Part) {
        c.receive(minimumIncompleteLength: count, maximumLength: count) { [weak self] data, _, _, error in
            Task { @MainActor in
                guard let self, self.connection === c else { return }
                guard error == nil, let data, data.count == count else { self.failed(c); return }
                self.received(c, data, part)
            }
        }
    }

    private func received(_ c: NWConnection, _ data: Data, _ part: Part) {
        switch part {
        case .nonce:
            guard let key, let proof = try? U30Profile.proof(data, key: key, token: enrollmentToken) else { failed(c); return }
            write(proof)
        case .length:
            let n = Int(data.first!) * 256 + Int(data.last!)
            if n == U30Service.frameType {
                read(c, count: 4, part: .serviceLength)
                return
            }
            if n == 0xffff || n == 0xfffe {
                read(c, count: 4, part: n == 0xfffe ? .callLength : .inboxLength)
                return
            }
            guard n <= 64 else { failed(c); return }
            read(c, count: n == 0 ? 640 : n, part: n == 0 ? .pcm : .control)
            return
        case .serviceLength:
            guard let size = U30Service.payloadSize(data) else { failed(c); return }
            read(c, count: size, part: .serviceBody)
            return
        case .serviceBody:
            guard let reply = U30Service.Reply.decode(data) else { failed(c); return }
            if let id = service?.id, let result = reply.result(for: id) {
                finishService(result)
            }
        case .inboxLength, .callLength:
            let size = data.reduce(0) { ($0 << 8) | Int($1) }
            guard (2...65536).contains(size) else { failed(c); return }
            read(c, count: size, part: part == .callLength ? .callBody : .inboxBody)
            return
        case .callBody:
            guard let page = U30CallRow.page(data, after: callSync.cursor) else { callsFailed = true; break }
            callsFailed = false
            if page.isEmpty { callSync.received(page, now: Date()) }
            else {
                Task { [weak self] in
                    guard let self, self.connection === c,
                          await self.callHistory?(page) == true, self.connection === c else { return }
                    self.callSync.received(page, now: Date())
                }
            }
        case .inboxBody:
            guard let page = try? JSONDecoder().decode([U30InboxRow].self, from: data),
                  page.count <= 24 else { failed(c); return }
            inboxFailed = false
            if let last = page.last, last.id > cursor {
                inbox?(page)
                cursor = last.id
                nextSync = .distantPast
            }
        case .pcm:
            if inCall { audio?(data) }
        case .control:
            lastControl = .now
            let message = String(decoding: data, as: UTF8.self)
            if message == "calls-error" { callsFailed = true }
            if message == "ping" {
                send("pong")
                if simWatch == .off, visible, !inCall, service == nil, state == "idle" || state == "nosim" {
                    simWatch = .requested
                    send("sim?")
                }
                pollCalls()
                pollInbox()
            } else if message == "invalid", service != nil {
                // Legacy gateway: do not let an outstanding call-history poll swallow this reply.
                finishService(U30Service.upgrade)
            } else if consumeSIM(message) || callSync.consume(message) {
                // Independent of the call state and inbox cursor.
            } else if message.hasPrefix("sms:") {
                let parts = message.split(separator: ":")
                if parts.count == 3, String(parts[1]) == sending?.id {
                    finishSMS(error: U30SendError.from(String(parts[2])))
                    pollInbox()
                }
            } else if message == "inbox-error" {
                inboxFailed = true
            } else {
                guard ["idle", "busy", "nosim", "ring", "active", "dialing", "connecting", "ended", "invalid"].contains(message) else {
                    failed(c)
                    return
                }
                if message == "invalid" || (message == "busy" && state == "idle" && inCall) {
                    if inCall { event?(message) }
                    failed(c)
                    return
                }
                enrollmentToken = nil
                state = message
                exhausted = false
                if message == "idle" { rememberIdle() }
                else { recent?.clear() }
                event?(message)
                if message == "idle" {
                    callSync.becameIdle()
                    pollCalls()
                    nextSync = .distantPast
                    pollInbox()
                }
            }
            guard connection === c else { return }
            deadline(c, milliseconds: 6500)
        }
        read(c, count: 2, part: .length)
    }

    func send(_ message: String) { write(U30Profile.field(Data(message.utf8))) }
    @discardableResult
    func microphone(_ data: Data) -> Bool {
        guard inCall, state == "active", connection != nil, pendingWrites < 10 else { return false }
        write(Data([0, 0]) + data)
        return true
    }
    private func write(_ data: Data) {
        guard let c = connection else { return }
        pendingWrites += 1
        c.send(content: data, completion: .contentProcessed { [weak self] error in
            Task { @MainActor in
                guard let self, self.connection === c else { return }
                self.pendingWrites -= 1
                if error != nil { self.failed(c) }
            }
        })
    }
}
