package com.hoshina.assistant.reminder

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Ask only when the user taps the appropriate control; never launch permissions on startup. */
@Composable
fun ReminderPermissionControls() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var notifications by remember { mutableStateOf(ReminderPermissionHelper.hasNotificationPermission(context)) }
    var alarms by remember { mutableStateOf(ReminderPermissionHelper.canScheduleExactAlarms(context)) }
    var message by remember { mutableStateOf("") }
    fun refresh() {
        notifications = ReminderPermissionHelper.hasNotificationPermission(context)
        alarms = ReminderPermissionHelper.canScheduleExactAlarms(context)
    }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refresh()
        message = if (it) "已允許通知。" else "未允許通知；可從 Android 設定變更。"
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("通知：${if (notifications) "已允許" else "未允許"}")
        if (!notifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OutlinedButton(onClick = { grant.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("請求通知權限") }
        }
        OutlinedButton(onClick = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { message = "無法開啟通知設定。" }
        }) { Text("管理通知") }
        Text("精準提醒：${if (alarms) "已允許" else "未允許"}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(ReminderPermissionHelper.exactAlarmSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { message = "無法開啟精準提醒設定。" }
            }) { Text("管理精準提醒授權") }
        }
        if (message.isNotEmpty()) Text(message)
    }
}
