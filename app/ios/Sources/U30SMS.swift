import Foundation

enum U30SendError: LocalizedError, Equatable {
    case unavailable, invalid, failed, partial, uncertain
    var errorDescription: String? {
        switch self {
        case .unavailable: "U30 未连接或正忙，短信未发送"
        case .invalid: "请检查收件人号码和内容，长短信最多 10 段"
        case .failed: "U30 发送失败"
        case .partial: "部分短信可能已发出，请先核对记录"
        case .uncertain: "发送结果未确认，请先核对短信记录，勿重复发送"
        }
    }

    static func from(_ status: String) -> Self? {
        switch status {
        case "sent": nil
        case "invalid": .invalid
        case "busy", "nosim", "unavailable": .unavailable
        case "failed": .failed
        case "partial": .partial
        default: .uncertain
        }
    }
}

enum U30SMS {
    static func packet(id: String, peer: String, text: String) throws -> Data {
        guard UUID(uuidString: id) != nil, id == id.lowercased(),
              peer.range(of: #"^[+]?[0-9]{3,20}$"#, options: .regularExpression) != nil,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              text.utf16.count <= 670 else { throw U30SendError.invalid }
        return ["post:" + id, peer, text].reduce(into: Data()) {
            $0.append(U30Profile.field(Data($1.utf8)))
        }
    }
}
