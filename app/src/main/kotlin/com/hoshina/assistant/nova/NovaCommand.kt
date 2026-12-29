package com.hoshina.assistant.nova

/** Deliberately deterministic: model replies are never interpreted as device commands. */
sealed interface NovaCommand {
    data object Help : NovaCommand
    data object Status : NovaCommand
    data object Habits : NovaCommand
    data object Memory : NovaCommand
    data object Permissions : NovaCommand
    data class OpenNamed(val name: String) : NovaCommand
    /** Internal only: emitted after selecting a real launcher activity, never parsed from model text. */
    data class LaunchApp(val app: NovaApp) : NovaCommand
    data class Open(val target: AppTarget) : NovaCommand
    data class WebSearch(val query: String, val youtube: Boolean = false) : NovaCommand
    data class FileSearch(val query: String) : NovaCommand
    data class SetAlias(val name: String, val command: String) : NovaCommand
    data class Alias(val name: String) : NovaCommand
    data class Light(val name: String, val enabled: Boolean) : NovaCommand
    data object Unsupported : NovaCommand
}

data class NovaApp(val label: String, val packageName: String, val activityName: String, val signer: String = "")
data class NovaAppGrant(val label: String, val packageName: String, val signer: String) {
    fun matches(app: NovaApp): Boolean = signer.isNotBlank() && packageName == app.packageName && signer == app.signer
}

enum class AppTarget(val display: String) {
    SETTINGS("設定"), BROWSER("瀏覽器"), CAMERA("相機"), CALCULATOR("計算機"),
    FILES("檔案"), YOUTUBE("YouTube")
}

object NovaParser {
    private val prefix = Regex("""^(?:嘿|嗨|hey|hi)?[\s，,：:]*nova(?:[\s，,：:]+|$)""", RegexOption.IGNORE_CASE)
    private val chineseWake = Regex("""^(?:嘿|嗨)\s*(?:諾瓦|诺瓦)[\s，,：:]*""")
    private val aliasPattern = Regex("""^設定代號\s*([A-Za-z0-9_\-]{1,20})\s*(?:是|為|=)\s*(.{1,160})$""")
    private val recallPattern = Regex("""^代號\s*([A-Za-z0-9_\-]{1,20})$""")
    private val openPattern = Regex("""^(?:請|幫我)?\s*(?:開啟|打開|開啟手機)\s*(設定|瀏覽器|相機|計算機|計算器|檔案|檔案管理員|youtube)$""", RegexOption.IGNORE_CASE)
    private val invalid = Regex("""^(?:請|幫我)?\s*(?:關機|重新啟動|刪除|關閉程式|關閉瀏覽器|執行指令|執行shell|執行命令)""", RegexOption.IGNORE_CASE)

    fun hasPrefix(input: String): Boolean = prefix.containsMatchIn(input.trim()) || chineseWake.containsMatchIn(input.trim())
    fun stripPrefix(input: String): String = input.trim().replaceFirst(prefix, "").replaceFirst(chineseWake, "").trim()

    fun parse(input: String): NovaCommand? {
        val text = stripPrefix(input).trim().trimEnd('。', '！', '!')
        if (text.isEmpty()) return if (hasPrefix(input)) NovaCommand.Help else null
        if (text.length > 200) return null
        if (invalid.containsMatchIn(text)) return NovaCommand.Unsupported
        when (text.lowercase()) {
            "功能", "指令", "幫助", "help" -> return NovaCommand.Help
            "顯示狀態", "本機狀態", "nova狀態" -> return NovaCommand.Status
            "顯示習慣", "查看習慣", "習慣建議" -> return NovaCommand.Habits
            "顯示代號", "查看代號", "長期記憶" -> return NovaCommand.Memory
            "權限管理", "顯示權限", "管理授權" -> return NovaCommand.Permissions
        }
        aliasPattern.matchEntire(text)?.let { return NovaCommand.SetAlias(it.groupValues[1].uppercase(), it.groupValues[2]) }
        recallPattern.matchEntire(text)?.let { return NovaCommand.Alias(it.groupValues[1].uppercase()) }
        openPattern.matchEntire(text)?.let {
            val target = when (it.groupValues[1].lowercase()) {
                "設定" -> AppTarget.SETTINGS
                "瀏覽器" -> AppTarget.BROWSER
                "相機" -> AppTarget.CAMERA
                "計算機", "計算器" -> AppTarget.CALCULATOR
                "檔案", "檔案管理員" -> AppTarget.FILES
                else -> AppTarget.YOUTUBE
            }
            return NovaCommand.Open(target)
        }
        Regex("""^(?:搜尋檔案|找檔案)\s*(.{1,100})$""").matchEntire(text)?.let {
            return NovaCommand.FileSearch(it.groupValues[1].trim())
        }
        Regex("""^(?:請|幫我)?\s*(?:搜尋\s*youtube|youtube\s*搜尋|播放)\s*(.{1,120})$""", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { return NovaCommand.WebSearch(it.groupValues[1].trim(), youtube = true) }
        Regex("""^(?:搜尋網路|網路搜尋|上網搜尋)\s*(.{1,120})$""").matchEntire(text)?.let {
            return NovaCommand.WebSearch(it.groupValues[1].trim())
        }
        Regex("""^(?:打開|開啟|關閉|關掉)\s*(.{1,30}燈)$""").matchEntire(text)?.let {
            return NovaCommand.Light(it.groupValues[1].trim(), text.startsWith("打開") || text.startsWith("開啟"))
        }
        // Unlisted app names become a permission request, never an arbitrary intent.
        Regex("""^(?:請|幫我)?\s*(?:開啟|打開)\s*([\p{L}\p{N} ._+\-]{1,80})$""", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { return NovaCommand.OpenNamed(it.groupValues[1].trim()) }
        return null
    }

    /** Aliases only point to one deterministically parsed non-management command. */
    fun canStoreAlias(command: NovaCommand): Boolean = when (command) {
        is NovaCommand.Open, is NovaCommand.OpenNamed, is NovaCommand.WebSearch, is NovaCommand.FileSearch, is NovaCommand.Light,
        NovaCommand.Status, NovaCommand.Habits -> true
        else -> false
    }
}
