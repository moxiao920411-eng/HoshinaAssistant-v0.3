# Hoshina Assistant · NOVA Android 整合

沿用 Hoshina Assistant v0.3 的 Jetpack Compose、一般聊天／Live2D／既有 FastAPI 多 Agent 架構，將 NOVA 的本機工具模式移植到 Android，沒有修改 Windows、iOS 或 Python 後端。

## 開啟
- 啟動 Hoshina Assistant，於聊天畫面左上點擊「NOVA · 本機工具」。
- 亦可在一般聊天輸入「NOVA 開啟設定」、「嘿 NOVA 顯示習慣」。帶 NOVA 前綴的指令不會送到 Hoshina 後端，也不會寫入一般聊天記錄。
- 未連接後端時可於啟動畫面按「先使用 NOVA 本機工具」，不必等待遠端模型。

## 指令
| 指令 | 行為 |
|---|---|
| 開啟設定／相機／瀏覽器／計算機／檔案／YouTube | 使用 Android 內建 Intent，使用者點擊確認後開啟 |
| 搜尋網路 台北天氣 | 確認後開啟瀏覽器的 Google 搜尋 |
| 播放 歌名／搜尋 YouTube 主題 | 確認後開啟 YouTube 搜尋結果，由使用者自行選擇，不自動播放 |
| 搜尋檔案 報告 | 由使用者選擇並授權的資料夾內搜尋檔名（不讀取檔案內容，最多掃描 1500 項／顯示 25 項） |
| 設定代號 A 是 開啟設定 | 將受支援的固定指令存成代號 |
| 代號 A／A | 展開並重做確認；不能儲存 shell 或巢狀代號 |
| 顯示代號／顯示習慣／顯示狀態 | 本機讀取代號、操作類別與小時統計及電量 |
| 打開客廳燈／關閉客廳燈 | 先設定 Home Assistant，再確認燈光指令 |

## 語音與本機資料
- NOVA 面板語音預設未開啟，只在前景按「語音指令」後收音。Android 12+ 需支援裝置端 SpeechRecognizer，沒有時仍可用文字操作，不退回雲端 STT。
- 選擇「10 秒喚醒詞模式」後可說「嘿 NOVA 開啟設定」；也可先說「嘿 NOVA」，再於 10 秒內再次按麥克風說指令。不包含待機／背景持續監聽。
- 離開面板、切到背景會停止收音。一般 Hoshina 聊天及通話原有語音服務不變。
- 代號與統計存在 Android noBackupFilesDir 內，僅統計操作類別及時間分布，不持久儲存原始本機查詢或檔案結果。可匯出 JSON 或清除 NOVA 記憶；匯出檔不含權杖及資料夾 URI。
- 檔案搜尋使用 Android Storage Access Framework，僅持久取得使用者指定資料夾的讀取權限，可撤銷；不要求所有檔案存取權限。

## Home Assistant
只允許 HTTPS 主機與使用者直接設定的一個 light.* entity。填入主機 URL、存取權杖、燈名稱（例如客廳燈）和 entity ID；權杖只留在當前 App 程序，關閉程序後需重新設定。每次實際控制都必須確認。沒有設定時拒絕執行。不接受自簽憑證或關閉 TLS 驗證，不支援門鎖、瓦斯、付款、刪除或任意命令。成功僅代表 Home Assistant 接受請求，不代表已確認硬體實際狀態。

## 驗證
執行 Android Studio 的 `testDebugUnitTest`，或在 Windows 專案根目錄執行：
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```
GitHub Actions 的 Android NOVA CI 將測試 parser 並建立 debug APK。實機仍需測試：離線啟動、權限拒絕、App Intent（手機廠牌可能不同）、語音喚醒、取消確認、檔案授權／撤銷、Home Assistant 實際設備及原有聊天。

## 與 Windows NOVA 的差異
使用者可確認授權已安裝 App，取代 Windows .exe 與密語白名單；不開放任意程式、任意 shell、強制關閉其他 App 或全磁碟掃描。瀏覽器使用標準 Intent，不開啟 DevTools 除錯服務。沒有移植 Windows Whisper 背景監聽、桌面 3D 狀態動畫和自動播放。習慣建議只供參考，不自動執行。

## 使用者確認式權限（新增）
- 輸入 `NOVA 開啟 LINE` 等非內建 App 名稱，或由 NOVA 面板「選擇 App」搜尋已安裝、可公開啟動的 App。選擇後可拒絕、只允許此次，或記住授權並開啟；已記住的 App 仍需確認實際開啟。授權只綁定套件及簽章，不會取得其他 App 的資料或系統權限；簽章變更須重新授權。
- `NOVA 權限管理` 可查看及撤銷 App 授權；拒絕不會啟動任何 App，不會將未授權 App 的資料上傳。
- 首次搜尋檔案時出現授權提示：由原生資料夾選擇器授予讀取權，再確認搜尋；可拒絕或撤銷。
- 麥克風在點選語音指令時才請求。通知和精準提醒不在開機時自動索取，於 Hoshina 設定或 NOVA 權限管理按相應按鈕開啟 Android 原生授權。拒絕時仍可使用不依賴此權限的功能。
- 不要求 QUERY_ALL_PACKAGES、MANAGE_EXTERNAL_STORAGE、Accessibility、root、任意 shell 或 App 內其他資料的存取權；Android 不允許 App 藉由自己的確認按鈕繞過系統限制。

未授予精準提醒時，系統可使用非精準排程，通知可能延遲。
