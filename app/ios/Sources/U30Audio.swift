import AVFoundation

/// The converter and partial frame belong exclusively to this input tap.
private final class U30Capture: @unchecked Sendable {
    let converter: AVAudioConverter
    var bytes = Data()
    init(_ converter: AVAudioConverter) { self.converter = converter }

    func install(on input: AVAudioInputNode, deliver: @escaping @Sendable (Data) -> Void) {
        input.installTap(onBus: 0, bufferSize: 960, format: converter.inputFormat) { [self] buffer, _ in
            let capacity = Double(buffer.frameLength) * 16000 / buffer.format.sampleRate + 64
            guard let result = AVAudioPCMBuffer(pcmFormat: converter.outputFormat, frameCapacity: UInt32(capacity)) else { return }
            var consumed = false
            let status = converter.convert(to: result, error: nil) { _, flag in
                if consumed { flag.pointee = .noDataNow; return nil }
                consumed = true
                flag.pointee = .haveData
                return buffer
            }
            guard status != .error, let samples = result.int16ChannelData else { return }
            bytes.append(Data(bytes: samples[0], count: Int(result.frameLength) * 2))
            while bytes.count >= 640 {
                deliver(bytes.prefix(640))
                bytes.removeFirst(640)
            }
        }
    }
}

@MainActor
final class U30Audio {
    private let player = AVAudioPlayerNode()
    private let engine = AVAudioEngine()
    private let format = AVAudioFormat(standardFormatWithSampleRate: 16000, channels: 1)!
    private var queued = 0
    private var tapped = false

    func start(deliver: @escaping @Sendable (Data) -> Void) throws {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetoothHFP])
            try session.setActive(true)
            try session.overrideOutputAudioPort(.speaker)
            let input = engine.inputNode
            try input.setVoiceProcessingEnabled(true)
            engine.attach(player)
            engine.connect(player, to: engine.mainMixerNode, format: format)
            let pcm = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: false)!
            let source = input.outputFormat(forBus: 0)
            guard source.sampleRate > 0, source.channelCount > 0,
                  let converter = AVAudioConverter(from: source, to: pcm) else { throw CocoaError(.featureUnsupported) }
            U30Capture(converter).install(on: input, deliver: deliver)
            tapped = true
            try engine.start()
            player.play()
        } catch {
            stop()
            throw error
        }
    }
    func play(_ data: Data) {
        guard queued < 12, data.count == 640, engine.isRunning,
              let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 320) else { return }
        buffer.frameLength = 320
        data.withUnsafeBytes { raw in
            for i in 0..<320 {
                buffer.floatChannelData![0][i] = Float(raw.loadUnaligned(fromByteOffset: i * 2, as: Int16.self)) / 32768
            }
        }
        queued += 1
        player.scheduleBuffer(buffer, completionCallbackType: .dataPlayedBack) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.queued = max(0, self.queued - 1)
            }
        }
    }
    func stop() {
        if tapped { engine.inputNode.removeTap(onBus: 0); tapped = false }
        player.stop()
        engine.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
