import SwiftUI

private func timestamp(_ ms: Int) -> String {
    let date = Date(timeIntervalSince1970: Double(ms) / 1000)
    let time = date.formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits).locale(Locale(identifier: "zh_CN")))
    if Calendar.current.isDateInToday(date) { return time }
    if Calendar.current.isDateInYesterday(date) { return "昨天 " + time }
    return date.formatted(.dateTime.year().month().day().locale(Locale(identifier: "zh_CN"))) + " " + time
}

struct CallsView: View {
    @EnvironmentObject private var model: LanModel
    @EnvironmentObject private var link: U30Link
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
            ForEach(model.calls, id: \.id) { row in
                Button {
                    model.number = row.peer.hasPrefix("+86") ? String(row.peer.dropFirst(3)) : row.peer
                    model.tab = 0
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: row.type == 2 ? "phone.arrow.up.right" : "phone.arrow.down.left")
                            .font(.title3).frame(width: 42, height: 42)
                            .background((row.type == 3 ? Color.red : Color.lagoon).opacity(0.10), in: Circle())
                            .foregroundStyle(row.type == 3 ? .red : Color.lagoon)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(row.peer.isEmpty ? "未知号码" : row.peer).font(.headline)
                                .foregroundStyle(row.type == 3 ? .red : Color.primary)
                            Text(direction(row.type) + (row.seconds > 0 ? " · " + String(format: "%02d:%02d", row.seconds / 60, row.seconds % 60) : ""))
                                .font(.subheadline).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(timestamp(row.at)).font(.caption).foregroundStyle(.secondary)
                    }.padding(.vertical, 6)
                }.disabled(row.peer.isEmpty).accessibilityHint("填入拨号盘")
            }
        }
        .listStyle(.plain)
        .overlay {
            if model.calls.isEmpty && !link.callsFailed {
                ContentUnavailableView("暂无通话记录", systemImage: "clock", description: Text("连接设备后，通话记录会自动同步。"))
            }
        }.navigationTitle("通话记录")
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
                    VStack(alignment: .leading, spacing: 7) {
                        HStack {
                            Text(row.peer.isEmpty ? "未知号码" : row.peer).font(.headline)
                            Spacer()
                            Text(timestamp(row.at)).font(.caption).foregroundStyle(.secondary)
                        }
                        Text((row.type == 5 ? "发送失败 · " : "") + row.body).lineLimit(2).foregroundStyle(.secondary)
                    }.padding(.vertical, 7)
                }
            }
        }
        .listStyle(.plain)
        .overlay {
            if model.inbox.isEmpty && !link.inboxFailed {
                ContentUnavailableView("暂无短信", systemImage: "message", description: Text("点右上角写短信。"))
            }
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
                    LazyVStack(spacing: 16) {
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
            HStack(alignment: .bottom, spacing: 12) {
                TextField("输入短信", text: $draft, axis: .vertical).lineLimit(1...6)
                    .padding(.horizontal, 14).padding(.vertical, 11)
                    .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 22))
                    .disabled(model.sending)
                Button {
                    if model.preview { result = "体验模式不会发送短信。"; return }
                    confirm = true
                } label: {
                    if model.sending { ProgressView().frame(width: 44, height: 44) }
                    else { Image(systemName: "arrow.up.circle.fill").font(.system(size: 38)).frame(width: 44, height: 44) }
                }.accessibilityLabel("发送")
                    .disabled((!model.preview && !model.ready) || target.isEmpty || draft.isEmpty)
            }.padding(.horizontal, 16).padding(.bottom, 8)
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
                .background(sent ? Color.action : Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 19))
            Text((row.type == 5 ? "发送失败 · " : "") + timestamp(row.at)).font(.caption).foregroundStyle(.secondary)
        }
        .padding(sent ? .leading : .trailing, 48).frame(maxWidth: .infinity, alignment: sent ? .trailing : .leading)
    }
}
