package app.torrtv.web

import app.torrtv.core.Http
import app.torrtv.data.subs.SubShift
import app.torrtv.data.subs.SubText
import app.torrtv.data.subs.SubtitleResult
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Субтитрите, които самият сайт зарежда за видеото: те са точно за това видео, затова са първи в списъка.
 * Взимат се български и английски (резерва, ако няма български). Езикът се взима от сайта, от името на файла
 * или, ако не е ясен, от самия текст. Парчета от поток и кратки файлове (реклами) се прескачат.
 */
object SiteSubs {
    /** Езиците, които се взимат от сайтовете: български и английски като резерва. */
    val WANTED = setOf("bg", "en")
    private const val MAX = 4L * 1024 * 1024

    private val client by lazy {
        Http.client.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }

    private val CODES3 = mapOf(
        "bul" to "bg", "eng" to "en", "rus" to "ru", "spa" to "es", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de",
        "ita" to "it", "por" to "pt", "tur" to "tr", "gre" to "el", "ell" to "el", "rum" to "ro", "ron" to "ro", "srp" to "sr",
        "scc" to "sr", "hrv" to "hr", "mac" to "mk", "mkd" to "mk", "ukr" to "uk", "pol" to "pl", "ara" to "ar", "chi" to "zh",
        "zho" to "zh", "jpn" to "ja", "kor" to "ko", "hun" to "hu", "cze" to "cs", "ces" to "cs", "dut" to "nl", "nld" to "nl",
        "swe" to "sv", "nor" to "no", "dan" to "da", "fin" to "fi", "heb" to "he", "slv" to "sl", "slo" to "sk", "slk" to "sk",
        "tha" to "th", "vie" to "vi", "ind" to "id", "may" to "ms", "msa" to "ms", "per" to "fa", "fas" to "fa", "hin" to "hi"
    )

    private val NAMES = listOf(
        "bg" to "bulgarian|българ|bulgarski",
        "en" to "english|англ",
        "ru" to "russian|руск|русс",
        "es" to "spanish|español|espanol|castellano|latino",
        "fr" to "french|français|francais",
        "de" to "german|deutsch",
        "it" to "italian|italiano",
        "pt" to "portuguese|português|portugues|brazil",
        "tr" to "turkish|türkçe|turkce",
        "el" to "greek|ελληνικά",
        "ro" to "romanian|română|romana",
        "sr" to "serbian|srpski|српск",
        "hr" to "croatian|hrvatski",
        "mk" to "macedonian|македон",
        "uk" to "ukrainian|україн|украин",
        "pl" to "polish|polski",
        "ar" to "arabic|العربية",
        "zh" to "chinese|中文",
        "ja" to "japanese|日本語",
        "ko" to "korean|한국어",
        "hu" to "hungarian|magyar",
        "cs" to "czech|čeština|cestina",
        "nl" to "dutch|nederlands",
        "sv" to "swedish|svenska",
        "no" to "norwegian|norsk",
        "da" to "danish|dansk",
        "fi" to "finnish|suomi",
        "he" to "hebrew|עברית",
        "vi" to "vietnamese|tiếng việt",
        "id" to "indonesian|bahasa indonesia",
        "th" to "thai|ไทย",
        "fa" to "persian|farsi|فارسی",
        "hi" to "hindi|हिन्दी"
    ).map { (c, p) -> c to Regex("(?iu)$p") }

    /** Двубуквени кодове, които се приемат в името на файла („hd“, „tv“ и подобни не са език). */
    private val ISO2 = NAMES.map { it.first }.toSet() + setOf("sl", "sk", "ms")

    /** Кодът на езика (bg, en, …) от bg / bul / bg-BG / Bulgarian; "" ако не е код на език. */
    fun normLang(v: String?): String {
        val s = v.orEmpty().trim().lowercase().replace('_', '-')
        if (s.isEmpty()) return ""
        val base = s.substringBefore('-')
        if (base.length == 2 && base.all { it in 'a'..'z' }) return base
        CODES3[base]?.let { return it }
        return NAMES.firstOrNull { it.second.containsMatchIn(s) }?.first ?: ""
    }

    /** Езикът от етикета или името на файла ("Bulgarian", "BG", "film.bg.srt", "eng.vtt"); "" ако не се разбира. */
    fun langFromName(text: String?): String {
        val t = text.orEmpty().trim()
        if (t.isEmpty()) return ""
        NAMES.firstOrNull { it.second.containsMatchIn(t) }?.let { return it.first }
        // Името на файла: последната дума преди разширението (film.bg.vtt, subs_eng.srt, /en.vtt).
        val file = t.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase()
        val words = file.substringBeforeLast('.').split('.', '_', '-', ' ').filter { it.isNotEmpty() }
        val last = words.lastOrNull().orEmpty()
        if (last.length == 3) CODES3[last]?.let { return it }
        if (last.length == 2 && last in ISO2) return last
        // Само етикет от две букви („BG“, „EN“).
        if (t.length == 2 && t.lowercase() in ISO2) return t.lowercase()
        return ""
    }

    /** Адрес на файл със субтитри по разширението (.vtt, .srt, .ass, .ssa). */
    fun isSubUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".vtt") || path.endsWith(".srt") || path.endsWith(".ass") || path.endsWith(".ssa") || path.endsWith(".webvtt")
    }

    /**
     * Езикът от самия текст: кирилица с „ъ“ и без руски/украински/сръбски букви → bg; латиница с много
     * английски думи → en; "" ако не е ясно.
     */
    fun detect(text: String): String {
        val sb = StringBuilder()
        for (line in text.lineSequence()) {
            val l = line.trim()
            if (l.isEmpty() || l.contains("-->") || l.all { it.isDigit() } || l.startsWith("WEBVTT") || l.startsWith("NOTE") ||
                l.startsWith("STYLE") || l.startsWith("[") || l.startsWith("Format:") || l.startsWith("Style:")) continue
            val body = if (l.startsWith("Dialogue:")) l.split(",", limit = 10).getOrNull(9) ?: continue else l
            sb.append(body.replace(Regex("<[^>]*>|\\{[^}]*\\}"), " ")).append(' ')
            if (sb.length > 80_000) break
        }
        val s = sb.toString().lowercase()
        var cyr = 0
        var lat = 0
        for (c in s) {
            if (c in 'а'..'я' || c in "ёѐѝіїєґђјљњћџѓќѕў") cyr++ else if (c in 'a'..'z') lat++
        }
        fun n(chars: String) = s.count { it in chars }
        if (cyr >= 200 && cyr > lat * 2) return when {
            n("ыэё") * 1000 > cyr * 2 -> "ru"
            n("іїєґ") * 1000 > cyr * 2 -> "uk"
            n("ђћ") > 2 || n("јљњџ") * 1000 > cyr * 2 -> "sr"
            n("ѓќѕ") > 2 -> "mk"
            n("ъ") * 1000 > cyr * 8 -> "bg"
            else -> ""
        }
        if (lat >= 200 && lat > cyr * 2) {
            val words = Regex("[a-z']+").findAll(s).map { it.value }.toList()
            if (words.size < 50) return ""
            val hits = words.count { it in EN_WORDS }
            return if (hits * 100 >= words.size * 18) "en" else ""
        }
        return ""
    }

    private val EN_WORDS = setOf(
        "the", "you", "and", "to", "of", "is", "it", "that", "what", "in", "me", "i", "this", "we", "for", "don't", "i'm",
        "have", "your", "my", "be", "not", "on", "with", "are", "was", "just", "know", "do", "he", "she", "they", "can",
        "it's", "all", "get", "here", "there", "right", "got", "like", "want", "go", "come", "yeah", "okay", "him", "her"
    )

    /** Какво е намерено във файла: цели ли са субтитрите (поне 30 реда или до 10-ата минута) и на какъв език. */
    class Analysis(val ok: Boolean, val lang: String, val ext: String, val note: String)

    fun analyze(text: String): Analysis {
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val ext = when {
            t.startsWith("WEBVTT") -> "vtt"
            t.contains("[Script Info]", true) -> "ass"
            Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->").containsMatchIn(t) -> "srt"
            else -> return Analysis(false, "", "", "не е файл със субтитри")
        }
        if (ext == "vtt" && t.contains("X-TIMESTAMP-MAP")) return Analysis(false, "", ext, "парче от поток, не цял файл")
        val cues = if (ext == "ass") Regex("(?m)^Dialogue:").findAll(t).count() else Regex("-->").findAll(t).count()
        val end = try {
            SubShift.lastEndMs(t, ext)
        } catch (_: Exception) {
            0L
        }
        if (cues < 30 && end < 10 * 60_000L) return Analysis(false, "", ext, "твърде кратки ($cues реда)")
        return Analysis(true, detect(t), ext, "$cues реда")
    }

    /** Сваля файла (до 4 MB) със същите заглавки като страницата и го разглежда; null, ако не се отвори. */
    fun inspect(url: String, headers: Map<String, String>, hint: String): Analysis? {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val src = r.body?.source() ?: return null
            src.request(MAX)
            if (src.buffer.size >= MAX) return null
            val bytes = src.buffer.readByteArray()
            return analyze(SubText.decode(bytes, hint.ifBlank { "bg" }))
        }
    }

    /** Записът за списъка в плеъра: най-отгоре, с името на сайта и „точни за това видео“. */
    fun result(url: String, page: String, lang: String, host: String, label: String): SubtitleResult {
        val name = when (lang) {
            "bg" -> "Български"
            "en" -> "English"
            else -> lang.uppercase()
        }
        val extra = label.trim().takeIf { it.isNotBlank() && !it.equals(name, true) && it.length <= 40 }
        return SubtitleResult(
            "web_track", "Субтитри от сайта", lang,
            "$name · от сайта $host (точни за това видео)" + (extra?.let { " · $it" } ?: ""),
            JSONObject().put("url", url).put("page", page).put("lang", lang).toString(), 0, false, false
        )
    }

    /**
     * Кои субтитри да се заредят сами (ако е избрано „Сами“): за всеки език версията от сайта е по-добра от
     * намерената по име. Ако няма български от никъде, английските от сайта влизат като резерва.
     */
    fun pick(site: List<SubtitleResult>, current: List<SubtitleResult>): List<SubtitleResult> {
        if (site.isEmpty()) return current
        val byLang = site.groupBy { it.lang }
        val out = current.map { s -> byLang[s.lang]?.first() ?: s }.toMutableList()
        for (lang in listOf("bg", "en")) if (out.none { it.lang == lang }) byLang[lang]?.first()?.let { out.add(it) }
        return out.distinctBy { it.lang }.take(2)
    }
}
