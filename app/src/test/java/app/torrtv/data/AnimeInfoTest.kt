package app.torrtv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AnimeInfoTest {

    // Истински отговори (съкратени) на ARM и AniList за „Атака на титаните“ (TMDB 1429).
    private val arm = AnimeInfo.parseArm("""[{"myanimelist":16498,"anilist":16498,"media":"TV","themoviedb":1429,"themoviedb-season":1},{"myanimelist":18397,"anilist":18397,"media":"OVA","themoviedb":1429,"themoviedb-season":0},{"myanimelist":null,"anilist":null,"media":"MOVIE","themoviedb":1429,"themoviedb-season":0},{"myanimelist":25777,"anilist":20958,"media":"TV","themoviedb":1429,"themoviedb-season":2},{"myanimelist":35760,"anilist":99147,"media":"TV","themoviedb":1429,"themoviedb-season":3},{"myanimelist":36702,"anilist":100465,"media":"MOVIE","themoviedb":1429,"themoviedb-season":0},{"myanimelist":38524,"anilist":104578,"media":"TV","themoviedb":1429,"themoviedb-season":3},{"myanimelist":40028,"anilist":110277,"media":"TV","themoviedb":1429,"themoviedb-season":4},{"myanimelist":48583,"anilist":131681,"media":"TV","themoviedb":1429,"themoviedb-season":4},{"myanimelist":51535,"anilist":146984,"media":"SPECIAL","themoviedb":1429,"themoviedb-season":4}]""")

    private val ani = AnimeInfo.parseAni(JSONObject("""{"data":{"Page":{"media":[{"id":16498,"idMal":16498,"episodes":25,"format":"TV","averageScore":85,"startDate":{"year":2013,"month":4,"day":7},"nextAiringEpisode":null},{"id":20958,"idMal":25777,"episodes":12,"format":"TV","averageScore":85,"startDate":{"year":2017,"month":4,"day":1},"nextAiringEpisode":null},{"id":99147,"idMal":35760,"episodes":12,"format":"TV","averageScore":86,"startDate":{"year":2018,"month":7,"day":23},"nextAiringEpisode":null},{"id":104578,"idMal":38524,"episodes":10,"format":"TV","averageScore":89,"startDate":{"year":2019,"month":4,"day":29},"nextAiringEpisode":null},{"id":110277,"idMal":40028,"episodes":16,"format":"TV","averageScore":87,"startDate":{"year":2020,"month":12,"day":7},"nextAiringEpisode":null},{"id":131681,"idMal":48583,"episodes":12,"format":"TV","averageScore":87,"startDate":{"year":2022,"month":1,"day":10},"nextAiringEpisode":null},{"id":146984,"idMal":51535,"episodes":1,"format":"SPECIAL","averageScore":87,"startDate":{"year":2023,"month":3,"day":4},"nextAiringEpisode":null}]}}}""")).associateBy { it.mal }

    @Test
    fun parsesArm() {
        assertEquals(10, arm.size)
        assertNull(arm[2].mal)
        assertEquals(3, arm[6].tmdbSeason)
        assertEquals(104578, arm[6].anilist)
    }

    @Test
    fun seasonWithOnePart() {
        assertEquals(AnimeInfo.Target(16498, 16498, 5), AnimeInfo.locate(arm, ani, 1, 5, emptyMap()))
        assertEquals(AnimeInfo.Target(25777, 20958, 12), AnimeInfo.locate(arm, ani, 2, 12, emptyMap()))
    }

    @Test
    fun seasonSplitInParts() {
        // TMDB сезон 3 = 12 + 10 епизода в MyAnimeList.
        assertEquals(AnimeInfo.Target(35760, 99147, 12), AnimeInfo.locate(arm, ani, 3, 12, emptyMap()))
        assertEquals(AnimeInfo.Target(38524, 104578, 1), AnimeInfo.locate(arm, ani, 3, 13, emptyMap()))
        assertEquals(AnimeInfo.Target(38524, 104578, 10), AnimeInfo.locate(arm, ani, 3, 22, emptyMap()))
        // Сезон 4 = 16 + 12 + специалния епизод.
        assertEquals(AnimeInfo.Target(48583, 131681, 12), AnimeInfo.locate(arm, ani, 4, 28, emptyMap()))
        assertEquals(AnimeInfo.Target(51535, 146984, 1), AnimeInfo.locate(arm, ani, 4, 29, emptyMap()))
    }

    @Test
    fun specialsAndUnknownSeasons() {
        assertNull(AnimeInfo.locate(arm, ani, 0, 1, emptyMap()))
        assertNull(AnimeInfo.locate(arm, ani, 7, 1, emptyMap()))
    }

    @Test
    fun oneLongNumberingAcrossSeasons() {
        // „Ван Пийс“: едно заглавие в MyAnimeList, епизодите подред през сезоните на TMDB.
        val op = AnimeInfo.parseArm("""[{"myanimelist":21,"anilist":21,"media":"TV","themoviedb":37854,"themoviedb-season":null}]""")
        val seasons = mapOf(1 to 61, 2 to 16, 3 to 14)
        assertEquals(AnimeInfo.Target(21, 21, 80), AnimeInfo.locate(op, emptyMap(), 3, 3, seasons))
        assertEquals(AnimeInfo.Target(21, 21, 4), AnimeInfo.locate(op, emptyMap(), 1, 4, emptyMap()))
        // Без броя на епизодите в по-ранните сезони не се гадае.
        assertNull(AnimeInfo.locate(op, emptyMap(), 2, 3, emptyMap()))
    }

    @Test
    fun parsesSkipTimes() {
        val s = AnimeInfo.parseSkips("""{"found":true,"results":[{"interval":{"startTime":1330.269,"endTime":1420.269},"skipType":"ed","skipId":"c9","episodeLength":1435.1},{"interval":{"startTime":0,"endTime":90},"skipType":"op","skipId":"ef","episodeLength":1435.0}],"message":"ok","statusCode":200}""")
        assertEquals(listOf(AnimeInfo.Skip("op", 0, 90_000), AnimeInfo.Skip("ed", 1_330_269, 1_420_269)), s)
        assertTrue(AnimeInfo.parseSkips("""{"found":false,"results":[]}""").isEmpty())
    }

    @Test
    fun airingGoesToTmdbSeries() {
        val list = listOf(
            AnimeInfo.Ani(500, 600, 0, 20270101, "TV", 80, nextEpisode = 7, nextAt = 2_000),
            AnimeInfo.Ani(501, 601, 0, 20270101, "TV", 80, nextEpisode = 3, nextAt = 1_000),
            AnimeInfo.Ani(502, 602, 0, 20270101, "TV", 80, nextEpisode = 2, nextAt = 1_000)
        )
        val arm = AnimeInfo.parseArm("""[{"anilist":500,"media":"TV","themoviedb":42},{"anilist":501,"media":"TV","themoviedb":42},{"anilist":502,"media":"MOVIE","themoviedb":43}]""")
        assertEquals(mapOf("tv-42" to AnimeInfo.Airing(3, 1_000)), AnimeInfo.airingMap(list, arm))
    }

    @Test
    fun airingLabels() {
        val now = Calendar.getInstance().apply { set(2027, Calendar.JANUARY, 6, 12, 0, 0) }.timeInMillis
        fun at(day: Int, h: Int, m: Int) = Calendar.getInstance().apply { set(2027, Calendar.JANUARY, day, h, m, 0) }.timeInMillis / 1000
        assertEquals("Еп. 7 · днес 18:30", AnimeInfo.airingLabel(AnimeInfo.Airing(7, at(6, 18, 30)), now))
        assertEquals("Еп. 8 · утре 9:05", AnimeInfo.airingLabel(AnimeInfo.Airing(8, at(7, 9, 5)), now))
        assertEquals("Еп. 9 · пт 18:30", AnimeInfo.airingLabel(AnimeInfo.Airing(9, at(8, 18, 30)), now))
        assertEquals("Еп. 10", AnimeInfo.airingLabel(AnimeInfo.Airing(10, at(20, 18, 30)), now))
        assertEquals("Следващ епизод  ⏭", AnimeInfo.skipLabel("ed", true))
        assertEquals("Прескочи интрото  ⏭", AnimeInfo.skipLabel("mixed-op", true))
    }
}
