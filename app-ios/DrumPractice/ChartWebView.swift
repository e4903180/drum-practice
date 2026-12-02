import SwiftUI
import WebKit

/// alphaTab chart from the shared web/chart.html. Calls are queued until the page loads.
final class ChartController: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    let webView: WKWebView
    var onBeatTapped: ((Int) -> Void)?
    private var ready = false
    private var pending: [String] = []

    override init() {
        let config = WKWebViewConfiguration()
        webView = WKWebView(frame: .zero, configuration: config)
        super.init()
        // chart.html calls window.DrumBridge.onBeatTapped(tick): map it to a message handler.
        let shim = """
        window.DrumBridge = {
          onBeatTapped: t => window.webkit.messageHandlers.drum.postMessage({tap: t}),
          onRendered: n => {}
        };
        """
        config.userContentController.addUserScript(WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        config.userContentController.add(self, name: "drum")
        webView.navigationDelegate = self
        if let url = Bundle.main.url(forResource: "chart", withExtension: "html", subdirectory: "web") {
            webView.loadFileURL(url, allowingReadAccessTo: url.deletingLastPathComponent())
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        ready = true
        pending.forEach { webView.evaluateJavaScript($0) }
        pending.removeAll()
    }

    func userContentController(_ c: WKUserContentController, didReceive message: WKScriptMessage) {
        if let body = message.body as? [String: Any], let t = body["tap"] as? NSNumber {
            onBeatTapped?(t.intValue)
        }
    }

    private func js(_ code: String) {
        if ready { webView.evaluateJavaScript(code) } else { pending.append(code) }
    }

    func render(_ tex: String) {
        let data = try! JSONSerialization.data(withJSONObject: [tex])
        let arg = String(data: data, encoding: .utf8)!.dropFirst().dropLast()
        js("renderTex(\(arg))")
    }
    func setTick(_ tick: Int32) { js("setTick(\(tick))") }
    func setLoopBars(_ a: Int?, _ b: Int?) {
        if let a, let b { js("setLoop(\(a), \(b))") } else { js("setLoop(0, null)") }
    }
}

struct ChartWebView: UIViewRepresentable {
    let controller: ChartController
    func makeUIView(context: Context) -> WKWebView { controller.webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
