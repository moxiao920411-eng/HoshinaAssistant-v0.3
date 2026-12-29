import Foundation

struct ChatMessage: Codable, Identifiable, Equatable {
    let id: UUID
    let role: String
    let content: String
    let date: Date

    init(role: String, content: String) {
        id = UUID()
        self.role = role
        self.content = content
        date = Date()
    }
}

struct ChatRequest: Encodable {
    struct Turn: Encodable {
        let role: String
        let content: String
    }
    let user_id = 1
    let message: String
    let history: [Turn]
    let user_profile: String?
    let client_time: String
    let ai_name: String?
    let ai_model: String?
    let role_prompt: String?
    let voice_mode: Bool
}

struct ChatResponse: Decodable {
    let response: String
    let agents_used: [String]?
    let mode: String?
    let route_reason: String?
}

struct AgentInfo: Decodable, Identifiable {
    let key: String
    let name: String
    let description: String
    var id: String { key }
}

struct AppSettings: Codable {
    var baseURL = ""
    var aiName = "Hoshina"
    var aiModel = "deepseek-r1:8b"
    var rolePrompt = "如果記憶中有相關資料，優先回答記憶中的內容。回答不超過30個字。"
    var manualMemory = ""
    var autoMemory = ""
    var rememberFacts = false
    var speakReplies = false
    var cloudTTS = true
    var darkMode = false
    var speechLanguage = "zh-TW"

    var profile: String? {
        let parts = [manualMemory.trimmed, rememberFacts ? autoMemory.trimmed : ""].filter { !$0.isEmpty }
        return parts.isEmpty ? nil : parts.joined(separator: "\n\n")
    }

    mutating func remember(_ message: String) {
        guard rememberFacts else { return }
        let patterns = [#"(?:我叫|我的名字是|叫我)\s*[^，。,.!?\s]{1,24}"#, #"(?:我喜歡|我偏好|我習慣|我不喜歡|我討厭)\s*[^，。,.!?]{2,48}"#, #"(?i)(?:I like|I prefer|My name is)\s+[^,.!?]{1,48}"#]
        var facts = autoMemory.components(separatedBy: "\n").filter { !$0.isEmpty }
        for pattern in patterns {
            guard let regex = try? NSRegularExpression(pattern: pattern) else { continue }
            for match in regex.matches(in: message, range: NSRange(message.startIndex..., in: message)).prefix(4) {
                guard let range = Range(match.range, in: message) else { continue }
                let fact = String(message[range]).trimmed
                if !facts.contains(fact) { facts.append(fact) }
            }
        }
        autoMemory = facts.suffix(100).joined(separator: "\n")
    }
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var nonempty: String? { trimmed.isEmpty ? nil : trimmed }
}

enum BackendError: LocalizedError {
    case invalidURL, insecureURL, invalidResponse, http(Int), empty
    var errorDescription: String? {
        switch self {
        case .invalidURL: return "請先在設定輸入有效的後端 URL，例如 http://192.168.1.10:8000/"
        case .insecureURL: return "公開伺服器請使用 HTTPS；HTTP 僅允許本機或區域網路。"
        case .invalidResponse: return "後端回應格式不正確。"
        case .http(let status):
            if status == 503 { return "後端暫時不可用，請確認 Ollama 已啟動。" }
            if status == 504 { return "模型回覆逾時，請稍後再試。" }
            return "後端回應 HTTP \(status)。"
        case .empty: return "AI 沒有回傳內容。"
        }
    }
}

struct BackendClient {
    static func endpoint(_ base: String, _ path: String) throws -> URL {
        guard let components = URLComponents(string: base.trimmed),
              let scheme = components.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = components.host?.lowercased(), !host.isEmpty,
              components.user == nil, components.password == nil,
              components.query == nil, components.fragment == nil,
              let url = components.url else { throw BackendError.invalidURL }
        if scheme == "http" && !isLocal(host) { throw BackendError.insecureURL }
        return url.appendingPathComponent(path)
    }

    private static func isLocal(_ host: String) -> Bool {
        if host == "localhost" || host == "::1" || host == "[::1]" || host.hasSuffix(".local") { return true }
        let parts = host.split(separator: ".").compactMap { Int($0) }
        guard parts.count == 4, parts.allSatisfy({ (0...255).contains($0) }) else { return false }
        return parts[0] == 10 || parts[0] == 127 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && (16...31).contains(parts[1])) ||
            (parts[0] == 169 && parts[1] == 254)
    }

    private func fetch(_ request: URLRequest) async throws -> Data {
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw BackendError.invalidResponse }
        guard (200..<300).contains(http.statusCode) else { throw BackendError.http(http.statusCode) }
        return data
    }

    private func post<T: Encodable>(_ body: T, base: String, path: String) async throws -> Data {
        var request = URLRequest(url: try Self.endpoint(base, path), timeoutInterval: 180)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(body)
        return try await fetch(request)
    }

    func chat(_ request: ChatRequest, base: String) async throws -> ChatResponse {
        let data = try await post(request, base: base, path: "chat")
        let result = try JSONDecoder().decode(ChatResponse.self, from: data)
        guard !result.response.trimmed.isEmpty else { throw BackendError.empty }
        return result
    }

    func agents(base: String) async throws -> [AgentInfo] {
        let request = URLRequest(url: try Self.endpoint(base, "agents"), timeoutInterval: 15)
        return try JSONDecoder().decode([AgentInfo].self, from: await fetch(request))
    }

    func audio(text: String, base: String) async throws -> Data {
        try await post(["text": text], base: base, path: "tts")
    }
}
