import SwiftUI
import AVFoundation

@MainActor
final class LanModel: ObservableObject {
    let link = U30Link()
    @Published private(set) var paired = false
    @Published private(set) var pairing = false
    @Published private(set) var preview = false
    @Published private(set) var fingerprint = ""
    @Published private(set) var certificate = ""
    enum Tab { case calls, dial, messages }
    @Published var tab: Tab = .dial
    @Published var showingDevice = false
    @Published var verifyingCall = false
    private(set) var destination = ""
    @Published var number = ""
    @Published var notice = ""
    @Published private(set) var inbox: [U30InboxRow] = []
    @Published private(set) var calls: [U30CallRow] = []
    @Published private(set) var sim = U30SIM.unavailable
    @Published private(set) var sending = false
    @Published private(set) var callTitle = ""
    @Published private(set) var started: Date?
    @Published var muted = false
    @Published var speaker = true
    @Published private(set) var submittingService = false
    @Published var serviceResult: String?
    @Published private(set) var toneError = ""
    @Published private(set) var ending = false
    private var tones = U30DTMF()
    private var secret: Data?
    private var audio: U30Audio?
    private let startup = U30AudioStartup()
    private var revision = 0
    private static let preference = "gateway.certificate"

    init() {
        link.event = { [weak self] state in self?.event(state) }
        link.simUpdate = { [weak self] sim in self?.sim = sim }
        link.inbox = { [weak self] rows in
            guard let self else { return }
            var known = Set(self.inbox.map(\.id))
            self.inbox.append(contentsOf: rows.filter { known.insert($0.id).inserted })
            self.inbox.sort { $0.at > $1.at }
        }
        link.callHistory = { [weak self] rows in
            guard let self else { return false }
            var known = Set(self.calls.map(\.id))
            self.calls.append(contentsOf: rows.filter { known.insert($0.id).inserted })
            self.calls.sort { $0.at > $1.at }
            return true
        }
        link.audio = { [weak self] data in self?.audio?.play(data) }
        #if DEBUG
        #if targetEnvironment(simulator)
        if CommandLine.arguments.contains("-offlineUITest") { return }
        if CommandLine.arguments.contains("-offlineCallTest") {
            link.simulateCall("ring")
            return
        }
        #endif
        if CommandLine.arguments.contains("-preview") {
            showPreview()
            return
        }
        #endif
        if let saved = UserDefaults.standard.string(forKey: Self.preference),
           let entry = Enrollment(saved), entry.token == nil {
            connect(entry, saved: true)
        }
    }

    func loadKey() {
        guard secret == nil else { return }
        do {
            let key = try Pairing.secret()
            fingerprint = try Pairing.fingerprint(key)
            secret = key
        } catch { notice = "无法读取本机配对密钥，请解锁手机后重试。" }
    }

    func connect(_ entry: Enrollment, saved: Bool = false) {
        guard !preview, !link.inCall, !sending, !submittingService else { return }
        loadKey()
        guard let secret else { return }
        notice = ""
        pairing = !saved
        paired = saved
        certificate = entry.certificate.base64EncodedString()
        link.configure(U30Profile(id: "u30pro", certificateSHA256: entry.certificate), secret: secret, token: entry.token)
        link.refresh(true)
    }

    func disconnect() {
        guard !link.inCall, !sending, !submittingService else { return }
        revision += 1
        serviceResult = nil
        if paired && !preview { UserDefaults.standard.removeObject(forKey: Self.preference) }
        link.configure(nil, secret: nil)
        if !pairing {
            tab = .dial
            number = ""
        }
        showingDevice = false
        notice = ""
        certificate = ""
        paired = false
        pairing = false
        preview = false
        inbox = []
        calls = []
    }

    func showPreview() {
        guard !paired, !pairing else { return }
        showingDevice = false
        preview = true
        notice = ""
        func ago(_ minutes: Int) -> Int { Int(Date().timeIntervalSince1970 - Double(minutes * 60)) * 1000 }
        calls = [
            U30CallRow(id: 3, at: ago(8), seconds: 76, type: 2, modified: 0, peer: "10086"),
            U30CallRow(id: 2, at: ago(45), seconds: 0, type: 3, modified: 0, peer: "01000000000"),
            U30CallRow(id: 1, at: ago(1510), seconds: 32, type: 1, modified: 0, peer: "10010")
        ]
        inbox = [
            U30InboxRow(id: 3, at: ago(5), peer: "10086", body: "本月剩余流量 12.8 GB，通话时长 86 分钟。", type: 1),
            U30InboxRow(id: 2, at: ago(6), peer: "10086", body: "查询余量", type: 2),
            U30InboxRow(id: 1, at: ago(1450), peer: "10010", body: "本月电子账单已生成。", type: 1)
        ]
    }

    var status: String {
        if preview { return "离线体验" }
        switch link.state {
        case "idle": return sim == .absent ? "未检测到 SIM" : "已连接"
        case "ring": return "有来电"
        case "dialing": return "正在拨号"
        case "connecting": return "正在接通"
        case "active": return "通话中"
        case "busy": return "线路忙"
        case "nosim": return "SIM 不可用"
        case "ended": return "通话结束"
        default: return link.exhausted ? "连接中断" : "正在连接"
        }
    }

    var ready: Bool { !preview && link.canDial && !link.inCall && !sending && !submittingService }
    var serviceConfirmation: Bool { U30Service.valid(destination) }
    var keypadAvailable: Bool { link.inCall && link.state == "active" && !ending && !preview }

    var deviceLabel: String {
        if preview { return "离线体验" }
        if !paired && !pairing { return "连接 U30 Pro" }
        if link.exhausted { return "重连" }
        return link.state == "idle" && sim != .absent ? "U30 Pro" : status
    }

    // Only request confirmation while connected. Never queue a call across pairing.
    func requestCall(_ value: String) {
        guard !sending && !submittingService else { return }
        let symbolic = U30DialInput.isSymbolic(value)
        guard !symbolic || U30Service.valid(value) else {
            notice = "服务码仅支持以 *、# 或 *# 开头，后接 2 至 6 位数字和 #。"
            return
        }
        guard !preview else {
            notice = symbolic ? "离线体验不会发送服务码。" : "离线体验不会拨打电话。"
            return
        }
        guard ready else { showingDevice = true; return }
        guard !value.isEmpty else {
            if let previous = calls.first(where: { $0.type == 2 && !$0.peer.isEmpty }) {
                number = U30DialInput.localNumber(previous.peer)
            } else { notice = "请先输入号码。" }
            return
        }
        destination = U30DialInput.localNumber(value)
        verifyingCall = true
    }

    func sendService(_ code: String) async {
        guard ready, U30Service.valid(code) else { return }
        submittingService = true
        if number == code { number = "" }
        destination = ""
        let response = await link.submitService(code)
        submittingService = false
        serviceResult = response
    }

    func pressTone(_ key: Character) {
        guard keypadAvailable else { return }
        toneError = tones.enqueue(key) ? "" : "按键过快，请稍候。"
    }

    func placeCall(_ peer: String) async {
        guard ready else { return }
        guard peer.range(of: #"^(1[3-9][0-9]{9}|10000|10001|10086|10010|0[1-9][0-9]{8,10}|400[0-9]{7})$"#, options: .regularExpression) != nil else {
            notice = "请使用支持的手机、固话或服务号码。此功能不能用于紧急呼叫。"
            return
        }
        let session = revision
        guard await AVAudioApplication.requestRecordPermission() else { notice = "请在系统设置中允许麦克风访问。"; return }
        guard session == revision, ready else { notice = "线路已变化，未拨号。"; return }
        callTitle = peer
        link.inCall = true
        link.send("dial:" + peer)
    }

    func answer() async {
        guard !preview, link.state == "ring", !link.inCall else { return }
        #if DEBUG && targetEnvironment(simulator)
        if CommandLine.arguments.contains("-offlineCallTest") {
            link.simulateCall("active")
            return
        }
        #endif
        guard await AVAudioApplication.requestRecordPermission() else { notice = "请在系统设置中允许麦克风访问。"; return }
        guard link.state == "ring", !link.inCall else { return }
        link.inCall = true
        link.send("answer")
    }

    func hangup() {
        guard !preview, link.inCall || link.state == "ring" else { return }
        if link.inCall {
            ending = true
            stopAudio()
        }
        #if DEBUG && targetEnvironment(simulator)
        if CommandLine.arguments.contains("-offlineCallTest") {
            link.simulateCall("ended")
            return
        }
        #endif
        link.send("end")
    }

    func toggleSpeaker() {
        guard !preview, audio != nil else { return }
        do {
            try AVAudioSession.sharedInstance().overrideOutputAudioPort(speaker ? .none : .speaker)
            speaker.toggle()
        } catch { notice = "无法切换音频输出。" }
    }

    private func stopAudio() {
        tones.clear()
        toneError = ""
        startup.cancel()
        audio?.stop()
        audio = nil
    }

    private func finishCall() {
        stopAudio()
        ending = false
        started = nil
        speaker = true
        muted = false
        link.finished()
    }

    private func event(_ state: String) {
        if state != "idle" { verifyingCall = false }
        if pairing && ["idle", "busy", "nosim", "ring"].contains(state) {
            pairing = false
            paired = true
            showingDevice = false
            UserDefaults.standard.set(certificate, forKey: Self.preference)
        }
        switch state {
        case "ring":
            if link.inCall { finishCall() }
            showingDevice = false
            callTitle = "未知号码"
        case "active":
            guard keypadAvailable, audio == nil else { return }
            started = .now
            #if DEBUG && targetEnvironment(simulator)
            if CommandLine.arguments.contains("-offlineCallTest") { return }
            #endif
            startup.start(whileActive: { [weak self] in self?.keypadAvailable == true },
                attempt: { [weak self] in
                    guard let self else { return }
                    let engine = U30Audio()
                    try engine.start { [weak self, weak engine] frame in
                        Task { @MainActor in
                            // A tap can deliver asynchronously even after teardown or a new call.
                            guard let self, let engine, self.audio === engine, self.keypadAvailable else { return }
                            let hadTone = self.tones.pendingTone
                            let pcm = self.tones.next(frame, muted: self.muted)
                            if !self.link.microphone(pcm), hadTone {
                                self.tones.clear()
                                self.toneError = "网络繁忙，按键可能未送达。"
                            }
                        }
                    }
                    self.audio = engine
                }, failed: { [weak self] in self?.notice = "音频初始化失败，已请求结束通话。"; self?.hangup() })
        case "ended", "lost", "idle", "busy", "invalid", "nosim":
            if link.inCall {
                finishCall()
                if state == "lost" { notice = "连接中断，请核对通话是否已经结束。" }
                if state == "invalid" { notice = "网关拒绝了本次操作。" }
            }
        default: break
        }
    }

    func send(peer: String, body: String) async throws {
        guard ready else { throw U30SendError.unavailable }
        sending = true
        defer { sending = false }
        try await link.submitSMS(peer: peer, text: body, id: UUID().uuidString.lowercased())
    }
}

@main
struct U30LANApp: App {
    @StateObject private var model = LanModel()
    @Environment(\.scenePhase) private var scene

    var body: some Scene {
        WindowGroup {
            MainView(link: model.link)
                .environmentObject(model)
                .environmentObject(model.link)
                .environment(\.locale, Locale(identifier: "zh_CN"))
                .tint(Color(uiColor: .systemBlue))
                .onChange(of: scene) { _, phase in
                    if !model.preview && phase != .inactive { model.link.refresh(phase == .active) }
                }
        }
    }
}
