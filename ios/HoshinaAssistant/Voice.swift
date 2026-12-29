import Foundation
import AVFoundation
import Speech
import Combine

@MainActor
final class VoiceController: NSObject, ObservableObject, AVSpeechSynthesizerDelegate, AVAudioPlayerDelegate {
    @Published private(set) var listening = false
    @Published private(set) var preparing = false
    @Published private(set) var speaking = false
    @Published private(set) var transcript = ""
    @Published var error: String?
    private let engine = AVAudioEngine()
    private let synth = AVSpeechSynthesizer()
    private var player: AVAudioPlayer?
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var recognition: SFSpeechRecognitionTask?
    private var tapInstalled = false
    private var generation = UUID()
    private var playbackGeneration = UUID()
    private var audioTask: Task<Void, Never>?
    private var finalTimeout: Task<Void, Never>?

    override init() {
        super.init()
        synth.delegate = self
    }

    func start(language: String) async {
        guard !listening, !preparing else { return }
        cancelRecording()
        stopPlayback()
        error = nil
        transcript = ""
        preparing = true
        let token = UUID()
        generation = token
        defer { if generation == token { preparing = false } }
        let speech = await withCheckedContinuation { continuation in
            SFSpeechRecognizer.requestAuthorization { continuation.resume(returning: $0) }
        }
        guard generation == token else { return }
        guard speech == .authorized else { error = "請在設定中允許語音辨識。"; return }
        let mic = await withCheckedContinuation { continuation in
            AVAudioSession.sharedInstance().requestRecordPermission { continuation.resume(returning: $0) }
        }
        guard generation == token else { return }
        guard mic else { error = "請在設定中允許麥克風。"; return }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: language)), recognizer.isAvailable else {
            error = "目前無法使用語音辨識服務。"; return
        }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: [])
            try session.setActive(true)
            let input = engine.inputNode
            let format = input.outputFormat(forBus: 0)
            guard format.sampleRate > 0, format.channelCount > 0 else { throw BackendError.invalidResponse }
            let buffer = SFSpeechAudioBufferRecognitionRequest()
            buffer.shouldReportPartialResults = true
            request = buffer
            input.installTap(onBus: 0, bufferSize: 1024, format: format) { data, _ in buffer.append(data) }
            tapInstalled = true
            recognition = recognizer.recognitionTask(with: buffer) { [weak self] result, failure in
                let text = result?.bestTranscription.formattedString
                let final = result?.isFinal == true
                let failed = failure != nil
                Task { @MainActor in
                    guard let self = self, self.generation == token else { return }
                    if let text = text { self.transcript = text }
                    if final || failed {
                        if failed && self.transcript.trimmed.isEmpty { self.error = "語音辨識失敗，請重新錄音。" }
                        self.cancelRecording(keepTranscript: true)
                    }
                }
            }
            engine.prepare()
            try engine.start()
            listening = true
            finalTimeout = Task { [weak self] in
                try? await Task.sleep(nanoseconds: 55_000_000_000)
                guard !Task.isCancelled else { return }
                self?.cancelRecording(keepTranscript: true)
            }
        } catch {
            cancelRecording()
            self.error = "無法啟動麥克風：\(error.localizedDescription)"
        }
    }

    func finish() async -> String {
        if preparing { cancelRecording(); return "" }
        if listening {
            stopEngine()
            request?.endAudio()
            let token = generation
            try? await Task.sleep(nanoseconds: 700_000_000)
            if generation == token { cancelRecording(keepTranscript: true) }
        }
        let text = transcript.trimmed
        transcript = ""
        return text
    }

    private func stopEngine() {
        engine.stop()
        if tapInstalled { engine.inputNode.removeTap(onBus: 0); tapInstalled = false }
    }

    func cancelRecording(keepTranscript: Bool = false) {
        generation = UUID()
        finalTimeout?.cancel()
        finalTimeout = nil
        stopEngine()
        recognition?.cancel()
        recognition = nil
        request = nil
        if listening || preparing { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
        listening = false
        preparing = false
        if !keepTranscript { transcript = "" }
    }

    func speak(_ text: String, settings: AppSettings) {
        guard !text.trimmed.isEmpty else { return }
        cancelRecording()
        stopPlayback()
        let token = playbackGeneration
        speaking = true
        audioTask = Task { [weak self] in
            guard let self = self else { return }
            if settings.cloudTTS {
                do {
                    let bytes = try await BackendClient().audio(text: text, base: settings.baseURL)
                    guard !Task.isCancelled, self.playbackGeneration == token else { return }
                    try self.activatePlayback()
                    let player = try AVAudioPlayer(data: bytes)
                    player.delegate = self
                    self.player = player
                    if player.play() { return }
                } catch {
                    guard !Task.isCancelled, self.playbackGeneration == token else { return }
                    self.error = "OmniVoice 暫時無法使用，已改用 iOS 系統語音。"
                }
            }
            guard !Task.isCancelled, self.playbackGeneration == token else { return }
            do {
                try self.activatePlayback()
                let utterance = AVSpeechUtterance(string: text)
                utterance.voice = AVSpeechSynthesisVoice(language: settings.speechLanguage)
                self.synth.speak(utterance)
            } catch {
                self.speaking = false
                self.error = "無法播放語音。"
            }
        }
    }

    private func activatePlayback() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio)
        try session.setActive(true)
    }

    func stopPlayback() {
        playbackGeneration = UUID()
        audioTask?.cancel()
        audioTask = nil
        player?.stop()
        player = nil
        synth.stopSpeaking(at: .immediate)
        speaking = false
        if !listening { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            guard let self = self, !self.synth.isSpeaking, self.player?.isPlaying != true else { return }
            self.speaking = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in
            guard let self = self, self.player === player else { return }
            self.player = nil
            self.speaking = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}
