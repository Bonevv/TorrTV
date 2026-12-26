package app.torrtv.web

import app.torrtv.core.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Преди видеото от сайт да отиде във вградения плеър: това ли е самият филм или епизод?
 *  - реклама, трейлър или откъс (под 10 минути, малък файл) се прескача и се чака следващото видео от страницата;
 *  - защитено видео (DRM, SAMPLE-AES) остава в плеъра на сайта: вграденият не може да го пусне;
 *  - ако сайтът не дава видеото извън страницата (401/403), то също остава в сайта.
 * Ако проверката не успее по друга причина (бавна връзка), видеото се пуска както досега: при грешка
 * вграденият плеър сам се връща в плеъра на сайта.
 */
object StreamCheck {
    const val HLS = 1
    const val FILE = 2
    const val DASH = 3

    /**
     * [ok] - може във вградения плеър; [retry] - отказано само защото е късо или не е видео (реклама, трейлър):
     * следващото видео от страницата може да е филмът; [locked] - защитено или вързано за страницата;
     * [subs] - езиците на субтитрите вътре в плейлиста; [known] - проверката е стигнала до самото видео;
     * [kind] - какво се оказа видеото (плейлист без .m3u8 в адреса, познат по заглавката), 0 = както е намерено.
     */
    class Verdict(
        val ok: Boolean, val note: String, val retry: Boolean = false, val locked: Boolean = false,
        val subs: Set<String> = emptySet(), val known: Boolean = true, val kind: Int = 0
    )

    private const val MIN_SECONDS = 600.0
    private const val MIN_FILE = 60L * 1024 * 1024
    private const val MAX_TEXT = 1024L * 1024

    private val client by lazy {
        Http.client.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS).build()
    }

    fun mime(kind: Int): String = when (kind) {
        HLS -> "application/x-mpegURL"
        DASH -> "application/dash+xml"
        else -> ""
    }

    fun check(url: String, kind: Int, headers: Map<String, String>): Verdict = try {
        when (kind) {
            HLS -> hls(url, headers)
            DASH -> dash(url, headers)
            else -> file(url, headers)
        }
    } catch (e: Locked) {
        Verdict(false, e.message ?: "сайтът не дава видеото", locked = true)
    } catch (e: Exception) {
        Verdict(true, "не се провери (${e.javaClass.simpleName})", known = false)
    }

    private class Locked(msg: String) : Exception(msg)

    private fun request(url: String, headers: Map<String, String>, range: String? = null): okhttp3.Response {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        if (range != null) b.header("Range", range)
        val r = client.newCall(b.build()).execute()
        if (r.code == 401 || r.code == 403 || r.code == 451) {
            r.close()
            throw Locked("сайтът не дава видеото извън страницата (HTTP ${r.code})")
        }
        return r
    }

    private fun text(url: String, headers: Map<String, String>): String? {
        request(url, headers).use {
            if (it.code !in 200..299) return null
            val src = it.body?.source() ?: return null
            src.request(MAX_TEXT)
            return src.buffer.readUtf8(minOf(src.buffer.size, MAX_TEXT))
        }
    }

    private fun hls(url: String, headers: Map<String, String>): Verdict {
        val master = text(url, headers) ?: return Verdict(true, "плейлистът не се прочете", known = false)
        if (!master.trimStart().startsWith("#EXTM3U")) return Verdict(false, "не е плейлист", retry = true)
        val subs = subtitleLangs(master)
        val variant = firstVariant(master)
        val media = if (variant == null) master else {
            val abs = url.toHttpUrlOrNull()?.resolve(variant)?.toString()
                ?: return Verdict(true, "непознат адрес на качеството", subs = subs, known = false)
            text(abs, headers) ?: return Verdict(true, "качеството не се прочете", subs = subs, known = false)
        }
        val m = media(media)
        return Verdict(m.ok, m.note, m.retry, m.locked, subs, m.known)
    }

    private fun dash(url: String, headers: Map<String, String>): Verdict {
        val mpd = text(url, headers) ?: return Verdict(true, "описанието не се прочете", known = false)
        return mpd(mpd)
    }

    private fun file(url: String, headers: Map<String, String>): Verdict {
        request(url, headers, "bytes=0-0").use {
            val type = it.header("Content-Type").orEmpty().lowercase()
            // <video> с плейлист без .m3u8 в адреса (браузърът го пуска сам): истинският вид е по заглавката.
            if (type.contains("mpegurl")) return hls(url, headers).let { v -> Verdict(v.ok, v.note, v.retry, v.locked, v.subs, v.known, HLS) }
            if (type.contains("dash+xml")) return dash(url, headers).let { v -> Verdict(v.ok, v.note, v.retry, v.locked, v.subs, v.known, DASH) }
            if (type.startsWith("text/html") || type.startsWith("image/")) return Verdict(false, "не е видео ($type)", retry = true)
            val total = it.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: it.header("Content-Length")?.toLongOrNull()?.takeIf { _ -> it.code == 200 }
            if (it.code !in 200..299 || total == null) return Verdict(true, "размерът не се разбра", known = false)
            return if (total >= MIN_FILE) Verdict(true, "файл ${total / (1024 * 1024)} MB")
            else Verdict(false, "малък файл ${total / (1024 * 1024)} MB - реклама или трейлър", retry = true)
        }
    }

    /** Първото качество в главния плейлист или null, ако това вече е самото видео. */
    fun firstVariant(master: String): String? {
        val lines = master.lines()
        for (i in lines.indices) if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
            return lines.drop(i + 1).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        }
        return null
    }

    /** Езиците на субтитрите в главния плейлист (bg, en или друг двубуквен код). */
    fun subtitleLangs(master: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (line in master.lineSequence()) {
            if (!line.startsWith("#EXT-X-MEDIA:") || attr(line, "TYPE") != "SUBTITLES") continue
            val lang = SiteSubs.normLang(attr(line, "LANGUAGE")).ifBlank { SiteSubs.langFromName(attr(line, "NAME")) }
            if (lang.isNotBlank()) out += lang
        }
        return out
    }

    /** Самото видео: колко е дълго и дали е защитено. */
    fun media(text: String): Verdict {
        if (!text.trimStart().startsWith("#EXTM3U")) return Verdict(false, "не е плейлист", retry = true)
        if (text.contains("METHOD=SAMPLE-AES", true) || Regex("KEYFORMAT=\"(?!identity)", RegexOption.IGNORE_CASE).containsMatchIn(text))
            return Verdict(false, "защитено видео", locked = true)
        var seconds = 0.0
        var parts = 0
        for (l in text.lineSequence()) {
            val t = l.trim()
            if (t.startsWith("#EXTINF:")) {
                seconds += t.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                parts++
            }
        }
        val min = (seconds / 60).toInt()
        return when {
            parts == 0 -> Verdict(false, "празен плейлист", retry = true)
            !text.contains("#EXT-X-ENDLIST") && seconds < MIN_SECONDS -> Verdict(false, "не е цял филм (на живо или откъс)", retry = true)
            seconds < MIN_SECONDS -> Verdict(false, "само $min мин - реклама или трейлър", retry = true)
            else -> Verdict(true, "$min мин")
        }
    }

    /** DASH: защитено ли е и колко е дълго (ако го пише). */
    fun mpd(text: String): Verdict {
        if (!text.contains("<MPD")) return Verdict(false, "не е видео", retry = true)
        if (text.contains("<ContentProtection")) return Verdict(false, "защитено видео", locked = true)
        val d = Regex("mediaPresentationDuration=\"([^\"]+)\"").find(text)?.groupValues?.get(1)
        val s = d?.let { isoSeconds(it) } ?: return Verdict(true, "без дължина")
        return if (s >= MIN_SECONDS) Verdict(true, "${(s / 60).toInt()} мин")
        else Verdict(false, "само ${(s / 60).toInt()} мин - реклама или трейлър", retry = true)
    }

    /** PT1H2M3.5S → секунди (null, ако не е такъв запис). */
    fun isoSeconds(v: String): Double? {
        val m = Regex("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:([\\d.]+)S)?)?$").find(v.trim()) ?: return null
        val (dd, h, mm, s) = m.destructured
        return (dd.toDoubleOrNull() ?: 0.0) * 86400 + (h.toDoubleOrNull() ?: 0.0) * 3600 +
            (mm.toDoubleOrNull() ?: 0.0) * 60 + (s.toDoubleOrNull() ?: 0.0)
    }

    internal fun attr(line: String, key: String): String {
        val m = Regex("(?:^|[:,])" + key + "=(\"([^\"]*)\"|[^,]*)").find(line) ?: return ""
        return m.groupValues[2].ifEmpty { m.groupValues[1] }.trim()
    }
}
