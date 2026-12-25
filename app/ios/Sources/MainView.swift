import SwiftUI

struct MainView: View {
    @EnvironmentObject private var model: LanModel
    @ObservedObject var link: U30Link
    @State private var showingNotice = false

    var body: some View {
        ZStack {
            if model.paired || model.preview {
                VStack(spacing: 0) {
                    if model.preview {
                        HStack {
                            Label("离线体验", systemImage: "eye").font(.subheadline.weight(.medium))
                            Spacer()
                            Button("退出体验") { model.disconnect() }.font(.subheadline.bold()).frame(minHeight: 44)
                        }.padding(.horizontal, 20).background(Color.lagoon.opacity(0.08))
                    }
                    TabView(selection: $model.tab) {
                        NavigationStack { DialView() }
                            .tabItem { Label("拨号", systemImage: "circle.grid.3x3.fill") }.tag(0)
                        NavigationStack { CallsView() }
                            .tabItem { Label("通话记录", systemImage: "clock") }.tag(1)
                        NavigationStack { MessagesView() }
                            .tabItem { Label("短信", systemImage: "message") }.tag(2)
                        NavigationStack { DeviceView() }
                            .tabItem { Label("设备", systemImage: "wifi.router") }.tag(3)
                    }
                }
            } else {
                ConnectView()
            }
        }
        .fullScreenCover(isPresented: .constant(link.inCall || link.state == "ring")) {
            ActiveCallView().interactiveDismissDisabled()
        }
        .onChange(of: !model.notice.isEmpty && !link.inCall && link.state != "ring", initial: true) { _, visible in
            showingNotice = visible
        }
        .alert(model.notice, isPresented: $showingNotice) {
            Button("好") { model.notice = "" }
        }
    }
}

private struct DeviceView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    @State private var confirm = false

    var body: some View {
        List {
            Section {
                HStack(spacing: 16) {
                    Image(systemName: "wifi.router").font(.title).foregroundStyle(Color.lagoon)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("U30 Pro").font(.title3.bold())
                        Text(model.status).foregroundStyle(.secondary)
                    }
                }.padding(.vertical, 10)
                if case .number(let number) = model.sim { LabeledContent("本机号码", value: number) }
                LabeledContent("网关", value: "192.168.0.1")
                if !model.preview && link.state.isEmpty {
                    Button("重新连接") { link.retry() }
                }
            } footer: {
                Text("请保持应用在前台以接收来电。不能用于紧急呼叫。")
            }
            if !model.preview {
                Section {
                    DisclosureGroup("配对信息") {
                        ForEach(["本机公钥", "网关证书"], id: \.self) { title in
                            VStack(alignment: .leading, spacing: 8) {
                                Text(title).font(.headline)
                                Text(title == "本机公钥" ? model.fingerprint : model.certificate)
                                    .font(.system(.footnote, design: .monospaced)).textSelection(.enabled)
                            }
                        }
                    }
                    Button("移除此设备", role: .destructive) { confirm = true }.disabled(model.sending)
                }
            } else {
                Text("体验模式不会连接设备、拨打电话或发送短信。")
            }
        }.navigationTitle("设备")
        .confirmationDialog("将清除本机的连接设置和同步记录。网关上的授权和记录会保留。",
                            isPresented: $confirm, titleVisibility: .visible) {
            Button("移除此设备", role: .destructive) { model.disconnect() }
        }
    }
}
