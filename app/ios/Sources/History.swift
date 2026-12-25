import SwiftUI

private func timestamp(_ ms: Int) -> String {
    let date = Date(timeIntervalSince1970: Double(ms) / 1000)
    let time = date.formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits).locale(Locale(identifier: "zh_CN")))
    if Calendar.current.isDateInToday(date) { return time }
    if Calendar.current.isDateInYesterday(date) { return "昨天" }
    return date.formatted(.dateTime.year().month().day().locale(Locale(identifier: "zh_CN")))
}

private struct Avatar: View {
    var size: CGFloat = 46
    var body: some View {
        Image(systemName: "person.fill")
            .font(.system(size: size * 0.60))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(Color(uiColor: .systemGray2).gradient, in: Circle())
            .accessibilityHidden(true)
    }
}

private struct EmptyHistory: View {
    @EnvironmentObject private var model: LanModel
    let title: String
    let icon: String

    var body: some View {
        ContentUnavailableView {
            Label(title, systemImage: icon)
        } actions: {
            if !model.preview && !model.ready {
                Button(model.deviceLabel) { model.showingDevice = true }
            }
        }
    }
}

struct CallsView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    @State private var missed = false
    @State private var smsPeer: String?
    private var rows: [U30CallRow] { missed ? model.calls.filter { $0.type == 3 } : model.calls }

    private func direction(_ type: Int) -> String {
        switch type {
        case 1: "呼入"
        case 2: "呼出"
        case 3: "未接"
        case 5: "已拒接"
        case 6: "已拦截"
        default: "已转接"
        }
    }

    var body: some View {
        List {
            if link.callsFailed { Label("通话记录同步失败，正在重试", systemImage: "exclamationmark.circle").font(.footnote) }
            ForEach(rows, id: \.id) { row in
                HStack(spacing: 12) {
                    Button { model.requestCall(row.peer) } label: {
                        HStack(spacing: 12) {
                            Avatar()
                            VStack(alignment: .leading, spacing: 4) {
                                Text(row.peer.isEmpty ? "未知号码" : row.peer).font(.headline)
                                    .lineLimit(1).minimumScaleFactor(0.75).foregroundStyle(row.type == 3 ? .red : Color.primary)
                                HStack(spacing: 4) {
                                    Image(systemName: row.type == 2 ? "phone.arrow.up.right.fill" : "phone.arrow.down.left.fill")
                                        .font(.caption)
                                    Text(direction(row.type))
                                    if row.seconds > 0 { Text(String(format: "%d:%02d", row.seconds / 60, row.seconds % 60)) }
                                }.font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer(minLength: 0)
                            Text(timestamp(row.at)).font(.subheadline).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                    }.buttonStyle(.plain).disabled(row.peer.isEmpty).accessibilityHint("回拨")
                    if !row.peer.isEmpty {
                        Button { smsPeer = row.peer } label: {
                            Image(systemName: "message").font(.title3)
                                .frame(width: 44, height: 44).contentShape(Rectangle())
                        }.buttonStyle(.borderless).accessibilityLabel("发短信给 \(row.peer)")
                    }
                }.padding(.vertical, 4)
            }
        }
        .listStyle(.plain)
        .overlay {
            if rows.isEmpty && !link.callsFailed {
                EmptyHistory(title: missed ? "暂无未接来电" : "暂无通话记录", icon: "clock")
            }
        }
        .navigationTitle("通话记录")
        .navigationDestination(item: $smsPeer) { Conversation(peer: $0) }
        .toolbar {
            ToolbarItem(placement: .principal) {
                Picker("通话类型", selection: $missed) {
                    Text("全部").tag(false)
                    Text("未接").tag(true)
                }.pickerStyle(.segmented).frame(width: 174)
            }
        }
    }
}

struct MessagesView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link

    private var latest: [U30InboxRow] {
        var seen = Set<String>()
        return model.inbox.filter { seen.insert($0.peer).inserted }
    }

    var body: some View {
        List {
            if link.inboxFailed { Label("短信同步失败，正在重试", systemImage: "exclamationmark.circle").font(.footnote) }
            ForEach(latest, id: \.peer) { row in
                NavigationLink {
                    Conversation(peer: row.peer)
                } label: {
                    HStack(spacing: 12) {
                        Avatar(size: 50)
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(row.peer.isEmpty ? "未知号码" : row.peer).font(.headline)
                                Spacer()
                                Text(timestamp(row.at)).font(.subheadline).foregroundStyle(.secondary)
                            }
                            Text((row.type == 5 ? "发送失败 · " : "") + row.body)
                                .lineLimit(2).font(.subheadline).foregroundStyle(.secondary)
                        }
                    }.padding(.vertical, 6)
                }
            }
        }
        .listStyle(.plain)
        .overlay {
            if model.inbox.isEmpty && !link.inboxFailed { EmptyHistory(title: "暂无短信", icon: "message") }
        }
        .navigationTitle("短信")
        .toolbar {
            NavigationLink { Conversation(peer: nil) } label: { Label("写短信", systemImage: "square.and.pencil") }
        }
    }
}

private struct Conversation: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
    let peer: String?
    @State private var recipient = ""
    @State private var draft = ""
    @State private var result = ""
    @State private var confirm = false
    @State private var sentTo: String?
    private var target: String { peer ?? sentTo ?? recipient }
    private var messages: [U30InboxRow] {
        guard peer != nil || sentTo != nil else { return [] }
        return model.inbox.filter { $0.peer == target }.reversed()
    }

    var body: some View {
        VStack {
            if peer == nil && sentTo == nil {
                HStack {
                    Text("收件人").foregroundStyle(.secondary)
                    TextField("手机号码", text: $recipient).keyboardType(.phonePad).disabled(model.sending)
                }.padding(.horizontal)
                Divider()
            }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 6) {
                        if let first = messages.first {
                            Text(Date(timeIntervalSince1970: Double(first.at) / 1000), format: .dateTime.month().day().hour().minute())
                                .font(.caption).foregroundStyle(.secondary).padding(.bottom, 6)
                        }
                        ForEach(messages, id: \.id) { row in
                            bubble(row).id(row.id)
                        }
                    }.padding()
                }
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: messages.last?.id, initial: true) { _, id in
                    if let id { proxy.scrollTo(id, anchor: .bottom) }
                }
            }
            if !result.isEmpty { Text(result).font(.footnote).foregroundStyle(.secondary) }
            HStack(alignment: .bottom, spacing: 4) {
                TextField("短信", text: $draft, axis: .vertical).lineLimit(1...6)
                    .padding(.leading, 14).padding(.vertical, 10)
                    .disabled(model.sending)
                Button {
                    if model.preview { result = "体验模式不会发送短信。"; return }
                    guard model.ready else { model.showingDevice = true; return }
                    confirm = true
                } label: {
                    if model.sending { ProgressView().frame(width: 44, height: 44) }
                    else { Image(systemName: "arrow.up.circle.fill").font(.system(size: 30)).frame(width: 44, height: 44) }
                }.accessibilityLabel("发送")
                    .disabled(model.sending || model.submittingService || target.isEmpty || draft.isEmpty)
            }.overlay(RoundedRectangle(cornerRadius: 23).stroke(Color(uiColor: .separator), lineWidth: 0.7))
                .padding(.horizontal, 16).padding(.bottom, 8)
        }
        .navigationTitle(peer == nil && sentTo == nil ? "新短信" : (target.isEmpty ? "未知号码" : target))
        .navigationBarTitleDisplayMode(.inline).toolbar(.hidden, for: .tabBar)
        .navigationBarBackButtonHidden(model.sending)
        .onChange(of: link.state) { _, state in if state == "ring" { confirm = false } }
        .confirmationDialog("向 \(target) 发送短信？", isPresented: $confirm, titleVisibility: .visible) {
            Button("发送") {
                let number = target, body = draft
                Task {
                    result = ""
                    do {
                        try await model.send(peer: number, body: body)
                        if draft == body { draft = "" }
                        sentTo = number
                        result = "已提交运营商，送达状态未知。"
                    } catch { result = error.localizedDescription }
                }
            }
        }
    }

    private func bubble(_ row: U30InboxRow) -> some View {
        let sent = row.type == 2 || row.type == 5
        return VStack(alignment: sent ? .trailing : .leading, spacing: 6) {
            Text(row.body).textSelection(.enabled).padding(.vertical, 10).padding(.horizontal, 14)
                .foregroundStyle(sent ? .white : Color.primary)
                .background(sent ? Color(uiColor: .systemBlue) : Color(uiColor: .systemGray5), in: RoundedRectangle(cornerRadius: 19))
            if row.type == 5 { Text("发送失败").font(.caption).foregroundStyle(.red) }
        }
        .padding(sent ? .leading : .trailing, 48).frame(maxWidth: .infinity, alignment: sent ? .trailing : .leading)
    }
}
