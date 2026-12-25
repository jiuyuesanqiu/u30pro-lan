import SwiftUI
import VisionKit
import AVFoundation

struct ConnectView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    @State private var manual = false
    @State private var scanning = false
    @State private var confirm = false

    var body: some View {
        NavigationStack {
            List {
                if model.preview {
                    Section {
                        Button("退出体验") { model.disconnect() }
                    } header: {
                        Text("体验模式不会连接设备、拨打电话或发送短信。")
                    }
                } else if model.paired {
                    device
                } else if model.pairing {
                    Section {
                        if link.exhausted {
                            Text("无法配对。请检查热点、本地网络权限和网关，或重新生成配对码。")
                            Button("重试") { link.retry() }
                        } else {
                            HStack { ProgressView(); Text("正在验证设备…") }
                        }
                        Button("取消配对", role: .destructive) { model.disconnect() }
                    }
                } else {
                    Section {
                        Button(action: scan) { Label("扫码配对", systemImage: "qrcode.viewfinder") }
                        Button { manual = true } label: { Label("手动输入配对码", systemImage: "keyboard") }
                    } header: {
                        Text("先连接 U30 Pro 热点，再扫描电脑上的配对码。")
                            .font(.subheadline).foregroundStyle(Color(uiColor: .label))
                    }
                    Button("离线体验") { model.showPreview() }
                }
                if !model.notice.isEmpty {
                    Text(model.notice).font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle(model.preview ? "离线体验" : model.paired ? "U30 Pro" : "连接 U30 Pro")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { model.showingDevice = false } label: { Label("关闭", systemImage: "xmark") }
                }
            }
        }
        .onDisappear { if !scanning && !manual { model.notice = "" } }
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
                    .buttonStyle(.borderedProminent).controlSize(.large).padding()
            }
        }
    }

    @ViewBuilder private var device: some View {
        Section {
            LabeledContent("状态", value: model.status)
            if case .number(let number) = model.sim { LabeledContent("本机号码", value: number) }
            LabeledContent("网关", value: "192.168.0.1")
            if link.state.isEmpty { Button("重新连接") { link.retry() } }
        } footer: {
            Text("请保持应用在前台以接收来电。不能用于紧急呼叫。")
        }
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
            Button("移除此设备", role: .destructive) { confirm = true }.disabled(model.sending || model.submittingService)
                .confirmationDialog("将清除本机的连接设置和同步记录。网关上的授权和记录会保留。",
                                    isPresented: $confirm, titleVisibility: .visible) {
                    Button("移除此设备", role: .destructive) { model.disconnect() }
                }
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
