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

// Independently measure the two in-band frequencies over the actual little-endian samples.
func magnitude(_ samples: [Double], at frequency: Int) -> Double {
    var real = 0.0, imaginary = 0.0
    for (index, sample) in samples.enumerated() {
        let angle = 2 * Double.pi * Double(frequency * index) / 16000
        real += sample * cos(angle)
        imaginary += sample * sin(angle)
    }
    return hypot(real, imaginary) * 2 / Double(samples.count)
}
let expected: [(Character, Int, Int)] = [
    ("1", 697, 1209), ("2", 697, 1336), ("3", 697, 1477),
    ("4", 770, 1209), ("5", 770, 1336), ("6", 770, 1477),
    ("7", 852, 1209), ("8", 852, 1336), ("9", 852, 1477),
    ("*", 941, 1209), ("0", 941, 1336), ("#", 941, 1477)
]
var tones = U30DTMF()
let voice = Data(repeating: 0x22, count: 640)
let silence = Data(count: 640)
precondition(!tones.enqueue("A") && !tones.enqueue("+"))
for (key, _, _) in expected { precondition(tones.enqueue(key)) }
for (key, low, high) in expected {
    var samples = [Double]()
    for n in 0..<10 {
        let frame = tones.next(voice, muted: n.isMultiple(of: 2))
        precondition(frame.count == 640)
        if n < 6 {
            precondition(frame != silence && frame != voice)
            for i in stride(from: 0, to: frame.count, by: 2) {
                let sample = UInt16(frame[i]) | UInt16(frame[i + 1]) << 8
                samples.append(Double(Int16(bitPattern: sample)))
            }
        } else { precondition(frame == silence) }
    }
    precondition(samples.count == 1920 && samples.first == 0 && samples.last == 0)
    for hz in [697, 770, 852, 941, 1209, 1336, 1477] {
        let value = magnitude(samples, at: hz)
        precondition(hz == low || hz == high ? (6350...7150).contains(value) : value < 340,
                     "Unexpected magnitude at \(hz) Hz for test key \(key)")
    }
}
precondition(!tones.pendingTone && tones.next(voice, muted: false) == voice)
precondition(tones.next(voice, muted: true) == silence)
for _ in 0..<U30DTMF.capacity { precondition(tones.enqueue("0")) }
precondition(!tones.enqueue("*"))
_ = tones.next(voice, muted: true)
tones.clear()
precondition(tones.next(voice, muted: false) == voice)
precondition(tones.enqueue("#"))
var fresh = U30DTMF()
precondition(fresh.enqueue("#"))
precondition(tones.next(voice, muted: true) == fresh.next(voice, muted: false))
print("All 12 DTMF pairs, timing, muted operation, FIFO bound and call teardown passed.")

let serviceID = "31415926-5358-4979-b238-462643383279"
for code in ["*12#", "#123456#", "*#123456#", "*123#"] {
    precondition(U30Service.valid(code))
    let request = "ussd:\(serviceID):\(code)"
    let packet = U30Service.packet(code: code, id: serviceID)
    precondition(packet == Data([0, UInt8(request.utf8.count)]) + Data(request.utf8))
    precondition(U30DialInput.pasted(code) == code)
}
for invalid in ["", "10086", "*1#", "**21#", "*#06# ", "*123#\n", "#1234567#", "123#", "*1*2#", "*123", "*１２３#", "+86*123#"] {
    precondition(!U30Service.valid(invalid))
    precondition(U30Service.packet(code: invalid, id: serviceID) == nil)
}
precondition(U30DialInput.pasted("+86 (010) 1234-5678") == "01012345678")
precondition(U30DialInput.pasted("10086#") == "10086#")
precondition(U30DialInput.pasted("1*2#") == "1*2#")
precondition(U30DialInput.pasted("  *12#") == nil && U30DialInput.pasted("123;4") == nil)
precondition(U30DialInput.pasted("+86#123#") == nil)
precondition(U30Service.packet(code: "*12#", id: serviceID.uppercased()) == nil)
precondition(U30Service.frameType == 0xfffd)
precondition(U30Service.payloadSize(Data([0, 0, 16, 0])) == 4096)
precondition(U30Service.payloadSize(Data([0, 0, 16, 1])) == nil)
precondition(U30Service.payloadSize(Data([0, 0, 0, 0])) == nil)
precondition(U30Service.payloadSize(Data([1, 2])) == nil)
for status in ["ok", "busy", "invalid", "failed", "timeout", "unavailable", "other"] {
    let payload = try JSONSerialization.data(withJSONObject: ["id": serviceID, "status": status, "body": "查询结果"])
    let reply = U30Service.Reply.decode(payload)
    if status == "other" { precondition(reply == nil); continue }
    precondition(reply?.result(for: UUID().uuidString.lowercased()) == nil)
    let message = reply!.result(for: serviceID)!
    precondition(!message.isEmpty)
    precondition((status == "ok") == (message == "查询结果"))
    if status == "timeout" { precondition(message == U30Service.unknown) }
}
for invalid in [Data(), Data([255, 254]), Data("{}".utf8), Data(repeating: 32, count: 4097)] {
    precondition(U30Service.Reply.decode(invalid) == nil)
}
print("Service-code grammar, paste preservation, USSD packet, length, result and correlation passed.")

try U30Service.packet(code: "*123#", id: serviceID)!.write(to: output.appendingPathComponent("service"))
