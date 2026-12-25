import SwiftUI
import VisionKit
import AVFoundation

extension Color {
    static let lagoon = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark ?
            UIColor(red: 0.26, green: 0.85, blue: 0.76, alpha: 1) :
            UIColor(red: 0, green: 124/255, blue: 113/255, alpha: 1)
    })
    static let action = Color(red: 0, green: 124/255, blue: 113/255)
}

struct ActionStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.headline)
            .frame(maxWidth: .infinity, minHeight: 54)
            .foregroundStyle(.white)
            .background(Color.action, in: RoundedRectangle(cornerRadius: 17))
            .opacity(configuration.isPressed ? 0.74 : 1)
    }
}

struct ConnectView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    @State private var manual = false
    @State private var scanning = false

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    Spacer(minLength: 28)
                    ZStack {
                        Circle().fill(Color.lagoon.opacity(0.05))
                        Circle().fill(Color.lagoon.opacity(0.08)).padding(21)
                        Circle().fill(Color.action.gradient).padding(43)
                        Image(systemName: "phone.connection.fill")
                            .font(.system(size: 42, weight: .medium)).foregroundStyle(.white)
                    }
                    .frame(width: 178, height: 178)
                    .accessibilityHidden(true)
                    Text("连接 U30 Pro").font(.largeTitle.bold()).padding(.top, 20)
                    Text("用设备里的 SIM 卡打电话、收发短信")
                        .foregroundStyle(.secondary).padding(.top, 10)
                    Spacer(minLength: 38)
                    if model.pairing {
                        if link.exhausted {
                            Label("暂时无法配对", systemImage: "wifi.exclamationmark").font(.headline)
                            Text("请确认已连接 U30 Pro 热点，允许访问本地网络，且网关已启动。若配对码已失效，请重新生成。")
                                .foregroundStyle(.secondary).padding(.vertical, 16)
                            Button("重新连接") { link.retry() }.buttonStyle(ActionStyle())
                        } else {
                            ProgressView().controlSize(.large)
                            Text("正在验证设备…").padding(.top)
                        }
                        Button("取消配对") { model.disconnect() }.padding(.vertical, 24)
                    } else {
                        VStack(alignment: .leading, spacing: 22) {
                            instruction("wifi", "连接 U30 Pro 的 Wi-Fi 热点")
                            instruction("qrcode", "扫描电脑上生成的配对二维码")
                        }.padding(.bottom, 36)
                        Button(action: scan) { Label("扫码配对", systemImage: "qrcode.viewfinder") }
                            .buttonStyle(ActionStyle())
                        Button("手动输入配对码") { manual = true }.font(.headline).frame(minHeight: 56)
                        Spacer(minLength: 18)
                        Button("体验界面") { model.showPreview() }
                            .foregroundStyle(.secondary).frame(minHeight: 44)
                    }
                }.padding(.horizontal, 28).padding(.bottom, 16)
                    .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                    .multilineTextAlignment(.center)
            }
        }
        .background(LinearGradient(colors: [Color.lagoon.opacity(0.08), .clear], startPoint: .top, endPoint: .center).ignoresSafeArea())
        .sheet(isPresented: $manual) { ManualEntry() }
        .fullScreenCover(isPresented: $scanning) {
            ZStack(alignment: .bottom) {
                Scanner { code in
                    scanning = false
                    guard let entry = Enrollment(code), entry.token != nil else {
                        model.notice = "请扫描 U30 Pro 的配对二维码。"
                        return
                    }
                    model.connect(entry)
                } onError: {
                    scanning = false
                    model.notice = "相机暂时不可用，请手动输入配对码。"
                }.ignoresSafeArea()
                Button("取消") { scanning = false }
                    .buttonStyle(.borderedProminent).tint(.action).controlSize(.large).padding()
            }
        }
    }

    private func instruction(_ icon: String, _ label: String) -> some View {
        HStack(spacing: 14) {
            Image(systemName: icon).font(.title3.weight(.semibold)).frame(width: 26).foregroundStyle(Color.lagoon)
            Text(label).multilineTextAlignment(.leading)
        }
    }

    private func scan() {
        guard DataScannerViewController.isSupported else {
            model.notice = "此设备不支持扫码，请手动输入配对码。"
            return
        }
        Task {
            guard await AVCaptureDevice.requestAccess(for: .video), DataScannerViewController.isAvailable else {
                model.notice = "请允许相机访问，或手动输入配对码。"
                return
            }
            scanning = true
        }
    }
}

private struct ManualEntry: View {
    @EnvironmentObject private var model: LanModel
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var copied = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField("粘贴配对码或网关证书指纹", text: $code)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button("配对并连接") {
                        guard let entry = Enrollment(code) else { return }
                        code = ""
                        dismiss()
                        model.connect(entry)
                    }.disabled(Enrollment(code) == nil)
                } footer: {
                    Text(code.isEmpty || Enrollment(code) != nil ?
                         "只使用你自己电脑生成的配对码，请勿分享。" : "格式不正确，请复制完整的配对码。")
                }
                Section {
                    DisclosureGroup("旧版网关配对") {
                        Text("先将本机公钥指纹写入网关的 iphone.pin，再在上方粘贴网关证书指纹。")
                        Text(model.fingerprint).font(.system(.footnote, design: .monospaced)).textSelection(.enabled)
                        Button(copied ? "已复制" : "复制本机公钥指纹") {
                            UIPasteboard.general.string = model.fingerprint
                            copied = true
                        }.disabled(model.fingerprint.isEmpty)
                    }
                }
            }
            .navigationTitle("手动配对").navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("取消") { dismiss() } }
            .onAppear { model.loadKey() }
        }
    }
}

private struct Scanner: UIViewControllerRepresentable {
    let received: (String) -> Void
    let onError: () -> Void
    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }
    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])],
                                                isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        do { try scanner.startScanning() } catch { DispatchQueue.main.async { onError() } }
        return scanner
    }
    func updateUIViewController(_ controller: DataScannerViewController, context: Context) {}
    static func dismantleUIViewController(_ controller: DataScannerViewController, coordinator: Coordinator) {
        controller.stopScanning()
    }
    @MainActor final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let parent: Scanner
        var handled = false
        init(parent: Scanner) { self.parent = parent }
        func dataScanner(_ scanner: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            guard !handled, case .barcode(let barcode)? = addedItems.first, let code = barcode.payloadStringValue else { return }
            handled = true
            scanner.stopScanning()
            parent.received(code)
        }
        func dataScanner(_ scanner: DataScannerViewController, becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) {
            if !handled { handled = true; parent.onError() }
        }
    }
}
