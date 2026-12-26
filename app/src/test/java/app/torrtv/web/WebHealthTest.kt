package app.torrtv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebHealthTest {
    private fun src(host: String) = WebSources.Source(host, "https://$host/embed/movie/1")
    private val list = listOf("a.com", "b.com", "c.com", "d.com").map { src(it) }

    @Test fun withoutHistoryTheProfileOrderStays() {
        assertEquals(listOf("a.com", "b.com", "c.com", "d.com"), WebHealth.order(list, WebHealth.Book(), null).map { it.host })
    }

    @Test fun deadSitesGoToTheBottomAndDisabledOnesDisappear() {
        val b = WebHealth.Book()
        b.checked("a.com", WebHealth.State.DEAD, "HTTP 404", 1)
        b.checked("c.com", WebHealth.State.SLOW, "не отговори", 1)
        b.site("d.com").on = false
        assertEquals(listOf("b.com", "a.com", "c.com"), WebHealth.order(list, b, null).map { it.host })
    }

    @Test fun sitesThatPlayRiseAndThreeFailuresInARowSinkThem() {
        val b = WebHealth.Book()
        b.played("c.com", null, native = false)
        b.failed("a.com")
        assertEquals(listOf("c.com", "b.com", "d.com", "a.com"), WebHealth.order(list, b, null).map { it.host })
        repeat(2) { b.failed("a.com") }
        assertTrue(b.sites.getValue("a.com").dead)
        b.played("a.com", null, native = true)
        assertFalse(b.sites.getValue("a.com").dead)
        assertEquals(1, b.sites.getValue("a.com").nativeOk)
    }

    @Test fun theSiteATitleLastPlayedOnComesFirstUnlessItIsDead() {
        val b = WebHealth.Book()
        b.played("d.com", "m:27205", native = false)
        b.played("b.com", null, native = false)
        assertEquals("d.com", WebHealth.order(list, b, "m:27205").first().host)
        assertEquals("b.com", WebHealth.order(list, b, "m:1").first().host)
        b.checked("d.com", WebHealth.State.DEAD, "", 2)
        assertEquals("d.com", WebHealth.order(list, b, "m:27205").last().host)
    }

    @Test fun aSiteThatAnswersTheCheckAgainGetsAnotherChance() {
        val b = WebHealth.Book()
        repeat(5) { b.failed("a.com") }
        assertTrue(b.sites.getValue("a.com").dead)
        b.checked("a.com", WebHealth.State.OK, "отговаря", 3)
        assertFalse(b.sites.getValue("a.com").dead)
    }

    @Test fun recordsSurviveSavingAndOnlyTheLastTenOutcomesCount() {
        val b = WebHealth.Book()
        repeat(14) { b.played("a.com", "t:1399", native = it % 2 == 0) }
        b.failed("b.com")
        b.site("c.com").on = false
        b.subs("a.com", "bg", 10)
        b.checked("b.com", WebHealth.State.BOT, "защита", 99)
        b.lastRun = 12345
        val r = WebHealth.Book.parse(b.toJson())
        assertEquals(12345, r.lastRun)
        assertEquals("1111111111", r.sites.getValue("a.com").recent)
        assertEquals(7, r.sites.getValue("a.com").nativeOk)
        assertEquals("bg", r.sites.getValue("a.com").subsLang)
        assertFalse(r.sites.getValue("c.com").on)
        assertEquals(WebHealth.State.BOT, r.sites.getValue("b.com").state)
        assertEquals("a.com", r.titles["t:1399"])
        assertEquals(0, WebHealth.Book.parse("not json").sites.size)
    }

    @Test fun bulgarianSubtitlesAreNotReplacedByEnglishSoon() {
        val b = WebHealth.Book()
        b.subs("a.com", "bg", 1000)
        b.subs("a.com", "en", 2000)
        assertEquals("bg", b.sites.getValue("a.com").subsLang)
        b.subs("a.com", "en", 1000 + 61L * 24 * 3600 * 1000)
        assertEquals("en", b.sites.getValue("a.com").subsLang)
    }

    @Test fun checkLinesBecomeStatesAndMovieOrSeriesAnswerKeepsASiteAlive() {
        assertEquals(WebHealth.State.OK, WebHealth.stateOf("✓ a.com: отговаря (120 ms)"))
        assertEquals(WebHealth.State.BOT, WebHealth.stateOf("? a.com: HTTP 403 - защита"))
        assertEquals(WebHealth.State.SLOW, WebHealth.stateOf("⏱ a.com: не отговори навреме"))
        assertEquals(WebHealth.State.DEAD, WebHealth.stateOf("✗ a.com: HTTP 404"))
        assertEquals(WebHealth.State.OK, WebHealth.merge(WebHealth.State.DEAD, WebHealth.State.OK))
        assertEquals(WebHealth.State.SLOW, WebHealth.merge(WebHealth.State.DEAD, WebHealth.State.SLOW))
        assertEquals("m:27205", WebHealth.titleKey(false, 27205))
        assertEquals("t:1399", WebHealth.titleKey(true, 1399))
        assertEquals(null, WebHealth.titleKey(true, 0))
    }

    @Test fun theReportForTheProfileListsEverySiteWithItsState() {
        val j = WebHealth.report(linkedMapOf("a.com" to WebHealth.State.DEAD, "b.com" to WebHealth.State.OK), mapOf("a.com" to "HTTP 404"), 5)
        assertEquals(5L, j.getLong("at"))
        val s = j.getJSONArray("s")
        assertEquals("a.com", s.getJSONObject(0).getString("h"))
        assertEquals("dead", s.getJSONObject(0).getString("s"))
        assertEquals("HTTP 404", s.getJSONObject(0).getString("n"))
        assertEquals("ok", s.getJSONObject(1).getString("s"))
    }
}
