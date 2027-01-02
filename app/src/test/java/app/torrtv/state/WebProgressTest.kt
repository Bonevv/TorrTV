package app.torrtv.state

import app.torrtv.data.Media
import app.torrtv.data.MediaType
import app.torrtv.data.TimeBudget
import app.torrtv.data.WebPoint
import app.torrtv.web.WebSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebProgressTest {

    private val movie = Media(
        id = 550, type = MediaType.MOVIE, title = "Боен клуб", originalTitle = "Fight Club", overview = "",
        posterPath = null, backdropPath = null, year = "1999", rating = 8.4, votes = 100, genreIds = emptyList(),
        originalLanguage = "en"
    )

    private fun progress(web: WebPoint?, magnet: String = "") = Library.Progress(
        media = movie, season = 0, episode = 0, epName = "", posMs = 1_234_000, durMs = 8_340_000, updated = 1,
        tTitle = "", magnet = magnet, hash = "", size = 0, quality = "", source = web?.host ?: "", tags = emptyList(),
        web = web
    )

    @Test
    fun webProgressSurvivesSaving() {
        val w = WebPoint("vidsrc.cc", "https://vidsrc.cc/v2/embed/movie/550", "", lookup = false)
        val back = Library.progressFrom(Library.progressTo(progress(w)))
        assertNotNull(back)
        assertEquals(w, back!!.web)
        assertEquals(1_234_000L, back.posMs)
        assertEquals("", back.magnet)
    }

    @Test
    fun progressWithoutTorrentOrSiteIsDropped() {
        assertNull(Library.progressFrom(Library.progressTo(progress(null))))
    }

    @Test
    fun torrentProgressKeepsNoSite() {
        val w = WebPoint("vidsrc.cc", "https://vidsrc.cc/v2/embed/movie/550", "", lookup = false)
        val back = Library.progressFrom(Library.progressTo(progress(w, magnet = "magnet:?xt=urn:btih:abc")))!!
        assertNull(back.web)
    }

    @Test
    fun plainPlayerPageOpensAgainDirectly() {
        val s = WebSources.Source("vidsrc.cc", "https://vidsrc.cc/v2/embed/movie/550")
        val p = WebSources.point(s)
        assertFalse(p.lookup)
        assertEquals(s.url, WebSources.source(p)!!.url)
        assertTrue(WebSources.matches(p, s))
    }

    @Test
    fun bgSitePlayerIsLookedUpAgain() {
        val s = WebSources.Source("filmi.example", "https://player.example/e/abc?token=1", bgAudio = true,
            playerOnly = true, discoveryPage = "https://filmi.example/film/1", player = "Плеър 2")
        val p = WebSources.point(s)
        assertTrue(p.lookup)
        assertNull(WebSources.source(p))
        val fresh = WebSources.Source("filmi.example", "https://player.example/e/abc?token=2", bgAudio = true,
            playerOnly = true, discoveryPage = "https://filmi.example/film/1", player = "Плеър 2")
        assertTrue(WebSources.matches(p, fresh))
        assertFalse(WebSources.matches(p, WebSources.Source("filmi.example", "https://x.example/e/1", player = "Плеър 1")))
    }

    @Test
    fun timeBudgetFits() {
        val m90 = TimeBudget.find(MediaType.MOVIE, "m90")!!
        assertTrue(TimeBudget.fits(m90, 85, false))
        assertFalse(TimeBudget.fits(m90, 100, false))
        assertFalse(TimeBudget.fits(m90, 0, false))
        val long = TimeBudget.find(MediaType.MOVIE, "long")!!
        assertTrue(TimeBudget.fits(long, 170, false))
        val mini = TimeBudget.find(MediaType.TV, "mini")!!
        assertTrue(TimeBudget.fits(mini, 0, true))
        assertFalse(TimeBudget.fits(mini, 45, false))
        assertNull(TimeBudget.find(MediaType.TV, "m90"))
    }
}
