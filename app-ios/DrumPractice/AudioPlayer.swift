import AVFoundation

/// Backing-track player: speed change without pitch change (AVAudioUnitTimePitch)
/// and sample-accurate seeking. Position is in song seconds.
final class AudioPlayer {
    private let engine = AVAudioEngine()
    private let node = AVAudioPlayerNode()
    private let timePitch = AVAudioUnitTimePitch()
    private var file: AVAudioFile?
    private var startOffset: Double = 0   // song time where the current segment starts
    private(set) var isPlaying = false

    init() {
        engine.attach(node)
        engine.attach(timePitch)
        engine.connect(node, to: timePitch, format: nil)
        engine.connect(timePitch, to: engine.mainMixerNode, format: nil)
        try? AVAudioSession.sharedInstance().setCategory(.playback)
    }

    func load(_ url: URL) throws {
        file = try AVAudioFile(forReading: url)
        engine.disconnectNodeOutput(node)
        engine.connect(node, to: timePitch, format: file!.processingFormat)
        try AVAudioSession.sharedInstance().setActive(true)
        try engine.start()
        schedule(from: 0)
    }

    var duration: Double {
        guard let f = file else { return 0 }
        return Double(f.length) / f.processingFormat.sampleRate
    }

    /// Current song time in seconds.
    var position: Double {
        guard let f = file, let nt = node.lastRenderTime, let pt = node.playerTime(forNodeTime: nt) else { return startOffset }
        return startOffset + Double(pt.sampleTime) / f.processingFormat.sampleRate
    }

    var speed: Float {
        get { timePitch.rate }
        set { timePitch.rate = newValue } // pitch unchanged
    }

    func play() { node.play(); isPlaying = true }
    func pause() { node.pause(); isPlaying = false }

    func seek(to seconds: Double) {
        let wasPlaying = isPlaying
        node.stop()
        schedule(from: max(0, min(seconds, duration)))
        if wasPlaying { node.play() }
    }

    private func schedule(from seconds: Double) {
        guard let f = file else { return }
        let sr = f.processingFormat.sampleRate
        let start = AVAudioFramePosition(seconds * sr)
        let count = AVAudioFrameCount(max(0, f.length - start))
        startOffset = seconds
        guard count > 0 else { return }
        node.scheduleSegment(f, startingFrame: start, frameCount: count, at: nil)
    }
}
