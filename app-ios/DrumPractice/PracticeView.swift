import SwiftUI
import DrumCore

private enum Mode { case play, loop, edit }

private let labels: [(Instrument, String)] = [
    (.kd, "大鼓"), (.sd, "小鼓"), (.hh, "Hi-hat"), (.tt, "Tom"), (.cy, "銅鈸"), (.ot, "其他"),
]

/// Same behaviour as Android's PracticeScreen; all decisions come from DrumCore.
struct PracticeView: View {
    let song: Song
    let store: SongStore

    @State private var editor: ChartEditor?
    @State private var session: PracticeSession?
    @State private var chart = ChartController()
    @State private var player = AudioPlayer()
    @State private var mode: Mode = .play
    @State private var speed: Double = 1.0
    @State private var playing = false
    @State private var loopFirst: Double?
    @State private var loopBars: (Int, Int)?
    @State private var editInstrument: Instrument = .sd
    @State private var dirty = false
    @State private var error: String?
    private let tick = Timer.publish(every: 1.0 / 60, on: .main, in: .common).autoconnect()

    var body: some View {
        VStack(spacing: 8) {
            if let error { Text(error).foregroundStyle(.red) }
            ChartWebView(controller: chart)
            controls.padding(.horizontal)
        }
        .navigationTitle(song.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if mode == .edit {
                Button { editor?.undo(); changed() } label: { Image(systemName: "arrow.uturn.backward") }
                    .disabled(!(editor?.canUndo ?? false))
                Button { editor?.redo(); changed() } label: { Image(systemName: "arrow.uturn.forward") }
                    .disabled(!(editor?.canRedo ?? false))
            }
        }
        .onAppear(perform: setUp)
        .onDisappear {
            player.pause()
            if dirty, let c = editor?.chart { store.save(c, for: song) }
        }
        .onReceive(tick) { _ in
            guard playing, let s = session else { return }
            let pos = player.position
            if let to = s.seekIfNeeded(positionSec: pos) { player.seek(to: to.doubleValue) }
            chart.setTick(s.alphaTabTickAt(positionSec: pos))
            if pos >= player.duration { playing = false; player.pause() }
        }
        .onChange(of: speed) { v in
            try? session?.setSpeed(value: v)
            player.speed = Float(v)
        }
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 6) {
            if mode == .edit {
                ScrollView(.horizontal) {
                    HStack { ForEach(labels, id: \.1) { inst, name in
                        Button(name) { editInstrument = inst }
                            .buttonStyle(.bordered).tint(editInstrument == inst ? .accentColor : .gray)
                    } }
                }
                Text("點鼓譜上的位置來新增或刪除這個鼓件").font(.caption)
            }
            if mode == .loop { Text(loopFirst == nil ? "點循環起點的小節" : "再點循環終點的小節").font(.caption) }
            HStack {
                Text("速度 \(Int((speed * 100).rounded()))%").frame(width: 90, alignment: .leading)
                Slider(value: $speed, in: 0.5...1.5, step: 0.05)
            }
            HStack {
                Button { togglePlay() } label: { Image(systemName: playing ? "pause.fill" : "play.fill") }
                    .buttonStyle(.borderedProminent)
                Button("設定循環") { mode = mode == .loop ? .play : .loop; loopFirst = nil }.buttonStyle(.bordered)
                if let (a, b) = loopBars {
                    Button("取消循環 \(a + 1)–\(b)") { session?.clearLoop(); loopBars = nil; chart.setLoopBars(nil, nil) }
                        .buttonStyle(.bordered)
                }
                Button("修正鼓譜") {
                    if mode == .edit, dirty, let c = editor?.chart { store.save(c, for: song); dirty = false }
                    mode = mode == .edit ? .play : .edit
                    render()
                }.buttonStyle(.bordered)
            }
        }
    }

    private func setUp() {
        guard editor == nil else { return }
        do {
            let c = try song.loadChart()
            editor = ChartEditor(initial: c)
            session = PracticeSession(chart: c)
            try player.load(song.backingURL)
            chart.onBeatTapped = { tapped($0) }
            render()
        } catch {
            self.error = "載入失敗：\(error.localizedDescription)"
        }
    }

    private func render() {
        guard let c = editor?.chart else { return }
        chart.render(AlphaTex.shared.render(chart: c, editGrid: mode == .edit))
        if let (a, b) = loopBars { chart.setLoopBars(a, b) }
    }

    private func changed() { dirty = true; render() }

    private func togglePlay() {
        if playing { player.pause() } else {
            if player.position >= player.duration, let s = session { player.seek(to: s.startTime()) }
            player.play()
        }
        playing.toggle()
    }

    private func tapped(_ tick: Int) {
        guard let editor, let session else { return }
        let beat = Double(tick) / Double(PracticeSession.companion.TICKS_PER_BEAT)
        switch mode {
        case .play:
            player.seek(to: max(0, editor.chart.tempoMap.timeAt(beat: beat)))
        case .loop:
            if let first = loopFirst {
                let loop = session.setLoop(a: first, b: beat, snapToBars: true)
                let bpb = Double(editor.chart.beatsPerBar)
                loopBars = (Int(loop.startBeat / bpb), Int(loop.endBeat / bpb))
                chart.setLoopBars(loopBars!.0, loopBars!.1)
                loopFirst = nil
                player.seek(to: max(0, session.startTime()))
                mode = .play
            } else {
                loopFirst = beat
            }
        case .edit:
            _ = editor.toggle(beat: beat, instrument: editInstrument, velocity: 100)
            changed()
        }
    }
}
