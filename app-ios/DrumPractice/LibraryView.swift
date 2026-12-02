import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @StateObject private var store = SongStore()
    @AppStorage("server") private var server = "http://192.168.1.10:8765"
    @AppStorage("token") private var token = ""
    @State private var importing = false
    @State private var status: String?
    @State private var showSettings = false

    var body: some View {
        NavigationStack {
            List {
                if let status { Text(status).foregroundStyle(.tint) }
                if store.songs.isEmpty {
                    Text("還沒有歌曲。按「+」選一個音檔，會送到你電腦上的處理伺服器分離鼓軌並轉成鼓譜。")
                }
                ForEach(store.songs) { s in
                    NavigationLink(s.title, value: s)
                }
                .onDelete { idx in idx.map { store.songs[$0] }.forEach(store.delete) }
            }
            .navigationTitle("打鼓練習")
            .navigationDestination(for: Song.self) { PracticeView(song: $0, store: store) }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button { showSettings = true } label: { Image(systemName: "gear") } }
                ToolbarItem(placement: .topBarTrailing) { Button { importing = true } label: { Image(systemName: "plus") } }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.audio]) { result in
                guard case .success(let url) = result else { return }
                Task { await process(url) }
            }
            .alert("處理伺服器", isPresented: $showSettings) {
                TextField("網址", text: $server)
                TextField("Token（可留空）", text: $token)
                Button("儲存") {}
            }
        }
    }

    @MainActor
    private func process(_ url: URL) async {
        guard url.startAccessingSecurityScopedResource() else { return }
        defer { url.stopAccessingSecurityScopedResource() }
        guard let base = URL(string: server) else { status = "伺服器網址不正確"; return }
        let song = store.create(title: url.deletingPathExtension().lastPathComponent)
        do {
            try await PipelineClient(baseURL: base, token: token).process(file: url, into: song) { s in
                Task { @MainActor in status = "\(url.lastPathComponent)：\(s)" }
            }
            status = nil
        } catch {
            store.delete(song)
            status = "失敗：\(error.localizedDescription)"
        }
        store.reload()
    }
}
