# Hoshina Assistant v0.3 — iOS

原生 SwiftUI iPhone / iPad App，iOS 16+。與 Android 共用原本 FastAPI + Ollama / OmniVoice 後端，不必另建一套 API。

## 啟動

1. 在 Mac 上安裝支援 iOS 16+ SDK 的 Xcode（建議 Xcode 16 或更新版本）。
2. Clone **完整儲存庫**（不是只下載 ios 資料夾，因為 Xcode 會重用 Android 既有角色與圖示資源）。
3. 開啟 `ios/HoshinaAssistant.xcodeproj`，選擇 HoshinaAssistant scheme 與 iPhone Simulator，按 Run。
4. 實機：選擇 Signing & Capabilities 中自己的 Apple Team，必要時修改 Bundle Identifier `com.hoshina.assistant.ios`，選擇已連線的 iPhone 後 Run。
5. 啟動原專案 backend：`uvicorn main:app --host 0.0.0.0 --port 8000`（在 backend 目錄，並先啟動 Ollama）。
6. 在 App 設定輸入後端網址。同行 Wi-Fi 的 iPhone 使用 PC 區域網路 IP，例如 `http://192.168.1.10:8000/`；同一台 Mac 的 Simulator 可嘗試 `http://localhost:8000/`。公開服務使用 HTTPS。按測試連線再儲存。勿將缺乏身份驗證的現有後端直接暴露到公網。

## 功能

- 原生聊天介面、40 則近期歷史、裝置時間、Agent 標籤、失敗重試。
- 本機歷史及個人記憶（不與 Android 同步），個人化 AI 名稱、模型與角色提示詞、可選自動記憶。
- Speech 辨識；聊天語音轉文字後可修改再送出；前景語音通話採按鍵輪流對話。
- OmniVoice `POST /tts`、iOS 系統語音備援。
- `GET /agents` 連線檢查；使用現有 `POST /chat`。
- 手動提醒和 AI `[REMINDER:HH:mm:內容]` 轉成可確認的本機通知。
- 深色模式、繁中介面、中文/英文/日文語音語言切換。
- 重用既有 Web Live2D 舞台（實驗性；若 WebKit 未顯示模型，可回靜態角色）。Android 原生 C++ JNI 舞台未移植，也未啟用嘴型同步。

## 手動驗收

- [ ] Simulator 無簽章編譯：`xcodebuild -project ios/HoshinaAssistant.xcodeproj -scheme HoshinaAssistant -configuration Debug -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build`
- [ ] 後端空值、錯誤 URL、正常 URL、503、重試、對話歷史重啟後保留。
- [ ] 實機麥克風與 Speech 授權、拒絕授權、錄音停止、語音模式、TTS 成功與服務失敗備援。
- [ ] 本機通知授權、提醒到時顯示、提醒取消不建立通知。
- [ ] Live2D 舞台畫面、WebGL、iPhone 及 iPad 佈局。
- [ ] App 背景停止麥克風及語音播放。

## 本版限制

目前為 iOS 開發預覽版；沒有 APK 自動更新、Android 背景主動陪伴排程、原生 Cubism renderer 或連續全雙工通話。尚需 macOS/Xcode 與實機驗證，並補正式 AppIcon、Apple 簽章及 App Store 隱私資訊後才可發佈。使用既有 Live2D 素材發佈前請確認相關授權。iOS 可能依 OS 版本及網路政策限制 HTTP；如本機 IP 無法連線，請確認區網授權、使用 .local 主機名或 HTTPS。
