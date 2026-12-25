import Foundation

/// The call owns this FIFO. One microphone callback supplies one 20 ms transmission slot.
/// The UI and playback never receive a transcript or a local copy of the tones.
struct U30DTMF {
    static let keys = Array("123456789*0#")
    static let capacity = 16
    private static let rows = [697, 770, 852, 941]
    private static let columns = [1209, 1336, 1477]
    private static let silence = Data(count: 640)
    private var pending: [(low: Int, high: Int)] = []
    private var frame = 0
    var pendingTone: Bool { !pending.isEmpty }

    mutating func enqueue(_ key: Character) -> Bool {
        guard pending.count < Self.capacity, let index = Self.keys.firstIndex(of: key) else { return false }
        pending.append((Self.rows[index / 3], Self.columns[index % 3]))
        return true
    }

    mutating func clear() {
        pending.removeAll()
        frame = 0
    }

    /// Do not mix microphone content into either the tone or its silent interval.
    mutating func next(_ microphone: Data, muted: Bool) -> Data {
        guard let tone = pending.first else { return muted ? Self.silence : microphone }
        defer {
            frame += 1
            if frame == 10 {
                pending.removeFirst()
                frame = 0
            }
        }
        guard frame < 6 else { return Self.silence }

        let omega = 2 * Double.pi / 16_000
        var samples = [Int16]()
        samples.reserveCapacity(320)
        for i in (frame * 320)..<((frame + 1) * 320) {
            let position = Double(i) * omega
            let wave = sin(position * Double(tone.low)) + sin(position * Double(tone.high))
            let edge = min(i, 1919 - i, 80) // 5 ms raised-cosine fades
            let gain = 0.5 - 0.5 * cos(Double.pi * Double(edge) / 80)
            samples.append(Int16((wave * gain * 7000).rounded()).littleEndian)
        }
        return samples.withUnsafeBytes { Data($0) }
    }
}
