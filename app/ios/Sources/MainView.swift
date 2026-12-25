import SwiftUI

struct MainView: View {
    @EnvironmentObject private var model: LanModel
    @ObservedObject var link: U30Link
    @State private var showingNotice = false

    var body: some View {
        TabView(selection: $model.tab) {
            NavigationStack { CallsView() }
                .tabItem { Label("通话记录", systemImage: "clock.fill") }.tag(LanModel.Tab.calls)
            DialView()
                .tabItem { Label("拨号", systemImage: "circle.grid.3x3.fill") }.tag(LanModel.Tab.dial)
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
        .accessibilityHidden(link.inCall || link.state == "ring")
        .overlay {
            if link.inCall || link.state == "ring" {
                ActiveCallView().ignoresSafeArea(.keyboard)
            }
        }
        .onChange(of: link.state) { _, state in
            if state == "ring" {
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            }
        }
        .confirmationDialog("通过 U30 Pro 拨打 \(model.destination)？",
                            isPresented: $model.verifyingCall, titleVisibility: .visible) {
            Button("拨打") {
                let destination = model.destination
                Task { await model.placeCall(destination) }
            }
            Button("取消", role: .cancel) {}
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
