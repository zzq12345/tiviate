package app.tiviate.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class I18nTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun backToEnglish() = I18n.use(context, "en")

    /** A device in Portuguese gets European Portuguese, except in Brazil (pull request #11). */
    @Test
    fun portugueseOutsideBrazilIsEuropeanPortuguese() {
        assertEquals("pt-PT", I18n.tagFor(Locale("pt", "PT")))
        assertEquals("pt-PT", I18n.tagFor(Locale("pt")))
        assertEquals("pt-BR", I18n.tagFor(Locale("pt", "BR")))
        assertEquals("de", I18n.tagFor(Locale.GERMANY))
    }

    /** Reddit (LAUNCHdano): American English says "program"; other English devices keep "programme". */
    @Test
    fun americanEnglishSaysProgram() {
        assertEquals("en-US", I18n.tagFor(Locale.US))
        assertEquals("en", I18n.tagFor(Locale.UK))
        I18n.use(context, "en-US")
        assertEquals("No program information", t("No programme information"))
        assertEquals("Favorites", t("Favorites"))
        I18n.use(context, "en")
        assertEquals("No programme information", t("No programme information"))
    }

    @Test
    fun upmixHasALabelAndAnExplanationInEveryNonEnglishLanguage() {
        val label = "Upmix stereo to 5.1"
        val help = "Requires 5.1 PCM output. Passthrough skips the effect. Tunneling is suspended while upmix is on."
        for ((tag, _) in I18n.LANGUAGES) {
            if (tag == "en" || tag == "en-US") continue
            I18n.use(context, tag)
            assertTrue(tag, t(label) != label && t(label).contains("5.1"))
            assertTrue(tag, t(help) != help && t(help).contains("PCM"))
        }
    }

    /** Traditional Chinese is offered, loads, and a Taiwan/Hong Kong device gets it by itself. */
    @Test
    fun traditionalChineseIsOfferedAndLoads() {
        assertTrue(I18n.LANGUAGES.any { it.first == "zh-Hant" && it.second == "繁體中文" })
        assertEquals("zh-Hant", I18n.tagFor(Locale.TAIWAN))
        assertEquals("zh-Hant", I18n.tagFor(Locale("zh", "HK")))
        assertEquals("zh-Hant", I18n.tagFor(Locale.forLanguageTag("zh-Hant")))
        assertEquals("zh", I18n.tagFor(Locale.SIMPLIFIED_CHINESE))
        assertEquals("zh", I18n.tagFor(Locale("zh")))
        I18n.use(context, "zh-Hant")
        assertEquals("設定", t("Settings"))
        assertEquals("一般", t("General"))
        assertEquals("播放清單", t("Playlists"))
        assertEquals("新增其他播放清單", t("Add another playlist"))
        assertEquals("無節目資訊", t("No programme information"))
        assertEquals("錄影", t("Recording settings"))
        assertEquals("音軌", t("Audio track"))
        I18n.use(context, "zh-TW")
        assertEquals("zh-Hant", I18n.current)
        assertEquals("設定", t("Settings"))
    }

    /** A stored or restored tag means the offered language it names, and sync errors translate. */
    @Test
    fun storedTagsNormalizeAndSyncErrorsTranslate() {
        assertEquals("zh-Hant", I18n.normalize("zh-TW"))
        assertEquals("zh-Hant", I18n.normalize("zh_HK"))
        assertEquals("zh", I18n.normalize("zh-CN"))
        assertEquals("zh", I18n.normalize("zh-Hans-CN"))
        assertEquals("pt-PT", I18n.normalize("pt"))
        assertEquals("en", I18n.normalize("en-GB"))
        assertEquals("zh-Hant", I18n.normalize("ZH-hant"))
        I18n.use(context, "zh-Hant")
        assertEquals("節目指南下載失敗：HTTP 404", t("Guide download failed: HTTP 404"))
        assertEquals("播放清單下載失敗：逾時", t("Playlist download failed: timeout"))
        assertEquals("節目指南裡沒有頻道 — 這是 XMLTV 檔案嗎？", t("Guide has no channels — is this an XMLTV file?"))
        I18n.use(context, "zh")
        assertEquals("节目指南下载失败：HTTP 404", t("Guide download failed: HTTP 404"))
    }

    @Test
    fun europeanPortugueseIsOfferedAndLoads() {
        assertTrue(I18n.LANGUAGES.any { it.first == "pt-PT" })
        I18n.use(context, "pt-PT")
        assertEquals("Prima Voltar novamente para sair", t("Press Back again to exit"))
    }

    @Test
    fun mcpStringsExistInEveryNonEnglishLanguage() {
        val label = "MCP server"
        val skillLabel = "Skill server (REST API)"
        val caption = "Lets an external AI assistant on your Wi-Fi configure and control Tiviate using your fixed code. Off by default; turn off when not needed."
        val requireCode = "Set a fixed code first (at least 6 digits)."
        val restoreNotice = "Sent from a device on your network. It replaces the playlists, favourites and settings on this TV."
        for ((tag, _) in I18n.LANGUAGES) {
            if (tag == "en" || tag == "en-US") continue
            I18n.use(context, tag)
            assertTrue(tag, t(label).contains("MCP"))
            assertTrue(tag, t(skillLabel) != skillLabel && t(skillLabel).contains("REST"))
            assertTrue(tag, t(caption) != caption && t(caption).isNotBlank())
            assertTrue(tag, t(requireCode) != requireCode && t(requireCode).contains("6"))
            assertTrue(tag, t(restoreNotice) != restoreNotice && t(restoreNotice).isNotBlank())
        }
    }
}
