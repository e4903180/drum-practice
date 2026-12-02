import Foundation

/// Talks to pipeline/drumpipe/server.py on the GPU PC.
struct PipelineClient {
    let baseURL: URL
    let token: String

    private func request(_ path: String) -> URLRequest {
        var r = URLRequest(url: baseURL.appendingPathComponent(path))
        if !token.isEmpty { r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        r.timeoutInterval = 120
        return r
    }

    func process(file: URL, into song: Song, status: @escaping (String) -> Void) async throws {
        status("上傳中")
        let boundary = UUID().uuidString
        var r = request("jobs")
        r.httpMethod = "POST"
        r.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        var body = Data()
        body.append("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(file.lastPathComponent)\"\r\nContent-Type: application/octet-stream\r\n\r\n".data(using: .utf8)!)
        body.append(try Data(contentsOf: file))
        body.append("\r\n--\(boundary)--\r\n".data(using: .utf8)!)
        let (data, resp) = try await URLSession.shared.upload(for: r, from: body)
        try check(resp, data)
        let id = (try JSONSerialization.jsonObject(with: data) as? [String: Any])?["id"] as? String ?? ""

        while true {
            let (d, rs) = try await URLSession.shared.data(for: request("jobs/\(id)"))
            try check(rs, d)
            let s = try JSONSerialization.jsonObject(with: d) as? [String: Any] ?? [:]
            switch s["status"] as? String {
            case "done": break
            case "failed": throw NSError(domain: "pipeline", code: 1, userInfo: [NSLocalizedDescriptionKey: "處理失敗：\(s["error"] ?? "")"])
            case "running": status("分離鼓軌與轉錄中"); try await Task.sleep(nanoseconds: 2_000_000_000); continue
            default: status("排隊中"); try await Task.sleep(nanoseconds: 2_000_000_000); continue
            }
            break
        }
        status("下載結果")
        for (kind, dest) in [("chart", song.chartURL), ("backing", song.backingURL), ("drums", song.drumsURL)] {
            let (tmp, rs) = try await URLSession.shared.download(for: request("jobs/\(id)/\(kind)"))
            try check(rs, nil)
            try? FileManager.default.removeItem(at: dest)
            try FileManager.default.moveItem(at: tmp, to: dest)
        }
    }

    private func check(_ resp: URLResponse, _ data: Data?) throws {
        guard let h = resp as? HTTPURLResponse, (200..<300).contains(h.statusCode) else {
            let code = (resp as? HTTPURLResponse)?.statusCode ?? -1
            let text = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
            throw NSError(domain: "pipeline", code: code, userInfo: [NSLocalizedDescriptionKey: "HTTP \(code) \(text)"])
        }
    }
}
