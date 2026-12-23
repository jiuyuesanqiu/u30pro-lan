import SwiftUI
import AVFoundation
import Combine
import UIKit

@MainActor
final class LanModel: ObservableObject {
    let link = U30Link()
    @Published var certificate = UserDefaults.standard.string(forKey: "gateway.certificate") ?? ""
    @Published var fingerprint = ""
    @Published var number = ""
    @Published var smsPeer = ""
    @Published var smsBody = ""
    @Published var notice = ""
    @Published var inbox: [U30InboxRow] = []
    @Published var calls: [U30CallRow] = []
    @Published var sim = U30SIM.unavailable
    @Published var confirmSMS = false
    @Published var confirmCall = false
    private var secret: Data?
    private var audio: U30Audio?
    private let startup = U30AudioStartup()

    init() {
        link.event = { [weak self] state in self?.event(state) }
        link.simUpdate = { [weak self] sim in self?.sim = sim }
        link.inbox = { [weak self] rows in
            guard let self else { return }
            for row in rows where !self.inbox.contains(where: { $0.id == row.id }) { self.inbox.append(row) }
        }
        link.callHistory = { [weak self] rows in
            guard let self else { return false }
            for row in rows where !self.calls.contains(where: { $0.id == row.id }) { self.calls.append(row) }
            return true
        }
        link.audio = { [weak self] data in self?.audio?.play(data) }
        do {
            let key = try Pairing.secret()
            secret = key
            fingerprint = try Pairing.fingerprint(key)
        } catch { notice = "无法创建配对密钥：\(error.localizedDescription)" }
        if !certificate.isEmpty { connect() }
    }
    func connect() {
        guard !link.inCall, let secret, let pin = Data(base64Encoded: certificate.trimmingCharacters(in: .whitespacesAndNewlines)), pin.count == 32 else {
            notice = "请输入 32 字节 SHA-256 证书指纹（Base64）。通话期间不能更换配置。"
            return
        }
        let normalized = pin.base64EncodedString()
        if UserDefaults.standard.string(forKey: "gateway.certificate") != normalized {
            inbox.removeAll()
            calls.removeAll()
        }
        UserDefaults.standard.set(normalized, forKey: "gateway.certificate")
        notice = ""
        link.configure(U30Profile(id: "u30pro", certificateSHA256: pin), secret: secret)
        link.refresh(true)
    }
    var status: String {
        switch link.state {
        case "idle": "已连接 · 空闲"
        case "ring": "有来电"
        case "dialing": "拨号中"
        case "connecting": "接通中"
        case "active": "通话中"
        case "busy": "线路忙"
        case "nosim": "SIM 不可用或配置不符"
        case "ended": "通话结束"
        case "invalid": "不支持的号码或操作"
        default: "未连接"
        }
    }
    func dial() async {
        guard link.canDial, !link.inCall, number.range(of: #"^[0-9]{3,15}$"#, options: .regularExpression) != nil else {
            notice = "请检查网关连接及号码"
            return
        }
        guard await AVAudioApplication.requestRecordPermission(), link.canDial, !link.inCall else {
            notice = "麦克风权限未授权或线路不可用"; return
        }
        link.inCall = true
        link.send("dial:" + number)
    }
    func answer() async {
        guard link.state == "ring", !link.inCall,
              await AVAudioApplication.requestRecordPermission(),
              link.state == "ring", !link.inCall else { return }
        link.inCall = true
        link.send("answer")
    }
    func hangup() { link.send("end") }
    private func event(_ state: String) {
        switch state {
        case "active":
            guard link.inCall, audio == nil else { return }
            startup.start(whileActive: { [weak self] in self?.link.state == "active" && self?.link.inCall == true },
                attempt: { [weak self] in
                    guard let self else { return }
                    let engine = U30Audio()
                    try engine.start { [weak self] frame in
                        Task { @MainActor in _ = self?.link.microphone(frame) }
                    }
                    self.audio = engine
                }, failed: { [weak self] in self?.notice = "音频初始化失败，已请求结束通话"; self?.hangup() })
        case "ended", "lost", "idle", "busy", "invalid", "nosim":
            if link.inCall {
                startup.cancel()
                audio?.stop()
                audio = nil
                link.finished()
            }
        default: break
        }
    }
    func sendSMS() async {
        let peer = smsPeer, body = smsBody
        do {
            try await link.submitSMS(peer: peer, text: body, id: UUID().uuidString.lowercased())
            if smsPeer == peer && smsBody == body { smsBody = "" }
            notice = "已提交运营商，不代表对方已收到。"
        } catch { notice = error.localizedDescription }
    }
}

@main
struct U30LANApp: App {
    @StateObject private var model = LanModel()
    @Environment(\.scenePhase) private var scene
    var body: some Scene {
        WindowGroup {
            MainView(model: model, link: model.link)
                .onChange(of: scene) { _, phase in model.link.refresh(phase == .active) }
        }
    }
}

struct MainView: View {
    @ObservedObject var model: LanModel
    @ObservedObject var link: U30Link
    var body: some View {
        TabView {
            NavigationStack {
                Form {
                    Section("线路") {
                        Text(model.status)
                        if case .number(let n) = model.sim { Text(n) }
                    }
                    Section("拨号") {
                        TextField("电话号码", text: $model.number).keyboardType(.phonePad)
                        Button("拨打") { model.confirmCall = true }.disabled(!model.link.canDial || model.link.inCall)
                        if model.link.state == "ring" { Button("接听") { Task { await model.answer() } } }
                        if model.link.inCall || model.link.state == "ring" { Button("结束 / 拒接", role: .destructive) { model.hangup() } }
                    }
                    Section("最近通话") {
                        ForEach(model.calls.reversed(), id: \.id) { row in
                            VStack(alignment: .leading) {
                                Text(row.peer.isEmpty ? "未知号码" : row.peer)
                                Text("\(row.type == 2 ? "呼出" : row.type == 3 ? "未接" : "呼入") · \(row.seconds) 秒")
                                Text(Date(timeIntervalSince1970: Double(row.at) / 1000), style: .date)
                            }
                        }
                    }
                }.navigationTitle("电话")
                .confirmationDialog("拨打 \(model.number)？", isPresented: $model.confirmCall) {
                    Button("确认拨打") { Task { await model.dial() } }
                }
            }.tabItem { Label("电话", systemImage: "phone") }
            NavigationStack {
                Form {
                    Section("写短信") {
                        TextField("收件人", text: $model.smsPeer).keyboardType(.phonePad)
                        TextField("内容", text: $model.smsBody, axis: .vertical).lineLimit(3...8)
                        Button("发送") { model.confirmSMS = true }.disabled(!model.link.canDial || model.link.inCall || model.smsBody.isEmpty)
                    }
                    Section("短信记录") {
                        ForEach(model.inbox.reversed(), id: \.id) { row in
                            VStack(alignment: .leading) {
                                Text(row.peer.isEmpty ? "未知号码" : row.peer).font(.headline)
                                Text(row.type == 2 ? "已发" : row.type == 5 ? "失败" : "收到").font(.caption)
                                Text(row.body)
                                Text(Date(timeIntervalSince1970: Double(row.at) / 1000), style: .date).font(.caption)
                            }
                        }
                    }
                }.navigationTitle("短信")
                .confirmationDialog("向 \(model.smsPeer) 发送短信？", isPresented: $model.confirmSMS) {
                    Button("确认发送") { Task { await model.sendSMS() } }
                }
            }.tabItem { Label("短信", systemImage: "message") }
            NavigationStack {
                Form {
                    Section("设备") {
                        Text("连接 U30 Pro 热点 Wi-Fi（192.168.0.1）")
                        TextField("网关证书 SHA-256（Base64）", text: $model.certificate).textInputAutocapitalization(.never).autocorrectionDisabled()
                        Button("保存并连接") { model.connect() }.disabled(model.link.inCall)
                    }
                    Section("本机配对指纹") {
                        Text(model.fingerprint).textSelection(.enabled)
                        Button("复制公钥指纹") { UIPasteboard.general.string = model.fingerprint }
                        Text("通过可信管理通道把指纹配置到设备。").font(.caption)
                    }
                    Section("状态") { Text(model.status); Text(model.notice) }
                }.navigationTitle("设置")
            }.tabItem { Label("设置", systemImage: "gear") }
        }.safeAreaInset(edge: .top) {
            if !model.notice.isEmpty {
                HStack { Text(model.notice).font(.footnote); Spacer(); Button("关闭") { model.notice = "" } }
                    .padding(8).background(.regularMaterial)
            }
        }
    }
}
