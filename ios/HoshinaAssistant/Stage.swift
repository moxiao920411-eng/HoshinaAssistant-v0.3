import SwiftUI
import WebKit

struct StageView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var live = false
    @State private var status = ""
    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if live {
                    LiveStage(status: $status)
                } else {
                    VStack(spacing: 16) {
                        AvatarView(size: 180)
                        Text("Hoshina").font(.title.bold()).foregroundStyle(.white)
                        Button("啟動 Live2D 舞台（實驗功能）") { status = ""; live = true }.buttonStyle(.borderedProminent)
                    }
                }
                if live {
                    VStack {
                        Spacer()
                        if !status.isEmpty { Text(status).font(.caption).foregroundStyle(.white).padding(10).background(.black.opacity(0.7), in: Capsule()) }
                        Button("返回靜態角色") { live = false }.buttonStyle(.borderedProminent).padding()
                    }
                }
            }.navigationTitle("角色舞台").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("關閉") { dismiss() } } }
        }
    }
}

/// Serves only the existing bundled Live2D resources, never arbitrary files.
final class StageResourceHandler: NSObject, WKURLSchemeHandler {
    func webView(_ webView: WKWebView, start urlSchemeTask: WKURLSchemeTask) {
        guard let url = urlSchemeTask.request.url, url.host == "assets",
              let root = Bundle.main.resourceURL else {
            urlSchemeTask.didFailWithError(URLError(.badURL)); return
        }
        let components = url.path.split(separator: "/").map(String.init)
        guard let first = components.first, ["stage", "hiyori_pro_zh"].contains(first),
              !components.contains(".."), !components.contains(".") else {
            urlSchemeTask.didFailWithError(URLError(.noPermissionsToReadFile)); return
        }
        let file = components.reduce(root) { $0.appendingPathComponent($1) }.standardizedFileURL
        guard file.path.hasPrefix(root.standardizedFileURL.path + "/"),
              let data = try? Data(contentsOf: file) else {
            urlSchemeTask.didFailWithError(URLError(.fileDoesNotExist)); return
        }
        let mime: String
        switch file.pathExtension.lowercased() {
        case "html": mime = "text/html; charset=utf-8"
        case "js": mime = "application/javascript"
        case "json": mime = "application/json"
        case "png": mime = "image/png"
        case "frag", "vert": mime = "text/plain"
        default: mime = "application/octet-stream"
        }
        guard let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": mime, "Content-Length": String(data.count), "Access-Control-Allow-Origin": "*"]) else {
            urlSchemeTask.didFailWithError(URLError(.badServerResponse)); return
        }
        urlSchemeTask.didReceive(response)
        urlSchemeTask.didReceive(data)
        urlSchemeTask.didFinish()
    }
    func webView(_ webView: WKWebView, stop urlSchemeTask: WKURLSchemeTask) {}
}

struct LiveStage: UIViewRepresentable {
    @Binding var status: String

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(StageResourceHandler(), forURLScheme: "hoshina-assets")
        let view = WKWebView(frame: .zero, configuration: config)
        view.navigationDelegate = context.coordinator
        view.scrollView.isScrollEnabled = false
        view.isOpaque = false
        view.backgroundColor = .black
        if let url = URL(string: "hoshina-assets://assets/stage/index.html") {
            view.load(URLRequest(url: url))
        }
        return view
    }

    func updateUIView(_ uiView: WKWebView, context: Context) { context.coordinator.parent = self }
    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) { uiView.stopLoading(); uiView.navigationDelegate = nil }

    final class Coordinator: NSObject, WKNavigationDelegate {
        var parent: LiveStage
        init(parent: LiveStage) { self.parent = parent }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            decisionHandler(navigationAction.request.url?.scheme == "hoshina-assets" ? .allow : .cancel)
        }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            webView.evaluateJavaScript("typeof window.HoshinaLive2D !== 'undefined'") { [weak self] result, _ in
                DispatchQueue.main.async {
                    self?.parent.status = (result as? Bool) == true ? "" : "舞台尚未初始化；如未顯示角色，請返回靜態角色。"
                }
            }
        }
        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            parent.status = "舞台載入失敗，請返回靜態角色。"
        }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            parent.status = "舞台載入失敗，請返回靜態角色。"
        }
    }
}
