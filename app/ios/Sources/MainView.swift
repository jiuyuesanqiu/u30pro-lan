import SwiftUI

struct MainView: View {
    @EnvironmentObject private var model: LanModel
    @ObservedObject var link: U30Link
    @State private var showingNotice = false
    @State private var showingServiceResult = false

    private var presentingCall: Bool { link.inCall || link.state == "ring" }

    var body: some View {
        TabView(selection: $model.tab) {
            NavigationStack { CallsView() }
                .tabItem { Label("通话记录", systemImage: "clock.fill") }.tag(LanModel.Tab.calls)
            Group {
                // Expose only one set of keys to VoiceOver during calls.
                if presentingCall { Color.clear } else { DialView() }
            }.tabItem { Label("拨号", systemImage: "circle.grid.3x3.fill") }.tag(LanModel.Tab.dial)
            NavigationStack { MessagesView() }
                .tabItem { Label("短信", systemImage: "message.fill") }.tag(LanModel.Tab.messages)
        }
        .sheet(isPresented: $model.showingDevice) {
            ConnectView()
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        // An incoming call must also appear while the device sheet dismisses.
        // Rendering it above the tabs avoids competing modal presentations.
        .allowsHitTesting(!presentingCall)
        .accessibilityHidden(presentingCall)
        .opacity(presentingCall ? 0 : 1)
        .overlay {
            if presentingCall {
                ActiveCallView().ignoresSafeArea(.keyboard)
            }
        }
        .onChange(of: link.state) { _, state in
            if state == "ring" {
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            }
        }
        .confirmationDialog(model.serviceConfirmation
                            ? "通过 U30 Pro 发送服务码 \(model.destination)？"
                            : "通过 U30 Pro 拨打 \(model.destination)？",
                            isPresented: $model.verifyingCall, titleVisibility: .visible) {
            if model.serviceConfirmation {
                Button("发送服务码") {
                    let code = model.destination
                    Task { await model.sendService(code) }
                }
            } else {
                Button("拨打") {
                    let destination = model.destination
                    Task { await model.placeCall(destination) }
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            if model.serviceConfirmation {
                Text("服务码可能改变已订业务或产生费用。仅支持单次请求，无法继续交互。")
            }
        }
        .onChange(of: model.serviceResult != nil && !link.inCall && link.state != "ring" &&
                  model.notice.isEmpty && !model.showingDevice, initial: true) { _, visible in
            showingServiceResult = visible
        }
        .alert("服务码结果", isPresented: $showingServiceResult) {
            Button("好") { model.serviceResult = nil }
        } message: {
            Text(model.serviceResult ?? "")
        }
        .onChange(of: !model.notice.isEmpty && !model.showingDevice && !link.inCall && link.state != "ring",
                  initial: true) { _, visible in
            showingNotice = visible
        }
        .alert(model.notice, isPresented: $showingNotice) {
            Button("好") { model.notice = "" }
        }
    }
}
