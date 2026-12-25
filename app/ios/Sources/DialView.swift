import SwiftUI

struct DialView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    @State private var confirmation = false
    private static let letters = ["", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"]

    var body: some View {
        GeometryReader { proxy in
            let side = max(56, min(84, (proxy.size.width - 100) / 3, (proxy.size.height - 190) / 5))
            ScrollView {
                VStack(spacing: 0) {
                    if !model.preview {
                        Button { model.tab = 3 } label: {
                            Label("U30 Pro · " + model.status, systemImage: model.ready ? "wifi" : "wifi.exclamationmark")
                                .font(.subheadline.weight(.medium)).padding(.horizontal, 14).padding(.vertical, 9)
                                .background(Color.lagoon.opacity(0.09), in: Capsule())
                        }.padding(.top, 12)
                        if link.exhausted || link.state == "nosim" {
                            Text(link.exhausted ? "请连接 U30 Pro 热点，点按上方查看设备" : "请检查 SIM 卡和网关线路设置")
                                .font(.subheadline).foregroundStyle(.secondary).padding(.top, 8)
                        }
                    }
                    Spacer(minLength: 12)
                    Text(model.number.isEmpty ? "输入号码" : model.number)
                        .font(model.number.isEmpty ? .title2 : .system(size: 40, weight: .medium, design: .rounded))
                        .foregroundStyle(model.number.isEmpty ? .secondary : .primary)
                        .lineLimit(1).minimumScaleFactor(0.55).padding(.horizontal)
                        .frame(maxWidth: .infinity, minHeight: 56)
                        .textSelection(.enabled)
                    Spacer(minLength: 14)
                    VStack(spacing: side * 0.16) {
                        ForEach(0..<3) { row in
                            HStack(spacing: side * 0.36) {
                                ForEach(1...3, id: \.self) { column in
                                    digit(row * 3 + column, side: side)
                                }
                            }
                        }
                        HStack(spacing: side * 0.36) {
                            PasteButton(payloadType: String.self) { values in
                                guard let value = values.first else { return }
                                let digits = value.filter { !" ()-\n".contains($0) }
                                guard !digits.isEmpty, digits.count <= 15, digits.utf8.allSatisfy({ (48...57).contains($0) }) else {
                                    model.notice = "请粘贴不带国家代码 +86 的国内号码。"
                                    return
                                }
                                model.number = digits
                            }
                            .labelStyle(.iconOnly).buttonBorderShape(.circle).buttonStyle(.borderless)
                            .frame(width: side, height: side)
                            digit(0, side: side)
                            Button { if !model.number.isEmpty { model.number.removeLast() } } label: {
                                Image(systemName: "delete.left").font(.title2)
                                    .frame(width: side, height: side).contentShape(Circle())
                            }
                            .accessibilityLabel("退格")
                            .disabled(model.number.isEmpty)
                            .simultaneousGesture(LongPressGesture().onEnded { _ in model.number = "" })
                        }
                    }
                    Button {
                        if model.preview { model.notice = "离线体验不会拨打电话。"; return }
                        confirmation = true
                    } label: {
                        Image(systemName: "phone.fill").font(.system(size: side * 0.38))
                            .frame(width: side, height: side)
                            .background(Color.action, in: Circle()).foregroundStyle(.white)
                    }.accessibilityLabel("拨打")
                        .disabled(!model.preview && (!model.ready || model.number.isEmpty))
                        .opacity(!model.preview && (!model.ready || model.number.isEmpty) ? 0.55 : 1)
                        .padding(.top, side * 0.26)
                    Spacer(minLength: 16)
                }.frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .toolbar(.hidden, for: .navigationBar)
        .confirmationDialog("通过 U30 Pro 拨打 \(model.number)？", isPresented: $confirmation, titleVisibility: .visible) {
            Button("拨打") { let peer = model.number; Task { await model.placeCall(peer) } }
        }
        .onChange(of: link.state) { _, state in if state == "ring" { confirmation = false } }
    }

    private func digit(_ digit: Int, side: CGFloat) -> some View {
        Button {
            if model.number.count < 15 { model.number.append(String(digit)) }
        } label: {
            VStack(spacing: -1) {
                Text(String(digit)).font(.system(size: side * 0.43, weight: .regular, design: .rounded))
                if digit != 0 {
                    Text(Self.letters[digit]).font(.system(size: max(10, side * 0.13), weight: .bold))
                        .tracking(1.6).foregroundStyle(.secondary).frame(height: side * 0.18)
                }
            }
            .frame(width: side, height: side)
            .foregroundStyle(Color.primary)
            .background(Color(uiColor: .secondarySystemBackground), in: Circle())
        }.accessibilityLabel(String(digit))
    }
}

struct ActiveCallView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link

    var body: some View {
        VStack(spacing: 18) {
            Spacer()
            Image(systemName: "phone.connection.fill").font(.largeTitle)
                .frame(width: 84, height: 84).background(.white.opacity(0.14), in: Circle())
            Text(model.callTitle).font(.largeTitle.bold()).minimumScaleFactor(0.65)
            if let started = model.started {
                Text(started, style: .timer).monospacedDigit().font(.title2)
            } else { Text(link.inCall && link.state == "idle" ? "正在拨号" : model.status) }
            if !model.notice.isEmpty { Text(model.notice).font(.callout) }
            Spacer()
            if model.started != nil {
                HStack(spacing: 42) {
                    control(model.muted ? "取消静音" : "静音", model.muted ? "mic.slash.fill" : "mic", .white.opacity(0.15)) {
                        model.muted.toggle()
                    }
                    control(model.speaker ? "切换听筒" : "免提", model.speaker ? "speaker.wave.3.fill" : "speaker", .white.opacity(0.15)) {
                        model.toggleSpeaker()
                    }
                }
            }
            HStack(spacing: 68) {
                control(link.inCall ? "挂断" : "拒接", "phone.down.fill", .red) { model.hangup() }
                if !link.inCall && link.state == "ring" {
                    control("接听", "phone.fill", .green) { Task { await model.answer() } }
                }
            }.padding(.vertical, 38)
        }.padding()
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundStyle(.white)
            .background(LinearGradient(colors: [Color.action, Color(red: 0.02, green: 0.12, blue: 0.15)],
                                       startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea())
    }

    private func control(_ title: String, _ icon: String, _ tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Image(systemName: icon).font(.title).frame(width: 70, height: 70).background(tint, in: Circle())
                Text(title).font(.callout)
            }
        }
    }
}
