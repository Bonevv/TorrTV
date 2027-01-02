package app.torrtv.data

import androidx.compose.runtime.mutableStateMapOf
import app.torrtv.core.AppLog
import app.torrtv.core.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Аниме: оценката от MyAnimeList, „Излиза сега“ (кога е следващият епизод) и „Прескочи интрото“ (AniSkip).
 *
 * Номерата се свързват през ARM (arm.haglund.dev): TMDB ↔ MyAnimeList / AniList. Един сезон в TMDB може да е
 * няколко части в MyAnimeList (напр. „Сезон 3“ и „Сезон 3, част 2“) - броят на епизодите им се взима от AniList.
 * Всичко се пази на диска, затова второто отваряне е без заявки. Нищо от това не е задължително: при грешка
 * просто няма оценка или бутон.
 */
class AnimeInfo(dir: File?) {

    /** Един ред от ARM. [tmdbSeason] = null: епизодите в MyAnimeList са номерирани подред през всички сезони. */
    class Arm(val mal: Int?, val anilist: Int?, val media: String, val tmdb: Int?, val tmdbSeason: Int?)

    /** От AniList: брой епизоди, начало (ггггммдд), вид, оценка (0-100) и следващият епизод (0 = няма). */
    class Ani(val anilist: Int, val mal: Int, val episodes: Int, val start: Int, val format: String, val score: Int,
        val nextEpisode: Int = 0, val nextAt: Long = 0)

    /** Заглавието и епизодът в MyAnimeList. */
    data class Target(val mal: Int, val anilist: Int?, val episode: Int)

    /** Парче за прескачане: вид (op, ed, recap, mixed-op, mixed-ed) и от-до в милисекунди. */
    data class Skip(val type: String, val startMs: Long, val endMs: Long)

    /** [mal] - оценка в MyAnimeList (0 = не се знае); [anilist] - в AniList (0-100). */
    data class Score(val mal: Double, val votes: Int, val anilist: Int)

    /** Следващият епизод: номер и кога излиза (секунди от 1970). */
    data class Airing(val episode: Int, val at: Long)

    private val disk = dir?.let { TmdbDiskCache(it, maxFiles = 400, maxBytes = 3L * 1024 * 1024) }

    private var airingLoaded = 0L
    private val airingLock = Mutex()

    /** Броят епизоди по сезони в TMDB за заглавия, отворени в детайли (за номерата подред през сезоните). */
    private val seasonEpisodes = ConcurrentHashMap<Int, Map<Int, Int>>()

    fun remember(d: Detail) {
        if (d.isAnime && d.media.type == MediaType.TV) seasonEpisodes[d.media.id] = d.seasons.associate { it.number to it.episodes }
    }

    /** Аниме сериал, отворен в детайли (плеърът пуска само такива, затова това стига за „Прескочи интрото“). */
    fun knows(m: Media): Boolean = m.type == MediaType.TV && seasonEpisodes.containsKey(m.id)

    // ---------- Заявки (с кеш) ----------

    private suspend fun cached(key: String, maxAgeMs: Long, load: suspend () -> String): String {
        disk?.get(key, maxAgeMs)?.let { return it }
        return try {
            load().also { disk?.put(key, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            disk?.getStale(key) ?: throw e
        }
    }

    private suspend fun arm(path: String): List<Arm> {
        val body = cached("arm:$path", WEEK) { Http.get("$ARM$path", JSON) }
        return parseArm(body)
    }

    /** Редовете от ARM за заглавието: филм (по IMDb, ако го има) или сериал (по TMDB). */
    suspend fun armFor(m: Media, imdb: String?): List<Arm> = if (m.type == MediaType.MOVIE) {
        val all = if (!imdb.isNullOrBlank()) arm("/imdb?id=$imdb") else arm("/themoviedb?id=${m.id}")
        all.filter { it.media == "MOVIE" && it.tmdbSeason == null }
    } else {
        arm("/themoviedb?id=${m.id}").filter { it.media != "MOVIE" }
    }

    private suspend fun aniList(query: String, vars: JSONObject, cacheKey: String, maxAgeMs: Long): JSONObject {
        val body = cached(cacheKey, maxAgeMs) {
            Http.postJson(ANILIST, JSONObject().put("query", query).put("variables", vars).toString(), JSON)
        }
        return JSONObject(body)
    }

    /** Данните от AniList за тези номера в MyAnimeList. */
    suspend fun ani(mal: List<Int>): Map<Int, Ani> {
        val ids = mal.distinct().sorted()
        if (ids.isEmpty()) return emptyMap()
        val j = aniList(Q_BY_MAL, JSONObject().put("ids", JSONArray(ids)), "ani:" + ids.joinToString(","), DAY)
        return parseAni(j).associateBy { it.mal }
    }

    // ---------- Кое заглавие и кой епизод ----------

    /** Заглавието и епизодът в MyAnimeList за избраното в TMDB (null, ако не е аниме или не се намира). */
    suspend fun target(m: Media, imdb: String?, season: Int?, episode: Int?): Target? = try {
        val arm = armFor(m, imdb)
        if (arm.isEmpty()) null
        else if (m.type == MediaType.MOVIE) arm.firstOrNull { it.mal != null }?.let { Target(it.mal!!, it.anilist, 1) }
        else {
            val s = season ?: 1
            val wanted = arm.filter { it.mal != null && (it.tmdbSeason == s || it.tmdbSeason == null) }
            locate(arm, ani(wanted.mapNotNull { it.mal }), s, episode ?: 1, seasonEpisodes[m.id] ?: emptyMap())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("anime", "номерата в MyAnimeList", e)
        null
    }

    /** Оценката от MyAnimeList (през Jikan), а ако не се вземе - от AniList. */
    suspend fun score(t: Target): Score? {
        var mal = 0.0
        var votes = 0
        try {
            val o = JSONObject(cached("jikan:${t.mal}", DAY) { Http.get("$JIKAN/anime/${t.mal}", JSON) }).optJSONObject("data")
            if (o != null) {
                mal = o.optDouble("score", 0.0).takeIf { !it.isNaN() } ?: 0.0
                votes = o.optInt("scored_by", 0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("anime", "оценката от MyAnimeList", e)
        }
        val al = try { ani(listOf(t.mal))[t.mal]?.score ?: 0 } catch (e: CancellationException) { throw e } catch (e: Exception) { 0 }
        return if (mal > 0 || al > 0) Score(mal, votes, al) else null
    }

    /** Кога са интрото, резюмето и краят на епизода (AniSkip). [lengthSec] - дължината на видеото. */
    suspend fun skips(t: Target, lengthSec: Int): List<Skip> = try {
        val url = "$ANISKIP/skip-times/${t.mal}/${t.episode}?types[]=op&types[]=ed&types[]=recap&types[]=mixed-op&types[]=mixed-ed&episodeLength=$lengthSec"
        // Времената за нови епизоди се добавят от зрителите: „няма“ се пита пак след 12 часа.
        val key = "skip:${t.mal}:${t.episode}:${lengthSec / 30}"
        val body = disk?.get(key, WEEK)?.takeIf { it.contains("\"found\":true") } ?: disk?.get(key, HALF_DAY) ?: try {
            Http.get(url, JSON)
        } catch (e: Http.HttpError) {
            if (e.code == 404) "{\"found\":false}" else throw e
        }.also { disk?.put(key, it) }
        parseSkips(body)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w("anime", "времената за прескачане", e)
        emptyList()
    }

    // ---------- Излиза сега ----------

    /**
     * Следващите епизоди на анимето, което излиза в момента (от AniList), свързани с TMDB през ARM.
     * Пита се най-много веднъж на 3 часа; грешка - просто няма знаци.
     */
    suspend fun loadAiring(force: Boolean = false) = airingLock.withLock {
        if (!force && System.currentTimeMillis() - airingLoaded < 3 * HOUR && airing.isNotEmpty()) return@withLock
        try {
            val list = ArrayList<Ani>()
            for (page in 1..2) {
                val j = aniList(Q_AIRING, JSONObject().put("page", page), "airing:$page", 3 * HOUR)
                list.addAll(parseAni(j).filter { it.nextEpisode > 0 })
            }
            if (list.isEmpty()) return@withLock
            val req = JSONArray()
            list.forEach { req.put(JSONObject().put("anilist", it.anilist)) }
            val body = cached("arm-airing:" + list.joinToString(",") { it.anilist.toString() }, 3 * HOUR) {
                Http.postJson("$ARM/ids", req.toString(), JSON)
            }
            val found = airingMap(list, parseArm(body))
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                airing.clear()
                airing.putAll(found)
            }
            airingLoaded = System.currentTimeMillis()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("anime", "„Излиза сега“ от AniList", e)
        }
    }

    companion object {
        /** Media.key -> следващият епизод (за знака на плаката и реда в детайлите). */
        val airing = mutableStateMapOf<String, Airing>()

        private const val ARM = "https://arm.haglund.dev/api/v2"
        private const val ANILIST = "https://graphql.anilist.co"
        private const val JIKAN = "https://api.jikan.moe/v4"
        private const val ANISKIP = "https://api.aniskip.com/v2"
        private val JSON = mapOf("Accept" to "application/json")
        private const val HOUR = 3_600_000L
        private const val HALF_DAY = 12 * HOUR
        private const val DAY = 24 * HOUR
        private const val WEEK = 7 * DAY

        private const val FIELDS = "id idMal episodes format averageScore startDate{year month day} nextAiringEpisode{episode airingAt}"
        private const val Q_BY_MAL = "query(\$ids:[Int]){Page(perPage:50){media(idMal_in:\$ids,type:ANIME){$FIELDS}}}"
        private const val Q_AIRING = "query(\$page:Int){Page(page:\$page,perPage:50){media(status:RELEASING,type:ANIME,sort:POPULARITY_DESC,isAdult:false){$FIELDS}}}"

        /** Същото правило като в детайлите: анимация (жанр 16) на японски. */
        fun isAnime(m: Media): Boolean = m.originalLanguage == "ja" && 16 in m.genreIds

        internal fun parseArm(body: String): List<Arm> {
            val t = body.trim()
            val a = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
            val out = ArrayList<Arm>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                out.add(Arm(o.intOrNull("myanimelist"), o.intOrNull("anilist"), o.optString("media"), o.intOrNull("themoviedb"),
                    o.intOrNull("themoviedb-season")))
            }
            return out
        }

        internal fun parseAni(j: JSONObject): List<Ani> {
            val a = j.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media") ?: return emptyList()
            val out = ArrayList<Ani>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val sd = o.optJSONObject("startDate")
                val start = if (sd == null) 99999999 else
                    (sd.intOrNull("year") ?: 9999) * 10000 + (sd.intOrNull("month") ?: 99) * 100 + (sd.intOrNull("day") ?: 99)
                val nx = o.optJSONObject("nextAiringEpisode")
                out.add(Ani(o.optInt("id"), o.intOrNull("idMal") ?: 0, o.intOrNull("episodes") ?: 0, start, o.optString("format"),
                    o.intOrNull("averageScore") ?: 0, nx?.optInt("episode") ?: 0, nx?.optLong("airingAt") ?: 0L))
            }
            return out
        }

        internal fun parseSkips(body: String): List<Skip> {
            val j = JSONObject(body)
            if (!j.optBoolean("found")) return emptyList()
            val a = j.optJSONArray("results") ?: return emptyList()
            val out = ArrayList<Skip>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val iv = o.optJSONObject("interval") ?: continue
                val s = (iv.optDouble("startTime", -1.0) * 1000).toLong()
                val e = (iv.optDouble("endTime", -1.0) * 1000).toLong()
                if (s >= 0 && e > s + 5_000) out.add(Skip(o.optString("skipType"), s, e))
            }
            return out.sortedBy { it.startMs }
        }

        /**
         * Епизод [episode] от сезон [season] в TMDB -> заглавие и епизод в MyAnimeList.
         * Частите на сезона се подреждат по дата и епизодите се броят през тях; ако сезонът няма свои части,
         * се търси заглавие с номерация подред през всички сезони ([seasonEpisodes] - епизодите на сезоните в TMDB).
         */
        fun locate(arm: List<Arm>, ani: Map<Int, Ani>, season: Int, episode: Int, seasonEpisodes: Map<Int, Int>): Target? {
            if (season <= 0 || episode <= 0) return null
            val order = compareBy<Arm>({ ani[it.mal]?.start ?: 99999999 }, { it.mal ?: Int.MAX_VALUE })
            val parts = arm.filter { it.mal != null && it.tmdbSeason == season && it.media != "MOVIE" }.sortedWith(order)
            if (parts.isNotEmpty()) {
                var left = episode
                for ((i, p) in parts.withIndex()) {
                    val n = ani[p.mal]?.episodes ?: 0
                    // Последната част или неизвестен брой (още излиза): остатъкът е в нея.
                    if (n <= 0 || left <= n || i == parts.size - 1) return Target(p.mal!!, p.anilist, left)
                    left -= n
                }
            }
            val whole = arm.filter { it.mal != null && it.tmdbSeason == null && it.media != "MOVIE" }.sortedWith(order).firstOrNull()
                ?: return null
            val before = (1 until season).sumOf { seasonEpisodes[it] ?: return null }
            return Target(whole.mal!!, whole.anilist, before + episode)
        }

        /** AniList -> TMDB: кой сериал (Media.key) кога има следващ епизод. Повече части на едно заглавие - най-близкият. */
        internal fun airingMap(list: List<Ani>, arm: List<Arm>): Map<String, Airing> {
            val byAni = arm.filter { it.anilist != null && it.tmdb != null && it.media != "MOVIE" }.associateBy { it.anilist!! }
            val out = HashMap<String, Airing>()
            for (a in list) {
                val tmdb = byAni[a.anilist]?.tmdb ?: continue
                val key = "${MediaType.TV.path}-$tmdb"
                val cur = out[key]
                if (cur == null || a.nextAt < cur.at) out[key] = Airing(a.nextEpisode, a.nextAt)
            }
            return out
        }

        /** „Еп. 7 · днес 18:30“, „Еп. 7 · утре 18:30“, „Еп. 7 · пт 18:30“ (часът е на телевизора). */
        fun airingLabel(a: Airing, nowMs: Long = System.currentTimeMillis()): String {
            val c = Calendar.getInstance().apply { timeInMillis = a.at * 1000 }
            val today = Calendar.getInstance().apply { timeInMillis = nowMs }
            val days = dayNumber(c) - dayNumber(today)
            val day = when (days) {
                0L -> "днес"
                1L -> "утре"
                else -> DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]
            }
            val time = String.format(Locale.US, "%d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
            return if (days in 0L..6L) "Еп. ${a.episode} · $day $time" else "Еп. ${a.episode}"
        }

        private fun dayNumber(c: Calendar): Long =
            (c.timeInMillis + c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET)) / 86_400_000L

        private val DAYS = listOf("нд", "пн", "вт", "ср", "чт", "пт", "сб")

        /** Надпис за бутона в плеъра според вида на парчето. */
        fun skipLabel(type: String, hasNext: Boolean): String = when (type) {
            "op", "mixed-op" -> "Прескочи интрото  ⏭"
            "recap" -> "Прескочи резюмето  ⏭"
            else -> if (hasNext) "Следващ епизод  ⏭" else "Прескочи края  ⏭"
        }

        private fun JSONObject.intOrNull(k: String): Int? = if (!has(k) || isNull(k)) null else optInt(k)
    }
}
