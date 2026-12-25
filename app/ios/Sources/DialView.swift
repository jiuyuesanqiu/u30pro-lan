import SwiftUI

struct DialView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    private static let letters = ["", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"]

    var body: some View {
        GeometryReader { proxy in
            let side = max(54, min(86, (proxy.size.width - 84) / 3.55, (proxy.size.height - 146) / 5.65))
            ScrollView {
                VStack(spacing: 0) {
                    deviceButton.padding(.top, 10)
                    numberDisplay
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    VStack(spacing: side * 0.155) {
                        ForEach(0..<3) { row in
                            HStack(spacing: side * 0.30) {
                                ForEach(1...3, id: \.self) { column in
                                    digit(row * 3 + column, side: side)
                                }
                            }
                        }
                        digit(0, side: side)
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
                    }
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
                    let digits = LanModel.localNumber(UIPasteboard.general.string ?? "")
                    guard !digits.isEmpty, digits.count <= 15, digits.utf8.allSatisfy({ (48...57).contains($0) }) else {
                        model.notice = "请粘贴国内电话号码。"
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

    private func digit(_ digit: Int, side: CGFloat) -> some View {
        Button {
            if model.number.count < 15 { model.number.append(String(digit)) }
        } label: {
            VStack(spacing: -3) {
                Text(String(digit)).font(.system(size: side * 0.49))
                if digit != 0 {
                    Text(Self.letters[digit]).font(.system(size: max(10, side * 0.14), weight: .semibold))
                        .tracking(1.4).frame(height: side * 0.185)
                }
            }
            .padding(.bottom, digit == 0 ? 0 : 4)
            .frame(width: side, height: side)
            .foregroundStyle(Color.primary)
            .background(Color(uiColor: .systemGray5), in: Circle())
        }.accessibilityLabel(String(digit))
    }
}

struct ActiveCallView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link

    var body: some View {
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
            if model.started != nil {
                HStack(spacing: 46) {
                    control("静音", "mic.slash.fill", active: model.muted) { model.muted.toggle() }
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
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundStyle(.white)
            .background(LinearGradient(colors: [Color(red: 0.19, green: 0.23, blue: 0.30), .black],
                                       startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea())
            .environment(\.colorScheme, .dark)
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
