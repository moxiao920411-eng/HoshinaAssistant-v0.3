import SwiftUI

struct SettingsView: View {
    @ObservedObject var model: ChatModel
    @Environment(\.dismiss) private var dismiss
    @State private var draft = AppSettings()
    @State private var status = ""
    @State private var testing = false
    @State private var agents: [AgentInfo] = []

    var body: some View {
        NavigationStack {
            Form {
                Section("後端連線") {
                    TextField("http://192.168.1.10:8000/", text: $draft.baseURL)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button {
                        testing = true
                        status = ""
                        agents = []
                        Task {
                            defer { testing = false }
                            do {
                                agents = try await BackendClient().agents(base: draft.baseURL)
                                status = "連線成功，找到 \(agents.count) 個 Agent。"
                            } catch { status = error.localizedDescription }
                        }
                    } label: { if testing { ProgressView() } else { Text("測試連線") } }.disabled(testing)
                    if !status.isEmpty { Text(status).font(.footnote) }
                    ForEach(agents) { agent in
                        VStack(alignment: .leading) { Text(agent.name); Text(agent.description).font(.caption).foregroundStyle(.secondary) }
                    }
                    Text("對話與記憶會傳送到你設定的後端。公開伺服器請使用 HTTPS。").font(.caption).foregroundStyle(.secondary)
                }
                Section("AI 人格") {
                    TextField("AI 名稱", text: $draft.aiName)
                    TextField("Ollama 模型", text: $draft.aiModel).textInputAutocapitalization(.never).autocorrectionDisabled()
                    TextField("角色提示詞", text: $draft.rolePrompt, axis: .vertical).lineLimit(3...7)
                }
                Section("本機記憶") {
                    TextField("暱稱、偏好或希望 AI 記住的事", text: $draft.manualMemory, axis: .vertical).lineLimit(3...8)
                    Toggle("自動記憶使用者偏好", isOn: $draft.rememberFacts)
                    if !draft.autoMemory.isEmpty {
                        Text(draft.autoMemory).font(.caption)
                        Button("清除自動記憶", role: .destructive) { draft.autoMemory = "" }
                    }
                }
                Section("語音及顯示") {
                    Toggle("文字聊天自動朗讀", isOn: $draft.speakReplies)
                    Toggle("OmniVoice 後端語音", isOn: $draft.cloudTTS)
                    Picker("語音辨識／系統語音語言", selection: $draft.speechLanguage) {
                        Text("繁體中文").tag("zh-TW")
                        Text("日本語").tag("ja-JP")
                        Text("English").tag("en-US")
                    }
                    Toggle("深色模式", isOn: $draft.darkMode)
                }
                Section("關於") {
                    LabeledContent("版本", value: "0.3 iOS")
                    Text("聊天與個人設定儲存在本機，不會與 Android 自動同步。").font(.caption).foregroundStyle(.secondary)
                }
            }.navigationTitle("設定")
             .onAppear { draft = model.settings }
             .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        do {
                            if !draft.baseURL.trimmed.isEmpty { _ = try BackendClient.endpoint(draft.baseURL, "chat") }
                            draft.baseURL = draft.baseURL.trimmed
                            model.settings = draft
                            dismiss()
                        } catch { status = error.localizedDescription }
                    }.disabled(testing || model.busy)
                }
            }
        }
    }
}
