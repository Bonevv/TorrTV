package app.torrtv.web

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.torrtv.core.AppLog
import app.torrtv.core.Http
import app.torrtv.core.Http.await
import app.torrtv.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Кои уеб сайтове за филми и сериали работят от ТОЗИ телевизор.
 *  - На 15 дни, тихо, всеки сайт се пробва с един известен филм и сериал (както „Провери уеб сайтовете“).
 *  - Истинското гледане също се брои: тръгнало видео е успех, неотворена страница или грешка е неуспех.
 *  - Мъртвите и тези с 3 неуспеха подред отиват най-долу в списъка. Нищо не се трие.
 *  - Всеки сайт се включва и изключва от Настройки → Откъде се гледа.
 *  - Помни се на кой сайт е тръгнало всяко заглавие: следващия път той е първи.
 * Българските сайтове са по друга схема (каталози и оригинални плеъри) и не минават оттук.
 */
object WebHealth {
    const val PERIOD_MS = 15L * 24 * 3600 * 1000
    /** Колко време се помни, че сайтът е дал субтитри. */
    private const val SUBS_MS = 60L * 24 * 3600 * 1000
    private const val KEEP_TITLES = 400

    enum class State(val code: String) {
        UNKNOWN("?"), OK("ok"), BOT("bot"), SLOW("slow"), DEAD("dead");

        companion object {
            fun of(c: String): State = values().firstOrNull { it.code == c } ?: UNKNOWN
        }
    }

    class Site(val host: String) {
        var on = true
        var state = State.UNKNOWN
        var note = ""
        var checkedAt = 0L
        /** Последните до 10 истински резултата, най-новият накрая: 1 = видеото тръгна, 0 = не тръгна. */
        var recent = ""
        /** Неуспехи подред при истинско гледане. */
        var streak = 0
        var nativeOk = 0
        var nativeFail = 0
        var subsLang = ""
        var subsAt = 0L

        /** Не отговори на проверката или не тръгна 3 пъти подред: отива най-долу. */
        val dead: Boolean get() = state == State.DEAD || state == State.SLOW || streak >= 3
        val score: Int get() = recent.count { it == '1' } * 2 - recent.count { it == '0' }

        fun toJson(): JSONObject = JSONObject().put("on", on).put("st", state.code).put("note", note).put("at", checkedAt)
            .put("r", recent).put("k", streak).put("no", nativeOk).put("nf", nativeFail).put("sl", subsLang).put("sa", subsAt)

        companion object {
            fun of(host: String, j: JSONObject) = Site(host).apply {
                on = j.optBoolean("on", true)
                state = State.of(j.optString("st"))
                note = j.optString("note")
                checkedAt = j.optLong("at")
                recent = j.optString("r").filter { it == '0' || it == '1' }.takeLast(10)
                streak = j.optInt("k")
                nativeOk = j.optInt("no")
                nativeFail = j.optInt("nf")
                subsLang = j.optString("sl")
                subsAt = j.optLong("sa")
            }
        }
    }

    /** Всичко, което се помни: сайтовете, кога е последната проверка и на кой сайт е тръгнало всяко заглавие. */
    class Book {
        val sites = LinkedHashMap<String, Site>()
        val titles = object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > KEEP_TITLES
        }
        var lastRun = 0L

        fun site(host: String): Site = sites.getOrPut(host) { Site(host) }

        /** [count] - броене като ново гледане; false, ако същото видео вече е броено в страницата. */
        fun played(host: String, title: String?, native: Boolean, count: Boolean = true) {
            val s = site(host)
            if (count) s.recent = (s.recent + "1").takeLast(10)
            s.streak = 0
            if (native) s.nativeOk++
            if (!title.isNullOrBlank()) titles[title] = host
        }

        fun failed(host: String) {
            val s = site(host)
            s.recent = (s.recent + "0").takeLast(10)
            s.streak++
        }

        fun nativeFailed(host: String) {
            site(host).nativeFail++
        }

        /** Субтитрите от сайта: българските не се сменят с английски, освен ако са отпреди 60 дни. */
        fun subs(host: String, lang: String, now: Long) {
            val s = site(host)
            if (s.subsLang == "bg" && lang != "bg" && now - s.subsAt < SUBS_MS) return
            s.subsLang = lang
            s.subsAt = now
        }

        fun checked(host: String, state: State, note: String, now: Long) {
            val s = site(host)
            s.state = state
            s.note = note
            s.checkedAt = now
            // Сайт, който пак отговаря, получава нов шанс след лоша поредица.
            if (state == State.OK || state == State.BOT) s.streak = minOf(s.streak, 2)
        }

        fun toJson(): String {
            val s = JSONObject()
            sites.forEach { (h, v) -> s.put(h, v.toJson()) }
            val t = JSONArray()
            titles.forEach { (k, v) -> t.put(JSONArray().put(k).put(v)) }
            return JSONObject().put("v", 1).put("last", lastRun).put("sites", s).put("titles", t).toString()
        }

        companion object {
            fun parse(text: String?): Book {
                val b = Book()
                if (text.isNullOrBlank()) return b
                try {
                    val j = JSONObject(text)
                    b.lastRun = j.optLong("last")
                    val s = j.optJSONObject("sites")
                    s?.keys()?.forEach { h -> s.optJSONObject(h)?.let { b.sites[h] = Site.of(h, it) } }
                    val t = j.optJSONArray("titles")
                    if (t != null) for (i in 0 until t.length()) {
                        val p = t.optJSONArray(i) ?: continue
                        val k = p.optString(0)
                        val v = p.optString(1)
                        if (k.isNotBlank() && v.isNotBlank()) b.titles[k] = v
                    }
                } catch (e: Exception) {
                    AppLog.w("webhealth", "развален запис - започвам наново", e)
                }
                return b
            }
        }
    }

    // ---------- Подредба ----------

    /** Ключът на заглавието: сериалът се помни като цяло (един сайт обикновено има всички епизоди). */
    fun titleKey(tv: Boolean, tmdb: Int): String? = if (tmdb > 0) (if (tv) "t:" else "m:") + tmdb else null

    /**
     * Изключените сайтове отпадат. Първи е сайтът, на който заглавието е тръгнало последно; после работещите по
     * това колко често тръгват; накрая мъртвите. При равни остава редът от списъка (профила).
     */
    fun order(list: List<WebSources.Source>, book: Book, title: String?): List<WebSources.Source> {
        val pref = title?.let { book.titles[it] }
        return list.withIndex()
            .filter { book.sites[it.value.host]?.on != false }
            .sortedWith(compareBy<IndexedValue<WebSources.Source>>(
                { tier(book.sites[it.value.host], it.value.host == pref) },
                { -(book.sites[it.value.host]?.score ?: 0) },
                { it.index }
            ))
            .map { it.value }
    }

    private fun tier(s: Site?, preferred: Boolean): Int = when {
        s?.dead == true -> 2
        preferred -> 0
        else -> 1
    }

    // ---------- Състоянието на телевизора ----------

    private var store: android.content.SharedPreferences? = null
    private var loaded: Book? = null
    private val saveLock = Any()

    /** Брояч за екраните: сменя се при всяка промяна. */
    var tick by mutableIntStateOf(0)
        private set

    @Volatile
    var checking = false
        private set

    private fun book(): Book = synchronized(saveLock) {
        loaded ?: run {
            val sp = app.torrtv.state.Graph.app.getSharedPreferences("web_health", Context.MODE_PRIVATE)
            store = sp
            Book.parse(sp.getString("data", null)).also { loaded = it }
        }
    }

    private fun change(block: (Book) -> Unit) {
        try {
            synchronized(saveLock) {
                val b = book()
                block(b)
                store?.edit()?.putString("data", b.toJson())?.apply()
            }
            tick++
        } catch (e: Exception) {
            AppLog.w("webhealth", "записът не стана", e)
        }
    }

    /** Сайтовете от списъка за филми и сериали (без българските и без VAPlayer API): само тях следим. */
    fun hosts(prefs: Prefs): List<String> =
        (WebSources.templates(prefs, false) + WebSources.templates(prefs, true)).filterNot { isApiTemplate(it) }
            .map { WebSources.hostOf(it) }.distinct()

    private fun isApiTemplate(t: String): Boolean =
        WebApiClient.isApi(t.replace("{tmdb}", "1").replace("{imdb}", "tt1").replace("{season}", "1").replace("{episode}", "1"))

    fun isOn(host: String): Boolean = try {
        synchronized(saveLock) { book().sites[host]?.on != false }
    } catch (_: Exception) {
        true
    }

    fun setOn(host: String, on: Boolean) = change { it.site(host).on = on }

    fun ordered(list: List<WebSources.Source>, title: String?): List<WebSources.Source> = try {
        synchronized(saveLock) { order(list, book(), title) }
    } catch (_: Exception) {
        list
    }

    /** Копие на записа за даден сайт (за екраните). */
    fun site(host: String): Site? = try {
        synchronized(saveLock) { book().sites[host]?.let { Site.of(host, it.toJson()) } }
    } catch (_: Exception) {
        null
    }

    fun preferred(title: String?): String? = if (title == null) null else try {
        synchronized(saveLock) { book().titles[title] }
    } catch (_: Exception) {
        null
    }

    val lastRun: Long
        get() = try {
            synchronized(saveLock) { book().lastRun }
        } catch (_: Exception) {
            0L
        }

    private fun tracked(host: String): Boolean = try {
        host in hosts(app.torrtv.state.Graph.prefs)
    } catch (_: Exception) {
        false
    }

    /** Кога последно е тръгнало видео от сайта (в паметта): страницата и вграденият плеър не се броят два пъти. */
    private val lastPlay = HashMap<String, Long>()

    fun played(host: String, title: String?, native: Boolean) {
        if (!tracked(host)) return
        val now = System.currentTimeMillis()
        val again = synchronized(lastPlay) { (lastPlay[host]?.let { now - it < 10 * 60_000L } == true).also { lastPlay[host] = now } }
        AppLog.d("webhealth", "$host: тръгна" + if (native) " във вградения плеър" else " в сайта")
        change { it.played(host, title, native, count = !again) }
    }

    fun failed(host: String, why: String) {
        if (!tracked(host)) return
        AppLog.d("webhealth", "$host: не тръгна ($why)")
        change { it.failed(host) }
    }

    fun nativeFailed(host: String) {
        if (!tracked(host)) return
        change { it.nativeFailed(host) }
    }

    fun subs(host: String, lang: String) {
        if (!tracked(host) || lang !in setOf("bg", "en")) return
        change { it.subs(host, lang, System.currentTimeMillis()) }
    }

    /** Кратко описание за списъка с източници: работи ли, тръгва ли във вградения плеър, има ли субтитри. */
    fun note(s: WebSources.Source, title: String?): String {
        if (s.bgAudio || s.playerOnly || s.originalPlayer || s.direct) return ""
        val site = site(s.host) ?: return ""
        val out = ArrayList<String>()
        if (!site.on) out.add("изключен")
        if (site.dead) out.add(if (site.streak >= 3 && site.state != State.DEAD && site.state != State.SLOW) "✗ не тръгна последните пъти" else "✗ не отговаря")
        else if (title != null && preferred(title) == s.host) out.add("★ тук тръгна последно")
        out.addAll(badges(site))
        return out.joinToString(" · ")
    }

    /** Какво се знае от гледането: тръгва ли във вградения плеър, дава ли сайтът субтитри. */
    fun badges(site: Site): List<String> {
        val out = ArrayList<String>()
        if (site.nativeOk > 0 && site.nativeOk >= site.nativeFail) out.add("вграден плеър ✓")
        else if (site.nativeFail >= 2 && site.nativeFail > site.nativeOk) out.add("само в плеъра на сайта")
        if (site.subsAt > 0 && System.currentTimeMillis() - site.subsAt < SUBS_MS)
            out.add(if (site.subsLang == "bg") "БГ субтитри ✓" else "EN субтитри ✓")
        return out
    }

    /** Ред за списъка в Настройки. */
    fun line(site: Site?): String {
        if (site == null || site.checkedAt == 0L) return if (site != null && site.streak >= 3) "✗ не тръгна 3 пъти подред" else "още не е проверяван"
        val date = java.text.SimpleDateFormat("d.MM", java.util.Locale.ROOT).format(java.util.Date(site.checkedAt))
        val head = when (site.state) {
            State.OK -> "✓ отговаря"
            State.BOT -> "? защита от ботове"
            State.SLOW -> "⏱ не отговори навреме"
            State.DEAD -> "✗ " + site.note.ifBlank { "не отговаря" }
            State.UNKNOWN -> "не е проверяван"
        }
        val tail = if (site.streak >= 3 && site.state != State.DEAD) " · не тръгна 3 пъти подред" else ""
        return "$head · $date$tail"
    }

    // ---------- Проверката ----------

    class Result(val host: String, val state: State, val line: String)

    /** Текстът от проверката (както в Диагностика) → състояние. */
    fun stateOf(line: String): State = when {
        line.startsWith("✓") -> State.OK
        line.startsWith("?") -> State.BOT
        line.startsWith("⏱") -> State.SLOW
        line.startsWith("✗") -> State.DEAD
        else -> State.UNKNOWN
    }

    /** Филмът и сериалът се сливат: ако едното отговаря, сайтът е жив. */
    fun merge(a: State, b: State): State = listOf(State.OK, State.BOT, State.SLOW, State.DEAD, State.UNKNOWN)
        .first { it == a || it == b }

    fun due(now: Long): Boolean = now - lastRun >= PERIOD_MS

    private val runLock = Mutex()

    /**
     * Отваря всеки сайт с Inception и Игра на тронове 1x1 от ТОЗИ телевизор и записва кой отговаря.
     * [report] получава редовете за Диагностика. След проверката резултатът отива и в профила (ако има такъв).
     */
    suspend fun check(prefs: Prefs, report: (String) -> Unit = {}): List<Result> {
        if (!runLock.tryLock()) {
            report("Проверката вече върви.")
            return emptyList()
        }
        checking = true
        tick++
        try {
            val client = Http.client.newBuilder()
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
                .build()
            val states = LinkedHashMap<String, State>()
            val notes = LinkedHashMap<String, String>()
            for (tv in listOf(false, true)) {
                report(if (tv) "— Уеб сайтове: сериали (Игра на тронове 1x1) —" else "— Уеб сайтове: филми (Inception) —")
                val list = WebSources.templates(prefs, tv).mapNotNull { t ->
                    val url = t.replace("{tmdb}", if (tv) "1399" else "27205").replace("{imdb}", if (tv) "tt0944947" else "tt1375666")
                        .replace("{season}", "1").replace("{episode}", "1")
                    if (WebSubtitleProvider.publicUrl(url) && !WebApiClient.isApi(url)) url else null
                }.distinct()
                if (list.isEmpty()) {
                    report("• Няма уеб сайтове в списъка.")
                    continue
                }
                val gate = Semaphore(6)
                val lines = coroutineScope { list.map { u -> async { gate.withPermit { u to probeSite(client, u) } } }.awaitAll() }
                for ((u, line) in lines) {
                    report(line)
                    val host = WebSources.hostOf(u)
                    val st = stateOf(line)
                    val prev = states[host]
                    states[host] = if (prev == null) st else merge(prev, st)
                    if (prev == null || states[host] == st) notes[host] = line.substringAfter(": ", "").substringBefore(" (").take(80)
                }
                val ok = lines.count { it.second.startsWith("✓") }
                report("Отговарят $ok от ${list.size}. „?“ значи защита от ботове - в приложението често върви.")
            }
            val now = System.currentTimeMillis()
            change { b ->
                states.forEach { (h, st) -> b.checked(h, st, notes[h].orEmpty(), now) }
                b.lastRun = now
            }
            val dead = states.count { it.value == State.DEAD || it.value == State.SLOW }
            AppLog.d("webhealth", "проверка: ${states.size - dead} работят, $dead не отговарят")
            if (dead > 0) report("Неотговарящите ($dead) отиват най-долу в списъка. Нищо не се трие.")
            sendToProfile(states, notes, now)
            return states.map { (h, st) -> Result(h, st, notes[h].orEmpty()) }
        } finally {
            checking = false
            runLock.unlock()
            tick++
        }
    }

    /** На 15 дни, тихо и само ако нищо не се гледа в момента. */
    suspend fun maybeCheck(prefs: Prefs) {
        if (!prefs.webEnabled || !due(System.currentTimeMillis())) return
        val stage = app.torrtv.state.Graph.stream.ui.stage
        if (stage != app.torrtv.torrent.StreamController.Stage.IDLE && stage != app.torrtv.torrent.StreamController.Stage.ERROR) return
        try {
            AppLog.d("webhealth", "проверка на уеб сайтовете (на 15 дни)")
            check(prefs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("webhealth", "проверката не стана", e)
        }
    }

    /** Списъкът идва от профила: там се вижда кои сайтове не работят на телевизорите. */
    fun report(states: Map<String, State>, notes: Map<String, String>, now: Long): JSONObject {
        val arr = JSONArray()
        states.forEach { (h, st) -> arr.put(JSONObject().put("h", h).put("s", st.code).put("n", notes[h].orEmpty().take(60))) }
        return JSONObject().put("at", now).put("s", arr)
    }

    private suspend fun sendToProfile(states: Map<String, State>, notes: Map<String, String>, now: Long) {
        if (!app.torrtv.data.Remote.enabled || states.isEmpty()) return
        try {
            val sync = app.torrtv.state.Graph.sync
            if (sync.loggedIn) sync.refresh(report(states, notes, now))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("webhealth", "профилът не получи проверката", e)
        }
    }

    internal fun siteVerdict(host: String, code: Int, ms: Long, location: String?): String {
        val to = location?.let { WebSources.hostOf(it) }?.takeIf { it.isNotBlank() && it != host }
        return when {
            code in 300..399 && to != null -> "✓ $host: пренасочва към $to ($ms ms)"
            code in 200..399 -> "✓ $host: отговаря ($ms ms)"
            code == 403 || code == 429 || code == 503 -> "? $host: HTTP $code - защита от ботове, може да върви в приложението"
            code == 404 || code == 410 -> "✗ $host: HTTP $code - сайтът няма тази страница (сменил е адресите)"
            code == 530 || code in 520..526 -> "✗ $host: HTTP $code - сайтът е спрян или се е преместил"
            else -> "✗ $host: HTTP $code"
        }
    }

    private suspend fun probeSite(client: okhttp3.OkHttpClient, url: String): String {
        val host = WebSources.hostOf(url)
        val t0 = System.currentTimeMillis()
        return try {
            val req = Request.Builder().url(url).header("User-Agent", Http.BROWSER_UA).build()
            val r = withTimeoutOrNull(13_000) { client.newCall(req).await() } ?: return "⏱ $host: не отговори навреме"
            r.use { siteVerdict(host, it.code, System.currentTimeMillis() - t0, it.header("Location")?.let { l -> it.request.url.resolve(l)?.toString() ?: l }) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            "✗ $host: домейнът не съществува (или DNS го блокира)"
        } catch (e: javax.net.ssl.SSLException) {
            "✗ $host: защитената връзка не се приема (${e.javaClass.simpleName})"
        } catch (e: java.io.InterruptedIOException) {
            "⏱ $host: не отговори навреме"
        } catch (e: Exception) {
            "✗ $host: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
