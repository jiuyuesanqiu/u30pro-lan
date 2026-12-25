import Foundation

enum U30DialInput {
    static func isSymbolic(_ value: String) -> Bool { value.contains("*") || value.contains("#") }

    static func localNumber(_ input: String) -> String {
        // Never convert invalid MMI or USSD strings into another service or a telephone call.
        guard !isSymbolic(input) else { return input }
        let compact = input.filter { !$0.isWhitespace && !"()-".contains($0) }
        return compact.hasPrefix("+86") ? String(compact.dropFirst(3)) : compact
    }

    static func pasted(_ value: String) -> String? {
        let input = localNumber(value)
        guard (1...15).contains(input.utf8.count),
              input.utf8.allSatisfy({ (48...57).contains($0) || $0 == 42 || $0 == 35 }) else { return nil }
        return input
    }
}

enum U30Service {
    static let frameType = 0xfffd
    static let unknown = "服务码执行结果未知，请先向运营商核实，勿重复发送。"
    static let unavailable = "线路不可用，服务码未发送。"
    static let upgrade = "当前网关不支持服务码，请升级 U30 Pro 网关。"

    static func valid(_ value: String) -> Bool {
        (4...9).contains(value.utf8.count) &&
            value.range(of: #"\A(?:[*#]|[*]#)[0-9]{2,6}#\z"#, options: .regularExpression) != nil
    }

    static func validID(_ value: String) -> Bool {
        guard let uuid = UUID(uuidString: value) else { return false }
        return value == uuid.uuidString.lowercased()
    }

    static func packet(code: String, id: String) -> Data? {
        guard valid(code), validID(id) else { return nil }
        return U30Profile.field(Data("ussd:\(id):\(code)".utf8))
    }

    static func payloadSize(_ header: Data) -> Int? {
        guard header.count == 4 else { return nil }
        let size = header.reduce(0) { ($0 << 8) | Int($1) }
        return (1...4096).contains(size) ? size : nil
    }

    struct Reply: Decodable {
        enum Status: String, Decodable { case ok, busy, invalid, failed, timeout, unavailable }
        let id: String
        let status: Status
        let body: String

        static func decode(_ bytes: Data) -> Self? {
            guard (1...4096).contains(bytes.count), !bytes.contains(0),
                  String(data: bytes, encoding: .utf8) != nil,
                  let value = try? JSONDecoder().decode(Self.self, from: bytes),
                  validID(value.id) else { return nil }
            return value
        }

        func result(for expected: String) -> String? {
            guard id == expected else { return nil }
            switch status {
            case .ok: return body.isEmpty ? "服务码已执行，运营商未返回内容。" : body
            case .busy: return "线路忙，服务码未发送。"
            case .invalid: return "不支持此服务码。"
            case .failed: return "服务码执行失败，请向运营商核实。"
            case .timeout: return U30Service.unknown
            case .unavailable: return U30Service.unavailable
            }
        }
    }
}
