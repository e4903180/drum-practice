import Foundation
import DrumCore

/// Same layout as Android: Documents/songs/<id>/{chart.json, backing.wav, drums.wav, title.txt}
struct Song: Identifiable, Hashable {
    let id: String
    let title: String
    let dir: URL
    var chartURL: URL { dir.appendingPathComponent("chart.json") }
    var backingURL: URL { dir.appendingPathComponent("backing.wav") }
    var drumsURL: URL { dir.appendingPathComponent("drums.wav") }

    func loadChart() throws -> Chart {
        try Chart.companion.fromJson(text: String(contentsOf: chartURL, encoding: .utf8))
    }
}

final class SongStore: ObservableObject {
    @Published private(set) var songs: [Song] = []
    private let root: URL

    init() {
        root = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("songs")
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        reload()
    }

    func reload() {
        let dirs = (try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        songs = dirs.filter { FileManager.default.fileExists(atPath: $0.appendingPathComponent("chart.json").path) }
            .map { d in
                let title = (try? String(contentsOf: d.appendingPathComponent("title.txt"), encoding: .utf8)) ?? d.lastPathComponent
                return Song(id: d.lastPathComponent, title: title, dir: d)
            }
            .sorted { $0.title.lowercased() < $1.title.lowercased() }
    }

    func create(title: String) -> Song {
        let id = UUID().uuidString
        let dir = root.appendingPathComponent(id)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try? title.write(to: dir.appendingPathComponent("title.txt"), atomically: true, encoding: .utf8)
        return Song(id: id, title: title, dir: dir)
    }

    func save(_ chart: Chart, for song: Song) {
        try? chart.toJson().write(to: song.chartURL, atomically: true, encoding: .utf8)
    }

    func delete(_ song: Song) {
        try? FileManager.default.removeItem(at: song.dir)
        reload()
    }
}
