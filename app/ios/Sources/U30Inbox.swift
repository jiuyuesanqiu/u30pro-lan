import Foundation

struct U30InboxRow: Decodable {
    let id: Int
    let at: Int
    let peer: String
    let body: String
    var type: Int? = nil

}
