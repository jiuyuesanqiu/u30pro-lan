import Foundation
import Security
import CryptoKit

enum Pairing {
    private static let service = "org.u30lan.client.pairing"
    private static var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: "device-client-key"]
    }
    static func secret() throws -> Data {
        var q = query
        q[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(q as CFDictionary, &result)
        if status == errSecSuccess, let data = result as? Data {
            _ = try P256.Signing.PrivateKey(rawRepresentation: data)
            return data
        }
        guard status == errSecItemNotFound else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
        let data = P256.Signing.PrivateKey().rawRepresentation
        var insert = query
        insert[kSecValueData as String] = data
        insert[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let added = SecItemAdd(insert as CFDictionary, nil)
        guard added == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(added)) }
        return data
    }
    static func fingerprint(_ secret: Data) throws -> String {
        let key = try P256.Signing.PrivateKey(rawRepresentation: secret)
        return Data(SHA256.hash(data: key.publicKey.derRepresentation)).base64EncodedString()
    }
}

/// A pinned certificate, with an optional one-use credential for first enrollment.
/// Never save the enrollment string in preferences or send it before checking TLS.
struct Enrollment {
    let certificate: Data
    let token: Data?

    init?(_ input: String) {
        func digest(_ text: String) -> Data? {
            guard text.count == 44, let data = Data(base64Encoded: text),
                  data.count == 32, data.base64EncodedString() == text else { return nil }
            return data
        }
        let value = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if let pin = digest(value) {
            certificate = pin
            token = nil
            return
        }
        let parts = value.components(separatedBy: ":")
        guard parts.count == 4, parts[0] == "u30lan", parts[1] == "1",
              let pin = digest(parts[2]), let credential = digest(parts[3]) else { return nil }
        certificate = pin
        token = credential
    }
}
