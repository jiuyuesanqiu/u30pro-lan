import SwiftUI

struct DialView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link

    var body: some View {
        GeometryReader { proxy in
            let side = max(54, min(86, (proxy.size.width - 84) / 3.55, (proxy.size.height - 146) / 5.65))
            ScrollView {
                VStack(spacing: 0) {
                    deviceButton.padding(.top, 10)
                    Group {
                        if model.submittingService {
                            ProgressView("正在等待运营商回复…")
                        } else {
                            numberDisplay
                        }
                    }.frame(maxWidth: .infinity, maxHeight: .infinity)
                    VStack(spacing: side * 0.155) {
                        PhoneKeys(side: side) { key in
                            guard model.number.count < 15 else {
                                model.notice = "最多输入 15 位。"
                                return
                            }
                            model.number.append(key)
                        }
                        Button { model.requestCall(model.number) } label: {
                            Image(systemName: "phone.fill")
                                .font(.system(size: side * 0.40))
                                .frame(width: side, height: side)
                                .foregroundStyle(.white).background(Color(uiColor: .systemGreen), in: Circle())
                        }
                        .accessibilityLabel("拨打")
                        .overlay {
                            if !model.number.isEmpty {
                                Button { if !model.number.isEmpty { model.number.removeLast() } } label: {
                                    Image(systemName: "delete.left.fill").font(.system(size: side * 0.31))
                                        .foregroundStyle(Color(uiColor: .secondaryLabel))
                                        .frame(width: side, height: side).contentShape(Circle())
                                }
                                .accessibilityLabel("退格")
                                .simultaneousGesture(LongPressGesture().onEnded { _ in model.number = "" })
                                .offset(x: side * 1.30)
                            }
                        }
                        .padding(.top, side * 0.05)
                    }.disabled(model.submittingService || model.sending)
                    Spacer().frame(height: min(34, max(12, proxy.size.height * 0.04)))
                }
                .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                .padding(.bottom, 2)
            }.scrollBounceBehavior(.basedOnSize)
        }
    }

    private var deviceButton: some View {
        let button = Button { model.showingDevice = true } label: {
            HStack(spacing: 6) {
                Image(systemName: link.exhausted ? "wifi.exclamationmark" : "wifi")
                Text(model.deviceLabel)
                Image(systemName: "chevron.down").font(.caption2.bold()).foregroundStyle(.secondary)
            }
            .font(.subheadline.weight(.medium))
            .foregroundStyle(model.paired && !link.exhausted ? Color.primary : Color(uiColor: .systemBlue))
            .padding(.vertical, 4)
        }.accessibilityIdentifier("device")
        return Group {
            #if compiler(>=6.2)
            if #available(iOS 26, *) {
                button.buttonStyle(.glass)
            } else {
                button.buttonStyle(.bordered).buttonBorderShape(.capsule)
            }
            #else
            button.buttonStyle(.bordered).buttonBorderShape(.capsule)
            #endif
        }
    }

    private var numberDisplay: some View {
        Text(model.number)
            .font(.system(size: 42, weight: .regular))
            .lineLimit(1).minimumScaleFactor(0.54).padding(.horizontal, 22)
            .frame(maxWidth: .infinity, minHeight: 56, maxHeight: .infinity)
            .contentShape(Rectangle())
            .contextMenu {
                Button {
                    guard let digits = U30DialInput.pasted(UIPasteboard.general.string ?? "") else {
                        model.notice = "请粘贴电话号码或完整的服务码。"
                        return
                    }
                    model.number = digits
                } label: { Label("粘贴", systemImage: "doc.on.clipboard") }
                if !model.number.isEmpty {
                    Button { UIPasteboard.general.string = model.number } label: { Label("复制", systemImage: "doc.on.doc") }
                }
            }
            .accessibilityHint("长按粘贴号码")
    }
}

/// The same twelve keys edit the dial string or send tones, never both.
private struct PhoneKeys: View {
    let side: CGFloat
    var inCall = false
    let press: (Character) -> Void
    private static let letters = ["", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"]

    var body: some View {
        VStack(spacing: side * 0.155) {
            ForEach(0..<4) { row in
                HStack(spacing: side * 0.30) {
                    ForEach(0..<3) { column in key(row * 3 + column) }
                }
            }
        }
    }

    private func key(_ index: Int) -> some View {
        let key = U30DTMF.keys[index]
        return Button { press(key) } label: {
            VStack(spacing: -3) {
                if key == "*" {
                    Image(systemName: "asterisk").font(.system(size: side * 0.32, weight: .medium))
                } else {
                    Text(String(key)).font(.system(size: side * (key == "#" ? 0.44 : 0.49)))
                }
                if index < 9 {
                    Text(Self.letters[index]).font(.system(size: max(10, side * 0.14), weight: .semibold))
                        .tracking(1.4).frame(height: side * 0.185)
                }
            }
            .padding(.bottom, index < 9 ? 4 : 0)
            .frame(width: side, height: side)
            .foregroundStyle(inCall ? Color.white : Color.primary)
            .background(inCall ? .white.opacity(0.16) : Color(uiColor: .systemGray5), in: Circle())
        }
        .accessibilityLabel(String(key))
    }
}

struct ActiveCallView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link

    @State private var showingKeys = false

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                Group {
                    if showingKeys && model.keypadAvailable {
                        keypad(size: proxy.size)
                    } else {
                        controls
                    }
                }.frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }.scrollBounceBehavior(.basedOnSize)
        }
        .foregroundStyle(.white)
        .background(LinearGradient(colors: [Color(red: 0.19, green: 0.23, blue: 0.30), .black],
                                   startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea())
        .environment(\.colorScheme, .dark)
        .onChange(of: model.keypadAvailable) { _, available in
            if !available { showingKeys = false }
        }
    }

    private var controls: some View {
        VStack(spacing: 14) {
            Spacer()
            Label("U30 Pro", systemImage: "wifi").foregroundStyle(.secondary)
            Text(model.callTitle).font(.system(size: 38, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.6)
            Group {
                if let started = model.started {
                    Text(started, style: .timer).monospacedDigit()
                } else { Text(link.inCall && link.state == "idle" ? "正在拨号" : model.status) }
            }.font(.title2).foregroundStyle(.secondary)
            if !model.notice.isEmpty { Text(model.notice).font(.callout) }
            Spacer()
            if model.keypadAvailable {
                HStack(spacing: 26) {
                    control("静音", "mic.slash.fill", active: model.muted) { model.muted.toggle() }
                    control("键盘", "circle.grid.3x3.fill") { showingKeys = true }
                    control("免提", "speaker.wave.3.fill", active: model.speaker) { model.toggleSpeaker() }
                }
            }
            HStack(spacing: 84) {
                control(link.inCall ? "挂断" : "拒接", "phone.down.fill", .red) { model.hangup() }
                if !link.inCall && link.state == "ring" {
                    control("接听", "phone.fill", .green) { Task { await model.answer() } }
                }
            }.padding(.vertical, 44)
        }.padding()
    }

    private func keypad(size: CGSize) -> some View {
        let side = max(54, min(84, (size.width - 84) / 3.55, (size.height - 165) / 5.65))
        return VStack(spacing: 12) {
            Spacer(minLength: 16)
            Text(model.callTitle).font(.title2.weight(.semibold)).lineLimit(1)
            if let started = model.started {
                Text(started, style: .timer).monospacedDigit().foregroundStyle(.secondary)
            }
            if !model.toneError.isEmpty { Text(model.toneError).font(.callout) }
            Spacer(minLength: 12)
            PhoneKeys(side: side, inCall: true) { model.pressTone($0) }
            HStack(spacing: side * 0.30) {
                Color.clear.frame(width: side, height: side)
                Button { model.hangup() } label: {
                    Image(systemName: "phone.down.fill")
                        .font(.system(size: side * 0.4))
                        .frame(width: side, height: side)
                        .background(Color.red, in: Circle())
                }.accessibilityLabel("挂断")
                Button("收起") { showingKeys = false }.frame(width: side, height: side)
            }.padding(.top, 8)
            Spacer(minLength: 24)
        }.buttonStyle(.borderless).tint(.white)
    }

    private func control(_ title: String, _ icon: String, _ tint: Color = .white.opacity(0.16),
                         active: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Image(systemName: icon).font(.title).frame(width: 74, height: 74)
                    .foregroundStyle(active ? .black : .white)
                    .background(active ? .white : tint, in: Circle())
                Text(title).font(.callout)
            }
        }.accessibilityAddTraits(active ? .isSelected : [])
    }
}
