import SwiftUI
import UserNotifications
import UIKit

final class NotificationDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound])
    }
}

@main
struct HoshinaAssistantApp: App {
    @UIApplicationDelegateAdaptor(NotificationDelegate.self) private var notificationDelegate
    @StateObject private var model = ChatModel()
    @StateObject private var voice = VoiceController()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            ChatView(model: model, voice: voice)
                .preferredColorScheme(model.settings.darkMode ? .dark : nil)
                .onChange(of: phase) { value in
                    if value != .active { voice.cancelRecording(); voice.stopPlayback() }
                }
        }
    }
}

@MainActor
final class ChatModel: ObservableObject {
    @Published var settings: AppSettings { didSet { save(settings, name: "settings") } }
    @Published private(set) var messages: [ChatMessage] = [] { didSet { save(messages, name: "messages") } }
    @Published private(set) var busy = false
    @Published private(set) var agents: [String] = []
    @Published private(set) var mode: String?
    @Published var error: String?
    @Published var proposedReminder: ReminderDraft?
    private let api = BackendClient()
    private var pending: Task<Void, Never>?
    private var generation = UUID()
    private var failed: (text: String, voice: Bool)?
    private var directory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Hoshina", isDirectory: true)
    }

    init() {
        settings = Self.load(AppSettings.self, name: "settings") ?? AppSettings()
        messages = Self.load([ChatMessage].self, name: "messages") ?? []
    }

    private static func load<T: Decodable>(_ type: T.Type, name: String) -> T? {
        let path = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Hoshina").appendingPathComponent(name + ".json")
        guard let data = try? Data(contentsOf: path) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    private func save<T: Encodable>(_ value: T, name: String) {
        do {
            var folder = directory
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var resources = URLResourceValues()
            resources.isExcludedFromBackup = true
            try folder.setResourceValues(resources)
            try JSONEncoder().encode(value).write(to: folder.appendingPathComponent(name + ".json"), options: [.atomic, .completeFileProtection])
        } catch {
            self.error = "無法儲存本機資料：\(error.localizedDescription)"
        }
    }

    private static func localTime() -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss Z"
        return formatter.string(from: Date())
    }

    var canRetry: Bool { failed != nil && !busy }

    func send(_ input: String, viaVoice: Bool, voice: VoiceController, retry: Bool = false) {
        let text = input.trimmed
        guard !text.isEmpty, !busy else { return }
        do { _ = try BackendClient.endpoint(settings.baseURL, "chat") }
        catch { self.error = error.localizedDescription; return }
        voice.stopPlayback()
        let previous = retry ? Array(messages.dropLast()) : messages
        let history = previous.suffix(40).map { ChatRequest.Turn(role: $0.role, content: $0.content) }
        if !retry { messages.append(ChatMessage(role: "user", content: text)); settings.remember(text) }
        let config = settings
        let payload = ChatRequest(message: text, history: history, user_profile: config.profile,
                                  client_time: Self.localTime(), ai_name: config.aiName.nonempty,
                                  ai_model: config.aiModel.nonempty, role_prompt: config.rolePrompt.nonempty, voice_mode: viaVoice)
        error = nil
        failed = nil
        busy = true
        let token = UUID()
        generation = token
        pending = Task {
            defer { if generation == token { busy = false; pending = nil } }
            do {
                let reply = try await api.chat(payload, base: config.baseURL)
                guard !Task.isCancelled, generation == token else { return }
                agents = reply.agents_used ?? []
                mode = reply.mode
                let parsed = ReminderDraft.parse(reply.response)
                let display = parsed.display.nonempty ?? "收到提醒建議，請確認時間。"
                messages.append(ChatMessage(role: "assistant", content: display))
                proposedReminder = parsed.reminder
                if viaVoice || config.speakReplies { voice.speak(display, settings: config) }
            } catch {
                guard !Task.isCancelled, generation == token else { return }
                failed = (text, viaVoice)
                self.error = error.localizedDescription
            }
        }
    }

    func retry(voice: VoiceController) {
        if let failed = failed { send(failed.text, viaVoice: failed.voice, voice: voice, retry: true) }
    }

    func cancel() {
        generation = UUID()
        pending?.cancel()
        pending = nil
        busy = false
    }

    func clear() {
        cancel()
        messages = []
        agents = []
        mode = nil
        failed = nil
        error = nil
        proposedReminder = nil
    }
}

struct ReminderDraft: Identifiable {
    let id = UUID()
    var text: String
    var date: Date

    static func parse(_ response: String, now: Date = Date()) -> (display: String, reminder: ReminderDraft?) {
        let pattern = #"\[REMINDER:(\d{1,2}):(\d{2}):(.+?)\]"#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let match = regex.firstMatch(in: response, range: NSRange(response.startIndex..., in: response)),
              let h = Range(match.range(at: 1), in: response), let m = Range(match.range(at: 2), in: response),
              let t = Range(match.range(at: 3), in: response),
              let hour = Int(response[h]), let minute = Int(response[m]),
              (0...23).contains(hour), (0...59).contains(minute),
              let date = Calendar.current.nextDate(after: now, matching: DateComponents(hour: hour, minute: minute), matchingPolicy: .nextTime) else {
            return (response, nil)
        }
        let display = regex.stringByReplacingMatches(in: response, range: NSRange(response.startIndex..., in: response), withTemplate: "").trimmed
        return (display, ReminderDraft(text: String(response[t]), date: date))
    }
}

struct ReminderView: View {
    @Environment(\.dismiss) private var dismiss
    @State var draft: ReminderDraft
    @State private var status = ""
    @State private var saving = false
    var body: some View {
        NavigationStack {
            Form {
                TextField("提醒內容", text: $draft.text)
                DatePicker("提醒時間", selection: $draft.date, in: Date()...)
                if !status.isEmpty { Text(status).foregroundStyle(.secondary) }
                Button("確認新增通知") {
                    saving = true
                    Task {
                        defer { saving = false }
                        do {
                            let center = UNUserNotificationCenter.current()
                            guard try await center.requestAuthorization(options: [.alert, .sound, .badge]) else {
                                status = "請在 iOS 設定中允許通知。"; return
                            }
                            let content = UNMutableNotificationContent()
                            content.title = "Hoshina 提醒"
                            content.body = draft.text.trimmed
                            content.sound = .default
                            let interval = draft.date.timeIntervalSinceNow
                            guard interval > 0 else { status = "請選擇未來時間。"; return }
                            try await center.add(UNNotificationRequest(identifier: draft.id.uuidString, content: content,
                                trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(1, interval), repeats: false)))
                            dismiss()
                        } catch { status = error.localizedDescription }
                    }
                }.disabled(saving || draft.text.trimmed.isEmpty)
            }
            .navigationTitle("設定提醒")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } } }
        }
    }
}

struct ChatView: View {
    @ObservedObject var model: ChatModel
    @ObservedObject var voice: VoiceController
    @State private var input = ""
    @State private var settingsOpen = false
    @State private var callOpen = false
    @State private var liveOpen = false
    @State private var reminderOpen = false
    @State private var clearAlert = false
    @State private var finishing = false
    private let accent = Color(red: 0.40, green: 0.30, blue: 0.83)

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                header
                if !model.agents.isEmpty {
                    Text("Agent · " + model.agents.joined(separator: " / ")).font(.caption2)
                        .foregroundStyle(.secondary).padding(.horizontal).padding(.bottom, 6)
                }
                Divider()
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 14) {
                            if model.messages.isEmpty {
                                VStack(spacing: 12) {
                                    AvatarView(size: 94)
                                    Text("嗨，我是 \(model.settings.aiName)").font(.title2.bold())
                                    Text("想和我聊些什麼呢？").foregroundStyle(.secondary)
                                    if model.settings.baseURL.isEmpty {
                                        Button("連接 AI 後端") { settingsOpen = true }.buttonStyle(.borderedProminent)
                                    }
                                }.padding(.top, 48)
                            }
                            ForEach(model.messages) { message in
                                HStack(alignment: .bottom, spacing: 8) {
                                    if message.role == "user" { Spacer(minLength: 42) }
                                    else { AvatarView(size: 30) }
                                    Text(message.content).font(.body).textSelection(.enabled)
                                        .padding(13)
                                        .foregroundStyle(message.role == "user" ? Color.white : Color.primary)
                                        .background(message.role == "user" ? accent : Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18))
                                    if message.role != "user" { Spacer(minLength: 42) }
                                }.id(message.id)
                            }
                            if model.busy { HStack { ProgressView(); Text("正在思考…").font(.footnote); Spacer() }.padding() }
                            Color.clear.frame(height: 1).id("bottom")
                        }.padding(16)
                    }
                    .onChange(of: model.messages.count) { _ in withAnimation { proxy.scrollTo("bottom", anchor: .bottom) } }
                    .onChange(of: model.busy) { _ in withAnimation { proxy.scrollTo("bottom", anchor: .bottom) } }
                    .onAppear { proxy.scrollTo("bottom", anchor: .bottom) }
                }
                if let error = model.error ?? voice.error {
                    HStack {
                        Text(error).font(.caption).foregroundStyle(.red)
                        Spacer()
                        if model.canRetry { Button("重試") { model.retry(voice: voice) }.font(.caption) }
                        Button { model.error = nil; voice.error = nil } label: { Image(systemName: "xmark.circle") }
                    }.padding(10)
                }
                if voice.listening || voice.preparing || !voice.transcript.isEmpty {
                    Text(voice.preparing ? "正在取得麥克風權限…" : voice.transcript.nonempty ?? "正在聆聽…")
                        .font(.caption).padding(8).frame(maxWidth: .infinity)
                }
                composer
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("Hoshina").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Menu {
                        Button { liveOpen = true } label: { Label("角色舞台", systemImage: "person.crop.rectangle") }
                        Button { reminderOpen = true } label: { Label("新增提醒", systemImage: "bell") }
                        Button(role: .destructive) { clearAlert = true } label: { Label("清除聊天", systemImage: "trash") }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button { settingsOpen = true } label: { Image(systemName: "gearshape") }.accessibilityLabel("設定")
                }
            }
            .sheet(isPresented: $settingsOpen) { SettingsView(model: model) }
            .sheet(isPresented: $liveOpen) { StageView() }
            .sheet(isPresented: $reminderOpen) { ReminderView(draft: ReminderDraft(text: "", date: Date().addingTimeInterval(300))) }
            .sheet(item: $model.proposedReminder) { ReminderView(draft: $0) }
            .fullScreenCover(isPresented: $callOpen) { CallView(model: model, voice: voice) }
            .confirmationDialog("確定清除所有本機聊天？", isPresented: $clearAlert) {
                Button("清除", role: .destructive) { voice.cancelRecording(); voice.stopPlayback(); model.clear() }
            }
        }.tint(accent)
    }

    private var header: some View {
        HStack(spacing: 12) {
            AvatarView(size: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(model.settings.aiName.nonempty ?? "Hoshina").font(.headline)
                Text(model.settings.baseURL.isEmpty ? "尚未設定後端" : model.busy ? "正在思考" : voice.speaking ? "正在說話" : "AI 語音助手").font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Button { voice.cancelRecording(); voice.stopPlayback(); callOpen = true } label: {
                Image(systemName: "phone.fill").font(.title3).padding(10).background(accent.opacity(0.12), in: Circle())
            }.accessibilityLabel("語音通話").disabled(model.busy)
        }.padding()
    }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 12) {
            Button {
                if voice.listening || !voice.transcript.isEmpty {
                    finishing = true
                    Task {
                        let text = await voice.finish()
                        finishing = false
                        if !text.isEmpty { input = text }
                    }
                } else { Task { await voice.start(language: model.settings.speechLanguage) } }
            } label: {
                Image(systemName: voice.listening ? "stop.circle.fill" : "mic.circle.fill").font(.system(size: 31))
            }.accessibilityLabel(voice.listening ? "停止錄音" : "開始錄音").disabled(model.busy || voice.preparing || finishing)
            TextField("輸入訊息", text: $input, axis: .vertical).lineLimit(1...5)
                .padding(11).background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18))
            Button {
                let text = input
                guard (try? BackendClient.endpoint(model.settings.baseURL, "chat")) != nil else { settingsOpen = true; return }
                input = ""
                model.send(text, viaVoice: false, voice: voice)
            } label: { Image(systemName: "arrow.up.circle.fill").font(.system(size: 32)) }
                .accessibilityLabel("送出").disabled(input.trimmed.isEmpty || model.busy || voice.listening || voice.preparing || finishing)
        }.padding().background(.regularMaterial)
    }
}

struct AvatarView: View {
    var size: CGFloat
    var body: some View {
        Group {
            if let path = Bundle.main.path(forResource: "app_icon", ofType: "png"), let image = UIImage(contentsOfFile: path) {
                Image(uiImage: image).resizable().scaledToFill()
            } else { Image(systemName: "sparkles").resizable().scaledToFit().padding(size / 4).foregroundStyle(.purple).background(.purple.opacity(0.1)) }
        }.frame(width: size, height: size).clipShape(Circle()).accessibilityHidden(true)
    }
}

struct CallView: View {
    @ObservedObject var model: ChatModel
    @ObservedObject var voice: VoiceController
    @Environment(\.dismiss) private var dismiss
    @State private var finishing = false
    @State private var active = true

    var body: some View {
        VStack(spacing: 24) {
            Spacer()
            AvatarView(size: 150)
            Text(model.settings.aiName).font(.largeTitle.bold())
            Text(model.busy ? "正在思考…" : voice.speaking ? "正在說話…" : voice.listening ? "正在聆聽…" : "按下麥克風開始說話")
                .foregroundStyle(.secondary)
            if !voice.transcript.isEmpty { Text(voice.transcript).padding() }
            if let reply = model.messages.last, reply.role == "assistant" { Text(reply.content).padding().multilineTextAlignment(.center) }
            if let error = voice.error ?? model.error { Text(error).font(.caption).foregroundStyle(.red) }
            Spacer()
            HStack(spacing: 42) {
                Button {
                    active = false; voice.cancelRecording(); voice.stopPlayback(); model.cancel(); dismiss()
                } label: { Image(systemName: "phone.down.fill").font(.title).frame(width: 76, height: 76).background(.red, in: Circle()).foregroundStyle(.white) }
                    .accessibilityLabel("結束通話")
                Button {
                    if voice.listening || !voice.transcript.isEmpty {
                        finishing = true
                        Task {
                            let text = await voice.finish()
                            finishing = false
                            if active && !text.isEmpty { model.send(text, viaVoice: true, voice: voice) }
                        }
                    } else { Task { await voice.start(language: model.settings.speechLanguage) } }
                } label: {
                    Image(systemName: voice.listening ? "stop.fill" : "mic.fill").font(.title).frame(width: 76, height: 76).background(.purple, in: Circle()).foregroundStyle(.white)
                }.accessibilityLabel(voice.listening ? "送出語音" : "開始說話").disabled(model.busy || voice.speaking || voice.preparing || finishing)
            }
            Text("每次說完按停止，AI 將以語音回覆。").font(.footnote).foregroundStyle(.secondary)
        }.padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
         .background(LinearGradient(colors: [.purple.opacity(0.16), Color(uiColor: .systemBackground)], startPoint: .top, endPoint: .bottom))
         .onDisappear { active = false; voice.cancelRecording(); voice.stopPlayback() }
    }
}
