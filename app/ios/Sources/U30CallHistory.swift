import Foundation

/// A completed system call, never a dial intent. Android dates use ms, duration uses seconds.
struct U30CallRow: Decodable, Sendable {
    let id, at, seconds, type, modified: Int
    let peer: String

    static func page(_ data: Data, after cursor: Int) -> [Self]? {
        guard data.count <= 65536, let rows = try? JSONDecoder().decode([Self].self, from: data),
              rows.count <= 24 else { return nil }
        var previous = cursor
        for row in rows {
            guard row.id > previous, row.id < 1_000_000_000_000_000_000,
                  (1...253402300799999).contains(row.at), (0...604800).contains(row.seconds),
                  [1, 2, 3, 5, 6, 7].contains(row.type),
                  row.peer.isEmpty || row.peer.range(of: #"^[+]?[0-9]{3,20}$"#, options: .regularExpression) != nil
            else { return nil }
            previous = row.id
        }
        return rows
    }

}

/// Keep call paging separate from SMS. A provider may publish the row after the idle event.
struct U30CallSync {
    private(set) var cursor = 0
    private var next = Date.distantPast
    private var retries = 2
    private var awaiting = false
    private var unsupported = false

    mutating func becameIdle() {
        next = .distantPast
        retries = 2
    }

    mutating func request(now: Date) -> String? {
        guard !unsupported, now >= next else { return nil }
        awaiting = true
        next = now.addingTimeInterval(6)
        return "calls:\(cursor)"
    }

    mutating func consume(_ message: String) -> Bool {
        if message == "invalid" && awaiting {
            unsupported = true // Older gateways reject the extension. Keep voice state intact.
        } else if message != "calls-error" { return false }
        awaiting = false
        return true
    }

    mutating func received(_ page: [U30CallRow], now: Date) {
        awaiting = false
        if let last = page.last { cursor = last.id }
        if page.count == 24 { next = .distantPast }
        else if retries > 0 {
            next = now.addingTimeInterval(retries == 2 ? 1 : 5)
            retries -= 1
        } else { next = now.addingTimeInterval(60) }
    }
}
