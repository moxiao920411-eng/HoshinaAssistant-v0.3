package com.hoshina.assistant.nova

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Only ordinary, exported launcher activities; no shell, arbitrary URI or package-wide access. */
internal class NovaApps(private val context: Context) {
    private val pm = context.packageManager
    @Suppress("DEPRECATION")
    fun discover(query: String): List<NovaApp> {
        val launchers = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                if (!activity.exported || !activity.enabled || activity.packageName == context.packageName ||
                    !activity.permission.isNullOrBlank()) return@mapNotNull null
                NovaApp(info.loadLabel(pm).toString(), activity.packageName, activity.name)
            }.distinctBy { it.packageName to it.activityName }
        val term = query.trim()
        val matches = if (term.isEmpty()) launchers else launchers.filter {
            it.label.contains(term, ignoreCase = true) || it.packageName.contains(term, ignoreCase = true)
        }
        return matches.sortedWith(compareBy<NovaApp> { !it.label.equals(term, ignoreCase = true) }
            .thenBy { !it.packageName.equals(term, ignoreCase = true) }.thenBy { it.label.lowercase() })
    }

    @Suppress("DEPRECATION")
    private fun fingerprint(packageName: String): String? = runCatching {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
        signatures?.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }?.sorted()?.joinToString(":")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Re-read launcher and signing identity after permission selection and immediately before launch. */
    fun resolve(candidate: NovaApp): NovaApp? {
        val current = discover(candidate.packageName).firstOrNull {
            it.packageName == candidate.packageName && it.activityName == candidate.activityName
        } ?: return null
        return current.copy(signer = fingerprint(current.packageName) ?: return null)
    }

    fun intent(app: NovaApp): Intent? {
        val current = resolve(app) ?: return null
        if (current.signer != app.signer) return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(current.packageName, current.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
