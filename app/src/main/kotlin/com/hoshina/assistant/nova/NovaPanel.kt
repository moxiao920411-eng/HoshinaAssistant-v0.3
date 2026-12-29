package com.hoshina.assistant.nova

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hoshina.assistant.voice.SpeechToTextManager
import kotlinx.coroutines.delay

@Composable
fun NovaPanel(controller: NovaController) {
    val state by controller.state.collectAsStateWithLifecycle()
    if (!state.open) return
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var input by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var wakeMode by remember { mutableStateOf(false) }
    var wakeUntil by remember { mutableLongStateOf(0L) }
    var wakeStatus by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(true) }
    var lampForm by remember { mutableStateOf(false) }
    var base by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var lampName by remember { mutableStateOf("客廳燈") }
    var entity by remember { mutableStateOf("light.living_room") }
    var clearConfirm by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    val speech = remember {
        SpeechToTextManager(
            context = context,
            onDeviceOnly = true,
            onPartialResult = { wakeStatus = it },
            onFinalResult = { text ->
                if (active) {
                    val now = SystemClock.elapsedRealtime()
                    if (!wakeMode) {
                        controller.submit(text, explicit = true)
                        wakeStatus = ""
                    } else if (NovaParser.hasPrefix(text)) {
                        val command = NovaParser.stripPrefix(text)
                        if (command.isNotEmpty()) {
                            wakeUntil = 0
                            controller.submit(command, explicit = true)
                            wakeStatus = ""
                        } else {
                            wakeUntil = now + 10_000
                            wakeStatus = "已喚醒，請在 10 秒內再次按麥克風說指令。"
                        }
                    } else if (wakeUntil > now) {
                        wakeUntil = 0
                        controller.submit(text, explicit = true)
                        wakeStatus = ""
                    } else {
                        wakeUntil = 0
                        wakeStatus = "請先說「嘿 NOVA」。"
                    }
                }
            },
            onError = { wakeStatus = it },
            onListeningChanged = { listening = it },
        )
    }

    DisposableEffect(owner, speech) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                active = false
                wakeUntil = 0
                speech.cancelListening()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                active = true
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            active = false
            owner.lifecycle.removeObserver(observer)
            speech.destroy()
        }
    }
    LaunchedEffect(wakeUntil) {
        if (wakeUntil > 0) {
            delay((wakeUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            wakeUntil = 0
            wakeStatus = "喚醒已逾時。"
            speech.cancelListening()
        }
    }
    LaunchedEffect(state.pending) { if (state.pending != null) scroll.scrollTo(0) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && active) speech.startListening() else wakeStatus = "未授予麥克風權限。"
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) controller.grantFolder(uri)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) controller.export(uri)
    }

    AlertDialog(
        onDismissRequest = { speech.cancelListening(); controller.close() },
        title = { Text("NOVA · 本機智慧工具") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text("只在本機執行白名單指令。一般 AI 聊天仍由 Hoshina 處理。", style = MaterialTheme.typography.bodySmall)
                state.entries.takeLast(20).forEach { entry ->
                    Text(
                        (if (entry.user) "你： " else "NOVA： ") + entry.text,
                        modifier = Modifier.fillMaxWidth().background(
                            if (entry.user) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            MaterialTheme.shapes.small,
                        ).padding(9.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.pending?.let { command ->
                    HorizontalDivider()
                    Text("確認操作", style = MaterialTheme.typography.titleMedium)
                    Text(controller.describe(command))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { speech.cancelListening(); controller.confirm(context) }) { Text("執行") }
                        OutlinedButton(onClick = controller::cancelPending) { Text("取消") }
                    }
                }
                if (state.busy) Text("正在執行…")
                OutlinedTextField(
                    value = input, onValueChange = { input = it.take(220) },
                    label = { Text("本機指令") }, placeholder = { Text("開啟設定") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy && state.pending == null && !listening,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { controller.submit(input, explicit = true); input = "" },
                        enabled = input.isNotBlank() && !state.busy && state.pending == null && !listening,
                    ) { Text("送出") }
                    OutlinedButton(
                        onClick = {
                            if (listening) speech.cancelListening()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                wakeStatus = "正在收音…"
                                speech.startListening()
                            } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = speech.isAvailable && state.pending == null && !state.busy,
                    ) { Text(if (listening) "停止收音" else "語音指令") }
                }
                if (!speech.isAvailable) Text("此手機沒有可用的 Android 裝置端語音辨識，可使用文字指令。", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("10 秒喚醒詞模式", Modifier.weight(1f))
                    Switch(checked = wakeMode, onCheckedChange = { wakeMode = it; wakeUntil = 0; wakeStatus = ""; speech.cancelListening() })
                }
                Text("僅在本畫面按麥克風後收音，支援「嘿 NOVA 開啟設定」或喚醒後再次按麥克風。", style = MaterialTheme.typography.bodySmall)
                if (wakeStatus.isNotBlank()) Text(wakeStatus, color = MaterialTheme.colorScheme.primary)
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { folder.launch(null) }, enabled = !state.busy) { Text(if (state.folderSelected) "更換資料夾" else "選擇檔案資料夾") }
                    if (state.folderSelected) TextButton(onClick = controller::revokeFolder, enabled = !state.busy) { Text("撤銷授權") }
                }
                OutlinedButton(onClick = { export.launch("hoshina-nova-memory.json") }, enabled = !state.busy) { Text("匯出代號與統計 JSON") }
                TextButton(onClick = { clearConfirm = !clearConfirm }, enabled = !state.busy) { Text("清除 NOVA 記憶") }
                if (clearConfirm) {
                    Text("清除所有 NOVA 代號及統計？此操作不會刪除 Hoshina 聊天或手機檔案。")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { controller.clearMemory(); clearConfirm = false }) { Text("確認清除") }
                        TextButton(onClick = { clearConfirm = false }) { Text("取消") }
                    }
                }
                HorizontalDivider()
                OutlinedButton(onClick = { lampForm = !lampForm }, enabled = !state.busy && state.pending == null) { Text(if (state.lampConfigured) "Home Assistant 已設定" else "設定 Home Assistant 燈光") }
                if (lampForm) {
                    Text("只允許 HTTPS 與 light.* 裝置，權杖不寫入儲存。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(base, { base = it }, label = { Text("HTTPS 主機") }, singleLine = true)
                    OutlinedTextField(token, { token = it }, label = { Text("存取權杖") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(lampName, { lampName = it }, label = { Text("燈名稱（例如 客廳燈）") }, singleLine = true)
                    OutlinedTextField(entity, { entity = it }, label = { Text("Entity ID") }, singleLine = true)
                    Button(onClick = { controller.configureLamp(base, token, lampName, entity); token = "" }) { Text("儲存本次連線") }
                    TextButton(onClick = { controller.clearLamp(); token = "" }) { Text("移除連線") }
                }
            }
        },
        confirmButton = {
            if (state.pending != null) Button(onClick = { speech.cancelListening(); controller.confirm(context) }) { Text("確認執行") }
            else TextButton(onClick = { speech.cancelListening(); controller.close() }) { Text("返回 Hoshina") }
        },
        dismissButton = {
            if (state.pending != null) TextButton(onClick = controller::cancelPending) { Text("取消操作") }
        },
    )
}
