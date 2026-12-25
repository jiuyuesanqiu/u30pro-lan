// Offline checks for both versions of the pinned LAN handshake.
import CryptoKit
import Foundation

let cert = Data(repeating: 0x61, count: 32)
let token = Data(repeating: 0xee, count: 32)
let legacy = cert.base64EncodedString()
let code = "u30lan:1:" + legacy + ":" + token.base64EncodedString()
let enrollment = Enrollment(" \n" + code + "\n")
precondition(enrollment?.token == token && enrollment?.certificate == cert)
precondition(Enrollment(legacy)?.certificate == cert && Enrollment(legacy)?.token == nil)
for invalid in ["", "u30lan:1::", code + ":", "https://" + code, String(code.dropLast()),
                code.replacingOccurrences(of: ":1:", with: ":2:"), "u30lan:1:\(legacy):AAAA"] {
    precondition(Enrollment(invalid) == nil)
}

let challenge = Data(repeating: 0x21, count: 32)
let key = P256.Signing.PrivateKey()
func checkProof(_ expected: Data?) throws {
    let frame = try U30Profile.proof(challenge, key: key, token: expected)
    var cursor = 0
    func field() -> Data {
        let length = Int(frame[cursor]) * 256 + Int(frame[cursor + 1])
        cursor += 2
        defer { cursor += length }
        return frame.subdata(in: cursor..<(cursor + length))
    }
    if let expected {
        precondition(field().isEmpty)
        precondition(field() == expected)
    }
    let presented = try P256.Signing.PublicKey(derRepresentation: field())
    precondition(presented.derRepresentation == key.publicKey.derRepresentation)
    let signature = try P256.Signing.ECDSASignature(derRepresentation: field())
    precondition(presented.isValidSignature(signature, for: challenge))
    precondition(cursor == frame.count)
}
try checkProof(nil)
try checkProof(token)
print("Pairing format, legacy proof and enrollment proof passed.")

// Exercise the real Android gateway verifier using ephemeral offline data.
let output = URL(fileURLWithPath: CommandLine.arguments[1])
try U30Profile.proof(challenge, key: key, token: token).write(to: output.appendingPathComponent("enroll"))
try U30Profile.proof(challenge, key: key).write(to: output.appendingPathComponent("reconnect"))
let hash = Data(SHA256.hash(data: token)).base64EncodedString()
try Data(hash.utf8).write(to: output.appendingPathComponent("pairing.sha256"))
