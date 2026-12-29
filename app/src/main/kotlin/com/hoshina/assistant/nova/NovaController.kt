package com.hoshina.assistant.nova

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.Calendar
import kotlin.coroutines.coroutineContext

data class NovaEntry(val user: Boolean, val text: String)
data class NovaState(
    val open: Boolean = false,
    val entries: List<NovaEntry> = emptyList(),
    val pending: NovaCommand? = null,
    val busy: Boolean = false,
    val folderSelected: Boolean = false,
    val lampConfigured: Boolean = false,
    val permissionsOpen: Boolean = false,
    val appPickerOpen: Boolean = false,
    val appQuery: String = "",
    val apps: List<NovaApp> = emptyList(),
    val approvedApps: List<NovaAppGrant> = emptyList(),
    val folderRequest: NovaCommand.FileSearch? = null,
)

/** Never shares local aliases, file names, device data, or tokens with the chat API. */
class NovaController(private val context: Context, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "nova-android.json"))
    private val data: JSONObject = runCatching {
        file.openRead().bufferedReader().use { JSONObject(it.readText()) }
    }.getOrElse { JSONObject() }
    private val aliases = data.optJSONObject("aliases") ?: JSONObject().also { data.put("aliases", it) }
    private val stats = data.optJSONObject("stats") ?: JSONObject().also { data.put("stats", it) }
    private val grants = data.optJSONObject("appGrants") ?: JSONObject().also { data.put("appGrants", it) }
    private val catalog = NovaApps(context)
    private val _state = MutableStateFlow(NovaState(folderSelected = validFolder() != null, approvedApps = appGrants()))
    val state = _state.asStateFlow()
    private var lamp: LampConfig? = null
    private var work: Job? = null

    private data class LampConfig(val base: String, val token: String, val name: String, val entity: String)
    private fun validFolder(): Uri? {
        val value = data.optString("folder").takeIf { it.isNotBlank() } ?: return null
        val uri = Uri.parse(value)
        return uri.takeIf { candidate ->
            context.contentResolver.persistedUriPermissions.any { it.uri == candidate && it.isReadPermission }
        }
    }
    private fun persist(): Boolean {
        return runCatching {
            val out = file.startWrite()
            try {
                out.write(data.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }.isSuccess
    }
    private fun say(text: String, user: Boolean = false) {
        _state.update { it.copy(entries = (it.entries + NovaEntry(user, text)).takeLast(80)) }
    }
    private fun appGrants(): List<NovaAppGrant> = grants.keys().asSequence().mapNotNull { key ->
        val item = grants.optJSONObject(key) ?: return@mapNotNull null
        NovaAppGrant(item.optString("label"), key, item.optString("signer"))
    }.sortedBy { it.label }

    fun isAppGranted(app: NovaApp): Boolean = appGrants().any { it.matches(app) }

    fun showPermissions() { _state.update { it.copy(permissionsOpen = true, approvedApps = appGrants()) } }
    fun hidePermissions() { _state.update { it.copy(permissionsOpen = false) } }

    fun showAppPicker(query: String = "") {
        if (_state.value.busy || _state.value.pending != null || _state.value.folderRequest != null) return
        val matches = runCatching { catalog.discover(query) }.getOrDefault(emptyList())
        _state.update { it.copy(appPickerOpen = true, appQuery = query, apps = matches.take(100)) }
    }
    fun cancelAppPicker() { _state.update { it.copy(appPickerOpen = false, apps = emptyList()) } }
    fun selectApp(candidate: NovaApp) {
        if (!_state.value.appPickerOpen || _state.value.busy || _state.value.pending != null || candidate !in _state.value.apps) return
        val verified = catalog.resolve(candidate)
        if (verified == null) { say("此 App 已移除或無法驗證。請重新搜尋。"); cancelAppPicker(); return }
        cancelAppPicker()
        if (grants.has(verified.packageName) && !isAppGranted(verified)) {
            revokeApp(verified.packageName)
            say("App 簽章已變更，需要重新授權。")
        }
        confirmRequest(NovaCommand.LaunchApp(verified))
    }
    fun revokeApp(packageName: String) {
        grants.remove(packageName)
        _state.update { it.copy(approvedApps = appGrants(), pending = if ((it.pending as? NovaCommand.LaunchApp)?.app?.packageName == packageName) null else it.pending) }
        say(if (persist()) "已撤銷 App 授權。" else "本次已撤銷，但設定儲存失敗。")
    }
    fun open() {
        _state.update { it.copy(open = true, folderSelected = validFolder() != null) }
        if (_state.value.entries.isEmpty()) say("我是 NOVA 本機工具。輸入「開啟設定」、「搜尋檔案 報告」或「顯示習慣」。")
    }
    fun close() {
        work?.cancel()
        work = null
        _state.update { it.copy(open = false, pending = null, busy = false, appPickerOpen = false, apps = emptyList(), folderRequest = null, permissionsOpen = false) }
    }
    fun submit(text: String, explicit: Boolean = false): Boolean {
        val trimmed = text.trim()
        // Only explicit NOVA prefix routes from ordinary AI chat. Tool panel accepts its own commands.
        if (!explicit && !NovaParser.hasPrefix(trimmed)) return false
        open()
        if (_state.value.busy || _state.value.pending != null || _state.value.appPickerOpen || _state.value.folderRequest != null) {
            say("請先完成目前的操作或取消確認。")
            return true
        }
        if (trimmed.isEmpty()) return true
        say(trimmed.take(220), user = true)
        val directAlias = trimmed.uppercase().takeIf { aliases.has(it) }
        val command = if (directAlias != null) NovaCommand.Alias(directAlias) else NovaParser.parse(trimmed)
        if (command == null) say("無法辨識這個本機指令；一般聊天請回到 Hoshina。")
        else dispatch(command)
        return true
    }
    private fun record(category: String) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val item = stats.optJSONObject(category) ?: JSONObject().also { stats.put(category, it) }
        item.put("count", item.optInt("count") + 1)
        val hours = item.optJSONObject("hours") ?: JSONObject().also { item.put("hours", it) }
        hours.put(hour.toString(), hours.optInt(hour.toString()) + 1)
        if (!persist()) say("本機統計無法儲存。")
    }
    private fun dispatch(command: NovaCommand) {
        when (command) {
            NovaCommand.Help -> say("開啟設定／相機／計算機／瀏覽器／檔案／YouTube，或開啟已安裝 App（例如 LINE，需確認授權）；權限管理；搜尋網路 關鍵字；播放 歌名（開啟 YouTube 搜尋）；搜尋檔案 關鍵字；設定代號 A 是 開啟設定；代號 A；顯示代號／狀態／習慣；開啟或關閉已設定的燈。")
            NovaCommand.Status -> {
                val battery = context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                say("電量：${battery?.takeIf { it in 0..100 }?.let { "$it%" } ?: "未知"}\n檔案授權：${if (validFolder() != null) "已選擇資料夾" else "未授權"}\n家電：${if (lamp != null) "已設定（本次使用）" else "未設定"}\n所有 NOVA 指令不會送到 Hoshina 聊天 API。")
            }
            NovaCommand.Habits -> {
                val report = stats.keys().asSequence().map { key ->
                    val item = stats.optJSONObject(key) ?: JSONObject()
                    val hours = item.optJSONObject("hours") ?: JSONObject()
                    val peak = hours.keys().asSequence().maxByOrNull { hours.optInt(it) }
                    "$key：${item.optInt("count")} 次" + (peak?.let { "，常用時段 $it 時" } ?: "")
                }.toList()
                say(if (report.isEmpty()) "尚未有操作紀錄。" else report.joinToString("\n", postfix = "\n建議將常用指令設為代號。不會自動執行。"))
            }
            NovaCommand.Permissions -> showPermissions()
            is NovaCommand.OpenNamed -> {
                showAppPicker(command.name)
                val exact = _state.value.apps.filter { it.label.equals(command.name, true) || it.packageName.equals(command.name, true) }
                val known = exact.singleOrNull()?.let { catalog.resolve(it) }
                if (known != null && isAppGranted(known)) selectApp(exact.single())
                else say("請選擇要開啟的已安裝 App，再確認授權。")
            }
            is NovaCommand.LaunchApp -> say("請直接選擇 App 以確認授權。")
            NovaCommand.Memory -> say(aliases.keys().asSequence().map { "$it：${aliases.optString(it)}" }.toList().joinToString("\n").ifBlank { "尚未設定代號。" })
            is NovaCommand.SetAlias -> {
                val parsed = NovaParser.parse(command.command)
                if (parsed == null || !NovaParser.canStoreAlias(parsed)) say("只能儲存一條受支援的本機指令，不能儲存巢狀代號或任意命令。")
                else if (!aliases.has(command.name) && aliases.length() >= 50) say("代號上限為 50 組，請先清除不需要的記憶。")
                else {
                    aliases.put(command.name, command.command)
                    say(if (persist()) "已設定代號 ${command.name}。" else "代號目前只保存在記憶體，寫入失敗。")
                }
            }
            is NovaCommand.Alias -> {
                val stored = aliases.optString(command.name)
                val parsed = NovaParser.parse(stored)
                if (parsed != null && NovaParser.canStoreAlias(parsed)) dispatch(parsed)
                else say("找不到有效的代號 ${command.name}。")
            }
            NovaCommand.Unsupported -> say("Android 不支援任意 shell、強制關閉其他 App、關機或刪除檔案。NOVA 不會執行這些操作。")
            is NovaCommand.FileSearch -> if (validFolder() == null) {
                _state.update { it.copy(folderRequest = command) }
                say("需要讀取資料夾授權；請確認後使用 Android 系統選擇器。")
            } else confirmRequest(command)
            is NovaCommand.Light -> if (lamp?.name != command.name) say("尚未設定這盞燈的 Home Assistant 連線。") else confirmRequest(command)
            is NovaCommand.Open, is NovaCommand.WebSearch -> confirmRequest(command)
        }
    }
    private fun confirmRequest(command: NovaCommand) { _state.update { it.copy(pending = command) } }
    fun cancelPending() {
        _state.update { it.copy(pending = null) }
        say("已取消，沒有執行。")
    }
    fun describe(command: NovaCommand): String = when (command) {
        is NovaCommand.Open -> "開啟 ${command.target.display}"
        is NovaCommand.LaunchApp -> "開啟 ${command.app.label}（${command.app.packageName}）"
        is NovaCommand.WebSearch -> "在${if (command.youtube) " YouTube" else "網路"}搜尋「${command.query}」；搜尋詞將送至該網站"
        is NovaCommand.FileSearch -> "搜尋已授權的資料夾：「${command.query}」"
        is NovaCommand.Light -> "${if (command.enabled) "開啟" else "關閉"} ${command.name}"
        else -> "執行本機指令"
    }
    fun confirm(activityContext: Context, rememberApp: Boolean = false) {
        val command = _state.value.pending ?: return
        _state.update { it.copy(pending = null, busy = true) }
        work = scope.launch {
            try {
                when (command) {
                    is NovaCommand.LaunchApp -> {
                        val app = command.app
                        val intent = catalog.intent(app) ?: error("App identity changed")
                        if (rememberApp && !isAppGranted(app)) {
                            grants.put(app.packageName, JSONObject().put("label", app.label).put("signer", app.signer))
                            if (!persist()) {
                                grants.remove(app.packageName)
                                say("無法儲存授權，本次僅執行一次。")
                            }
                            _state.update { it.copy(approvedApps = appGrants()) }
                        }
                        activityContext.startActivity(intent)
                        say("已送出開啟 ${app.label} 的 Android 請求。")
                        record("開啟 App")
                    }
                    is NovaCommand.Open -> {
                        val intent = when (command.target) {
                            AppTarget.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
                            AppTarget.CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                            AppTarget.CALCULATOR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
                            AppTarget.FILES -> Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
                            AppTarget.BROWSER -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/"))
                            AppTarget.YOUTUBE -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/"))
                        }
                        activityContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        say("已送出開啟 ${command.target.display} 的 Android 請求。")
                        record("開啟 App")
                    }
                    is NovaCommand.WebSearch -> {
                        val uri = Uri.parse(if (command.youtube) "https://www.youtube.com/results" else "https://www.google.com/search")
                            .buildUpon().appendQueryParameter(if (command.youtube) "search_query" else "q", command.query).build()
                        activityContext.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        say("已開啟搜尋結果；請自行選擇內容。")
                        record(if (command.youtube) "YouTube 搜尋" else "網路搜尋")
                    }
                    is NovaCommand.FileSearch -> {
                        val root = validFolder() ?: error("資料夾授權已失效")
                        val result = withContext(Dispatchers.IO) { searchFiles(root, command.query) }
                        say(result)
                        record("檔案搜尋")
                    }
                    is NovaCommand.Light -> {
                        val config = lamp?.takeIf { it.name == command.name } ?: error("連線設定已失效")
                        withContext(Dispatchers.IO) { sendLight(config, command.enabled) }
                        say("Home Assistant 已接受燈光指令。")
                        record("家電燈光")
                    }
                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                say(if (command is NovaCommand.Light) "家電控制失敗，請檢查 HTTPS、權杖及設備設定。" else "操作失敗，請確認手機有支援的 App 或授權仍有效。")
            } finally { _state.update { it.copy(busy = false) } }
        }
    }
    fun cancelFolderRequest() {
        _state.update { it.copy(folderRequest = null) }
        say("已取消資料夾授權，沒有搜尋任何檔案。")
    }
    fun grantFolder(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val previous = validFolder()
            if (previous != null && previous != uri) context.contentResolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            data.put("folder", uri.toString())
            _state.update { it.copy(folderSelected = true) }
            say(if (persist()) "已允許搜尋選定資料夾的檔名，不會讀取檔案內容。" else "本次已授權，但設定無法儲存。")
            val requested = _state.value.folderRequest
            _state.update { it.copy(folderRequest = null) }
            if (requested != null) confirmRequest(requested)
        } catch (_: Exception) { _state.update { it.copy(folderRequest = null) }; say("無法取得資料夾的持久讀取授權。") }
    }
    fun revokeFolder() {
        validFolder()?.let { runCatching { context.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        data.remove("folder")
        persist()
        _state.update { it.copy(folderSelected = false, folderRequest = null, pending = if (it.pending is NovaCommand.FileSearch) null else it.pending) }
        say("已移除資料夾設定。")
    }
    private suspend fun searchFiles(root: Uri, query: String): String {
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(DocumentsContract.getTreeDocumentId(root) to "")
        val found = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 1500 && found.size < 25) {
            coroutineContext.ensureActive()
            val (id, path) = queue.removeFirst()
            if (!visited.add(id)) continue
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root, id)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext() && scanned < 1500 && found.size < 25) {
                    coroutineContext.ensureActive()
                    scanned++
                    val documentId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val relative = if (path.isEmpty()) name else "$path/$name"
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (path.count { it == '/' } < 8) queue.add(documentId to relative)
                    } else if (name.contains(query, ignoreCase = true)) found.add(relative)
                }
            }
        }
        return if (found.isEmpty()) "在本次掃描的 $scanned 個項目中找不到相符檔名。"
        else found.joinToString("\n", prefix = "找到 ${found.size} 個檔名（最多顯示 25 筆）：\n")
    }
    fun configureLamp(base: String, token: String, name: String, entity: String) {
        val url = runCatching { URL(base.trim().trimEnd('/')) }.getOrNull()
        if (url == null || url.protocol != "https" || url.host.isBlank() || url.userInfo != null || url.query != null || url.ref != null || url.path.isNotEmpty()
            || token.isBlank() || name.trim().isBlank() || !name.trim().endsWith("燈") || !entity.matches(Regex("""light\.[a-z0-9_]+"""))) {
            say("請填入 HTTPS Home Assistant 主機、權杖、以「燈」結尾的名稱及 light.xxx entity ID。")
            return
        }
        lamp = LampConfig(url.toString().trimEnd('/'), token.trim(), name.trim(), entity)
        _state.update { it.copy(lampConfigured = true) }
        say("已設定「${name.trim()}」。權杖只保留於本次 App 程序，不儲存或匯出。")
    }
    fun clearLamp() { lamp = null; _state.update { it.copy(lampConfigured = false) }; say("已移除家電連線。") }
    private fun sendLight(config: LampConfig, enabled: Boolean) {
        val service = if (enabled) "turn_on" else "turn_off"
        val conn = URL("${config.base}/api/services/light/$service").openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer ${config.token}")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("entity_id", config.entity).toString().toByteArray(Charsets.UTF_8)) }
            check(conn.responseCode in 200..299) { "Home Assistant HTTP error" }
        } finally { conn.disconnect() }
    }
    fun export(uri: Uri) {
        val value = JSONObject().put("aliases", aliases).put("statistics", stats).toString(2)
        scope.launch {
            val success = withContext(Dispatchers.IO) { runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(value.toByteArray(Charsets.UTF_8)) }
                    ?: error("No output stream")
            }.isSuccess }
            say(if (success) "已匯出代號及操作統計。" else "匯出失敗。")
        }
    }
    fun clearMemory() {
        aliases.keys().asSequence().toList().forEach { aliases.remove(it) }
        stats.keys().asSequence().toList().forEach { stats.remove(it) }
        _state.update { it.copy(entries = emptyList(), pending = null, folderRequest = null, appPickerOpen = false, apps = emptyList()) }
        say(if (persist()) "已清除 NOVA 本機代號及習慣統計。" else "清除寫入失敗。")
    }
}
