package app.torrtv.web

import app.torrtv.data.subs.SubtitleResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteSubsTest {
    private fun srt(lines: List<String>, count: Int = 60): String {
        val sb = StringBuilder()
        for (i in 0 until count) {
            val s = i * 30
            fun t(x: Int) = String.format("%02d:%02d:%02d,000", x / 3600, x / 60 % 60, x % 60)
            sb.append(i + 1).append('\n').append(t(s)).append(" --> ").append(t(s + 3)).append('\n')
                .append(lines[i % lines.size]).append("\n\n")
        }
        return sb.toString()
    }

    private val bg = listOf(
        "Къде беше цяла нощ? Търсих те навсякъде.", "Не знам какво да ти кажа, съжалявам.",
        "Трябва да тръгваме веднага, преди да е станало късно.", "Ще се върна след малко, чакай ме тук.",
        "Това не е истина, нали? Кажи ми, че не е.", "Всичко ще бъде наред, обещавам ти."
    )
    private val ru = listOf(
        "Где ты был всю ночь? Я искал тебя везде.", "Я не знаю, что тебе сказать, извини.",
        "Нам нужно уходить немедленно, пока не стало поздно.", "Это неправда, да? Скажи мне, что это не так.",
        "Всё будет хорошо, я обещаю тебе.", "Ты слышишь меня? Эй, посмотри на меня."
    )
    private val en = listOf(
        "Where were you all night? I was looking for you.", "I don't know what to tell you, I'm sorry.",
        "We have to go right now, before it's too late.", "I'll be back in a minute, wait for me here.",
        "That's not true, is it? Tell me it's not.", "Everything is going to be okay, I promise you."
    )

    @Test fun theLanguageComesFromTheTextWhenTheSiteDoesNotSayIt() {
        assertEquals("bg", SiteSubs.detect(srt(bg)))
        assertEquals("ru", SiteSubs.detect(srt(ru)))
        assertEquals("en", SiteSubs.detect(srt(en)))
        assertEquals("", SiteSubs.detect(srt(listOf("Dónde estabas toda la noche? Te busqué por todas partes.", "No sé qué decirte, lo siento mucho."))))
        assertEquals("", SiteSubs.detect("1\n00:00:01,000 --> 00:00:02,000\nОк\n"))
    }

    @Test fun onlyWholeSubtitleFilesAreTakenNotStreamPiecesOrShortClips() {
        val full = SiteSubs.analyze(srt(bg))
        assertTrue(full.ok)
        assertEquals("srt", full.ext)
        assertEquals("bg", full.lang)
        val vtt = SiteSubs.analyze("WEBVTT\n\n" + srt(en).replace(',', '.'))
        assertTrue(vtt.ok)
        assertEquals("vtt", vtt.ext)
        assertFalse(SiteSubs.analyze("WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\n\n00:00:01.000 --> 00:00:02.000\nЗдравей\n").ok)
        assertFalse(SiteSubs.analyze(srt(bg, count = 5)).ok)
        assertFalse(SiteSubs.analyze("<html><body>404</body></html>").ok)
    }

    @Test fun languageCodesAndNamesFromSitesAndFileNames() {
        assertEquals("bg", SiteSubs.normLang("bul"))
        assertEquals("bg", SiteSubs.normLang("bg-BG"))
        assertEquals("en", SiteSubs.normLang("eng"))
        assertEquals("en", SiteSubs.normLang("English"))
        assertEquals("es", SiteSubs.normLang("es-419"))
        assertEquals("", SiteSubs.normLang("Subtitles"))
        assertEquals("bg", SiteSubs.langFromName("Български"))
        assertEquals("bg", SiteSubs.langFromName("https://cdn.example.com/subs/Film.2024.bg.srt"))
        assertEquals("en", SiteSubs.langFromName("https://cdn.example.com/subs/movie_eng.vtt?token=1"))
        assertEquals("en", SiteSubs.langFromName("https://cdn.example.com/en.vtt"))
        assertEquals("es", SiteSubs.langFromName("Spanish"))
        assertEquals("bg", SiteSubs.langFromName("BG"))
        assertEquals("", SiteSubs.langFromName("https://cdn.example.com/subs/movie-hd.vtt"))
        assertEquals("", SiteSubs.langFromName("https://cdn.example.com/subs/12345.vtt"))
        assertTrue(SiteSubs.isSubUrl("https://cdn.example.com/a/b.vtt?x=1"))
        assertTrue(SiteSubs.isSubUrl("https://cdn.example.com/a/b.SRT"))
        assertFalse(SiteSubs.isSubUrl("https://cdn.example.com/a/b.vtt.js"))
    }

    private fun search(lang: String, n: String) = SubtitleResult("opensubtitles", "OpenSubtitles", lang, n, n, 0, false, false)

    @Test fun automaticChoiceTakesTheSiteVersionOfEachLanguage() {
        val siteBg = SiteSubs.result("https://cdn.example.com/bg.vtt", "https://p.example.com/e/1", "bg", "p.example.com", "")
        val siteEn = SiteSubs.result("https://cdn.example.com/en.vtt", "https://p.example.com/e/1", "en", "p.example.com", "English")
        val foundBg = search("bg", "Film.2024.1080p.WEB-DL")
        val foundEn = search("en", "Film.2024.1080p.WEB-DL")
        assertEquals(listOf(siteBg, siteEn), SiteSubs.pick(listOf(siteBg, siteEn), listOf(foundBg, foundEn)))
        assertEquals(listOf(foundBg, siteEn), SiteSubs.pick(listOf(siteEn), listOf(foundBg, foundEn)))
        // Нищо не е намерено по име: английските от сайта са резерва.
        assertEquals(listOf(siteEn), SiteSubs.pick(listOf(siteEn), emptyList()))
        assertEquals(listOf(foundBg), SiteSubs.pick(emptyList(), listOf(foundBg)))
        assertEquals("web_track", siteBg.provider)
        assertTrue(siteBg.displayName.contains("точни за това видео"))
    }
}
