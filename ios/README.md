# Hoshina Assistant v0.3 — iOS

原生 SwiftUI iPhone / iPad App，iOS 16+。與 Android 共用原本 FastAPI + Ollama / OmniVoice 後端，不必另建一套 API。

## Windows：透過 GitHub Actions 編譯（不需要 Mac）

1. 開啟本儲存庫的 **Actions** 頁籤；iOS PR 更新時會自動觸發 **iOS CI**。
2. 工作流程在 GitHub 的 macOS runner 安裝共用資源、產生 AppIcon、進行無簽章 Simulator 編譯，並啟動模擬器進行基本啟動畫面驗證。
3. 開啟對應執行紀錄，下載 Artifacts 中的 `Hoshina-iOS-simulator-*`。內含編譯記錄、Xcode 結果、啟動畫面截圖與 simulator .app ZIP（成功時）。
4. Simulator .app **不能安裝到實體 iPhone**，也不能在 Windows 原生執行；請改用下方真機 IPA 或 TestFlight。CI 不需 Apple Developer 帳號。
5. 合併到 main 後可在 Actions → iOS CI → Run workflow 主動重跑。

### Windows + iPhone 真機安裝（個人測試）

1. 在 **Actions → iOS CI** 打開成功的執行紀錄，找到 **Build unsigned iPhone IPA** 工作。
2. 下載 Artifacts 的 `Hoshina-iOS-device-unsigned`，解壓取得 `HoshinaAssistant-unsigned.ipa`。這是 ARM64 iPhoneOS 真機包，而非 Simulator。
3. 依照 [AltStore Classic Windows 官方教學](https://faq.altstore.io/altstore-classic/how-to-install-altstore-windows) 安裝 AltServer，使用 USB 連接 iPhone 並信任電腦，安裝 AltStore 至 iPhone。
4. 將 IPA 傳到 iPhone 的「檔案」App；開啟 AltStore → My Apps → +，選擇 IPA，以自己的 Apple 帳號簽署、安裝。若系統要求，開啟「設定 → 隱私權與安全性 → 開發者模式」，並依畫面確認。
5. 免費 Apple 帳號的個人簽章通常每 7 天需更新，可透過 AltStore 與 AltServer 重新整理。實際帳號及裝置限制以 Apple 和 AltStore 為準。

此 IPA 未經 Apple 簽章，不可直接安裝、不可直接上傳 App Store；CI 僅確認真機架構和封裝，實際安裝及功能仍需在 iPhone 驗證。不要將 Apple 帳號密碼或憑證加入儲存庫。

### 簽章 IPA / TestFlight（選用）

必須先加入 Apple Developer Program、註冊唯一的 App ID、在 App Store Connect 建立相同 Bundle ID 的 App，並產生 Apple Distribution 憑證（含私鑰的 .p12）與 App Store distribution .mobileprovision。沒有 Apple 帳號及簽章資料時，不執行此工作流程。

在 GitHub **Settings → Environments → New environment** 建立 `ios-release`，建議只允許 main 並設必要的審核人（如方案支援）。新增環境 Variables：

| Variable | 值 |
|---|---|
| IOS_TEAM_ID | Apple Developer Team ID |
| IOS_BUNDLE_ID | App Store Connect 註冊的完整 Bundle ID，例如 com.hoshina.assistant.ios（須確認可用） |

新增環境 Secrets（不要提交到儲存庫或在聊天中貼出）：

| Secret | 內容 |
|---|---|
| IOS_DISTRIBUTION_P12_BASE64 | Apple Distribution 憑證及私鑰 .p12 的 Base64 |
| IOS_DISTRIBUTION_P12_PASSWORD | .p12 密碼 |
| IOS_PROVISIONING_PROFILE_BASE64 | App Store distribution .mobileprovision 的 Base64 |
| ASC_API_KEY_ID | 僅 TestFlight 上傳需要：App Store Connect API Key ID |
| ASC_API_ISSUER_ID | 僅 TestFlight 上傳需要：Issuer ID |
| ASC_API_PRIVATE_KEY_BASE64 | 僅 TestFlight 上傳需要：AuthKey_*.p8 原檔 Base64 |

Windows PowerShell 可將檔案轉成 Base64 並直接複製到剪貼簿：
`[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\certificate.p12")) | Set-Clipboard`
（其他檔案同樣操作，貼入對應 Secret 後清除剪貼簿。）

合併 main 後，進入 **Actions → iOS signed IPA and TestFlight → Run workflow**，分支只能選 main。先將 upload_testflight 保持未勾選，以驗證簽章與 IPA 匯出；確認成功後再勾選上傳，Apple 處理後至 App Store Connect → TestFlight 加入測試者。這不會自動送 App Store 正式審查。可輸入唯一 build_number，未填則採 GitHub run number/attempt 產生。若 Apple 已有更高的 build number，請明確填入更大的號碼。

注意：目前儲存庫為公開，Actions 日誌和 artifact 可能對外可見（簽章憑證仍只存 secrets）。若不希望 IPA/截圖或日誌公開，請先將儲存庫改為私人或不要執行 release。簽章流程尚未在 Apple 帳號實際驗證，可能仍需處理 Apple 端的隱私、素材授權與商店資訊。iOS CI 只測試編譯和啟動，不會連線到你家中的後端或驗證實機麥克風。

## macOS 本機啟動

1. 在 Mac 上安裝支援 iOS 16+ SDK 的 Xcode（建議 Xcode 16 或更新版本）。
2. Clone **完整儲存庫**（不是只下載 ios 資料夾，因為 Xcode 會重用 Android 既有角色與圖示資源）。
3. 先在儲存庫根目錄執行 `bash ios/scripts/prepare-assets.sh` 產生 iOS 圖示，再開啟 `ios/HoshinaAssistant.xcodeproj`，選擇 HoshinaAssistant scheme 與 iPhone Simulator，按 Run。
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

目前為 iOS 開發預覽版；沒有 APK 自動更新、Android 背景主動陪伴排程、原生 Cubism renderer 或連續全雙工通話。尚需 macOS/Xcode 與實機驗證，並確認產生的 AppIcon、Apple 簽章及 App Store 隱私資訊後才可發佈。使用既有 Live2D 素材發佈前請確認相關授權。iOS 可能依 OS 版本及網路政策限制 HTTP；如本機 IP 無法連線，請確認區網授權、使用 .local 主機名或 HTTPS。
