package app.torrtv.state

import app.torrtv.core.Magnets
import app.torrtv.core.TrackerCheck
import app.torrtv.data.MediaType
import app.torrtv.data.subs.SubtitleQuery
import app.torrtv.data.torrents.SearchQuery
import app.torrtv.core.Http
import app.torrtv.core.Http.await
import app.torrtv.web.WebSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Бърз тест на всички източници - показва кой работи и каква е грешката на тези, които не работят. */
object Diagnostics {

    suspend fun run(report: (String) -> Unit) {
        val movie = SearchQuery(MediaType.MOVIE, "Inception", emptyList(), "2010", "tt1375666", null, null, false)
        val tv = SearchQuery(MediaType.TV, "Game of Thrones", emptyList(), "2011", "tt0944947", 1, 1, false)
        val anime = SearchQuery(MediaType.TV, "Attack on Titan", emptyList(), "2013", "tt2560140", 1, 1, true)

        report("— Торент източници —")
        for (src in Graph.torrents.sources) {
            if (!Graph.prefs.sourceEnabled(src.id)) {
                report("• ${src.name}: изключен")
                continue
            }
            val q = listOf(movie, tv, anime).firstOrNull { src.supports(it) }
            if (q == null) {
                report("• ${src.name}: пропуснат")
                continue
            }
            val label = when (q) {
                movie -> "филм"
                tv -> "сериал"
                else -> "аниме"
            }
            try {
                val r = withTimeoutOrNull(30_000) { src.search(q) }
                if (r == null) report("⏱ ${src.name}: не отговори навреме")
                else report("✓ ${src.name}: ${r.size} резултата ($label, най-много ${r.maxOfOrNull { it.seeders } ?: 0} сийдъра)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report("✗ ${src.name}: ${e.message}")
            }
        }

        report("— Субтитри —")
        val sq = SubtitleQuery(MediaType.MOVIE, "Inception", emptyList(), "2010", "tt1375666", 27205, null, null, listOf("en", "bg"))
        for (p in Graph.subs.providers) {
            if (!p.configured()) {
                report("• ${p.name}: няма ключ")
                continue
            }
            try {
                val r = withTimeoutOrNull(30_000) { p.search(sq) }
                if (r == null) report("⏱ ${p.name}: не отговори навреме")
                else report("✓ ${p.name}: ${r.size} субтитъра (BG: ${r.count { it.lang == "bg" }})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report("✗ ${p.name}: ${e.message}")
            }
        }

        report("— Тракери —")
        checkTrackers(report)

        report("— TMDB —")
        try {
            val p = Graph.tmdb.list(MediaType.MOVIE, "popular", 1)
            report("✓ TMDB: ${p.items.size} филма")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report("✗ TMDB: ${e.message}")
        }
    }

    /** Проверка на ключовете и акаунтите (без сваляне на субтитри, за да не се харчат лимитите). */
    suspend fun checkAccounts(report: (String) -> Unit) {
        report("— Акаунти и ключове —")
        try {
            val p = withTimeoutOrNull(20_000) { Graph.tmdb.list(MediaType.MOVIE, "popular", 1) }
            report(if (p == null) "⏱ TMDB: не отговори навреме" else "✓ TMDB: ключът работи")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report("✗ TMDB: " + app.torrtv.data.subs.subErrorText(e))
        }
        val sq = SubtitleQuery(MediaType.MOVIE, "Inception", emptyList(), "2010", "tt1375666", 27205, null, null, listOf("en", "bg"))
        for (p in Graph.subs.providers) {
            if (p is app.torrtv.data.subs.OpenSubtitles) {
                try {
                    report(withTimeoutOrNull(30_000) { p.checkAccount() } ?: "⏱ OpenSubtitles: не отговори навреме")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    report("✗ OpenSubtitles: " + app.torrtv.data.subs.subErrorText(e))
                }
                continue
            }
            if (!p.configured()) {
                report("• ${p.name}: ключът не е въведен")
                continue
            }
            try {
                val r = withTimeoutOrNull(25_000) { p.search(sq) }
                report(if (r == null) "⏱ ${p.name}: не отговори навреме" else "✓ ${p.name}: работи")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report("✗ ${p.name}: " + app.torrtv.data.subs.subErrorText(e))
            }
        }
    }

    /** Проверява вградените тракери, запомня мъртвите и ги изключва от линковете (виж Magnets.ensureTrackers). */
    suspend fun checkTrackers(report: (String) -> Unit) {
        val res = TrackerCheck.checkAll(Magnets.trackers)
        for (r in res) {
            val n = TrackerCheck.shortName(r.url)
            report(if (r.ok) "✓ $n: ${r.ms} ms" else if (r.skipped) "• $n: ${r.note}" else "✗ $n: ${r.note}")
        }
        // http/https тракерите не се тестват и не се изключват - остават в линковете.
        val udp = res.filter { !it.skipped }
        val dead = udp.filter { !it.ok }.map { it.url }.toSet()
        Graph.prefs.saveDeadTrackers(dead)
        Magnets.setDead(dead)
        when {
            dead.isEmpty() -> report("Всички тракери отговарят.")
            dead.size >= udp.size -> report("Нито един не отговори - най-вероятно няма UDP връзка. Нищо не се изключва.")
            else -> report("Мъртвите (${dead.size}) се прескачат при пускане. Нова проверка ги връща, ако са оживели.")
        }
    }
    /**
     * Отваря всеки уеб сайт (плеър) с един известен филм и сериал и казва дали отговаря от ТОЗИ телевизор.
     * Не пуска видео - само проверява дали страницата се зарежда и дали не пренасочва към друг домейн.
     */
    suspend fun checkWebSites(report: (String) -> Unit) {
        val client = Http.client.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
            .build()
        val prefs = Graph.prefs
        for (tv in listOf(false, true)) {
            report(if (tv) "— Уеб сайтове: сериали (Игра на тронове 1x1) —" else "— Уеб сайтове: филми (Inception) —")
            val list = if (tv) WebSources.sources(prefs, true, 1399, "tt0944947", 1, 1)
            else WebSources.sources(prefs, false, 27205, "tt1375666", 1, 1)
            if (list.isEmpty()) {
                report("• Няма уеб сайтове в списъка.")
                continue
            }
            val gate = Semaphore(6)
            val lines = coroutineScope {
                list.map { s -> async { gate.withPermit { probeSite(client, s.url) } } }.awaitAll()
            }
            lines.forEach(report)
            val ok = lines.count { it.startsWith("✓") }
            report("Отговарят ${ok} от ${list.size}. „?“ значи защита от ботове - в приложението често върви.")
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
