package com.hoshina.assistant.nova

import org.junit.Assert.*
import org.junit.Test

class NovaParserTest {
    @Test fun prefixAndAllowedActions() {
        assertTrue(NovaParser.hasPrefix("嘿 NOVA 開啟設定"))
        assertEquals(NovaCommand.Open(AppTarget.SETTINGS), NovaParser.parse("嘿 NOVA 開啟設定"))
        assertEquals(NovaCommand.WebSearch("小幸運", true), NovaParser.parse("播放 小幸運"))
        assertEquals(NovaCommand.FileSearch("報告"), NovaParser.parse("搜尋檔案 報告"))
    }
    @Test fun rejectsArbitraryActions() {
        assertNull(NovaParser.parse("請問怎麼開啟設定？"))
        assertEquals(NovaCommand.Unsupported, NovaParser.parse("刪除檔案"))
        assertNull(NovaParser.parse("開啟 com.unknown.package"))
        assertFalse(NovaParser.canStoreAlias(NovaCommand.Alias("A")))
        assertFalse(NovaParser.canStoreAlias(NovaCommand.SetAlias("A", "開啟設定")))
    }
    @Test fun aliasAndLamp() {
        assertEquals(NovaCommand.SetAlias("A", "開啟設定"), NovaParser.parse("設定代號 a 是 開啟設定"))
        assertEquals(NovaCommand.Alias("A"), NovaParser.parse("代號 a"))
        assertEquals(NovaCommand.Light("客廳燈", false), NovaParser.parse("關閉客廳燈"))
    }
}
