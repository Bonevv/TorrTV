package app.torrtv.web

import app.torrtv.data.Media
import app.torrtv.data.MediaType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

/** One BG site answers at once, another never does: the film screen must not wait for the silent one. */
class BgLookupSpeedTest {
    @get:Rule val temp = TemporaryFolder()
    private fun film(title: String, id: Int) = Media(id, MediaType.MOVIE, title, title, "", null, null, "2002", 7.0, 1, emptyList(), "en")
    private val nineCalls = AtomicInteger()
    private val fenCalls = AtomicInteger()

    /** FilmiFen lists every searched title as a BG audio film; Filmi9 answers nothing within [hangMs]. */
    private fun sites(nineHangs: Boolean = true, fenHangs: Boolean = false): suspend (String) -> String = { u ->
        if (u.contains("filmi9")) {
            nineCalls.incrementAndGet()
            if (nineHangs) delay(60_000)
            """{"data":[]}"""
        } else {
            fenCalls.incrementAndGet()
            if (fenHangs) delay(60_000)
            val name = Regex("[?&]story=([^&]+)").find(u)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: "Example"
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-")
            when {
                u.contains("/filmi-bg-audio/") -> "<main></main>"
                u.endsWith(".html") -> {
                    val title = Regex("/filmi/([a-z0-9-]+)\\.html").find(u)?.groupValues?.get(1)?.split('-')?.joinToString(" ") { it.replaceFirstChar(Char::uppercase) } ?: "Example"
                    "<main><h1>$title</h1><div class='pmovie__header-row'><a href='/filmi-bg-audio/'>БГ аудио</a></div></main>"
                }
                else -> "<a class='item-poster' href='/filmi/$slug.html'><img alt='$name'><span class='item-poster__year'>2002</span></a>"
            }
        }
    }
    private fun index(get: suspend (String) -> String) =
        BgWebIndex(temp.root, get = get, enabled = { setOf("FEN", "NINE") }, sitePlayers = { _, urls -> urls }, listMs = 1_500)

    @Test fun aSilentSiteDoesNotHoldBackTheOthersAndIsNamed() = runBlocking {
        val index = index(sites())
        val start = System.nanoTime()
        var firstShown = -1L
        var silent: List<String> = emptyList()
        val found = index.sources(film("Example", 557), null, 1, 1, partial = { list ->
            if (firstShown < 0 && list.isNotEmpty()) firstShown = (System.nanoTime() - start) / 1_000_000
        }, silent = { silent = it })
        val total = (System.nanoTime() - start) / 1_000_000
        assertTrue("FilmiFen's player is offered", found.single().bgAudio)
        assertTrue("shown after ${firstShown} ms, before the silent site's 1.5 s ran out", firstShown in 0..1_000)
        assertTrue("the search itself still gave the silent site its time ($total ms)", total >= 1_400)
        assertEquals(listOf("Filmi9"), silent)
    }

    @Test fun theNextTitleDoesNotWaitForTheSilentSiteUntilRefreshAsksAgain() = runBlocking {
        val index = index(sites())
        index.sources(film("Example", 557), null, 1, 1)
        val asked = nineCalls.get()
        assertTrue(asked > 0)
        val start = System.nanoTime()
        var silent: List<String> = emptyList()
        val next = index.sources(film("Other", 558), null, 1, 1, silent = { silent = it })
        val took = (System.nanoTime() - start) / 1_000_000
        assertEquals("Filmi9 is not asked again for a while", asked, nineCalls.get())
        assertTrue("the second title took $took ms", took < 1_000)
        assertEquals(1, next.size)
        assertEquals(listOf("Filmi9"), silent)
        // „Обнови“ (force) asks every site again.
        index.sources(film("Other", 558), null, 1, 1, force = true)
        assertTrue(nineCalls.get() > asked)
    }

    @Test fun whenNoSiteAnswersItIsTheConnectionAndEverySiteIsAskedNextTime() = runBlocking {
        val index = index(sites(nineHangs = true, fenHangs = true))
        var silent: List<String> = emptyList()
        assertTrue(index.sources(film("Example", 557), null, 1, 1, silent = { silent = it }).isEmpty())
        assertEquals(listOf("Filmi9", "FilmiFen"), silent)
        val nine = nineCalls.get(); val fen = fenCalls.get()
        index.sources(film("Other", 558), null, 1, 1)
        assertTrue("Filmi9 asked again", nineCalls.get() > nine)
        assertTrue("FilmiFen asked again", fenCalls.get() > fen)
    }

    @Test fun theFilmScreenNoLongerRewritesTheCatalogueStatusButTheCatalogueNamesSilentSites() = runBlocking {
        val index = index(sites())
        index.sources(film("Example", 557), null, 1, 1)
        assertEquals("", index.status.value)
        index.refresh(force = true, type = MediaType.MOVIE)
        val status = index.status.value
        assertTrue(status, status.contains("отговорили източници: 1/2"))
        assertTrue(status, status.contains("Не отговарят: Filmi9."))
    }

    @Test fun aSilentSitesSavedTitleIsStillOfferedAndIsCheckedWithoutWaitingForTheOthers() = runBlocking {
        // The first search saves FilmiFen's page; then FilmiFen's lists go silent (its film pages still open).
        var fenDown = false
        val fenLists = AtomicInteger()
        val get: suspend (String) -> String = { u ->
            if (u.contains("filmi9")) """{"data":[]}""" else {
                if (!u.endsWith(".html")) fenLists.incrementAndGet()
                if (fenDown && !u.endsWith(".html")) delay(60_000)
                sites(nineHangs = false)(u)
            }
        }
        val index = index(get)
        assertEquals(1, index.sources(film("Example", 557), null, 1, 1).size)
        fenDown = true
        // Another title: FilmiFen does not answer while Filmi9 does, so FilmiFen is not waited for a while.
        var silent: List<String> = emptyList()
        assertTrue(index.sources(film("Other", 558), null, 1, 1, silent = { silent = it }).isEmpty())
        assertEquals(listOf("FilmiFen"), silent)
        // The first film again (under its original title, a new search): FilmiFen is not asked, yet its saved page and
        // player are offered at once.
        val lists = fenLists.get()
        val start = System.nanoTime()
        val again = index.sources(Media(557, MediaType.MOVIE, "Example", "Example Original", "", null, null, "2002", 7.0, 1, emptyList(), "en"), null, 1, 1)
        val took = (System.nanoTime() - start) / 1_000_000
        assertEquals(1, again.size)
        assertEquals(lists, fenLists.get())
        assertTrue("took $took ms", took < 1_000)
    }

    @Test fun aSiteWhoseSearchPageFailsIsStillReadFromItsCategoryAndAskedAgain() = runBlocking {
        val get: suspend (String) -> String = { u ->
            when {
                u.contains("filmi9") -> """{"data":[]}"""
                u.contains("do=search") -> { fenCalls.incrementAndGet(); throw java.io.IOException("HTTP 500") }
                u.contains("/filmi-bg-audio/") -> { fenCalls.incrementAndGet(); "<a class='item-poster' href='/filmi/example.html'><img alt='Example'><span class='item-poster__year'>2002</span></a>" }
                else -> sites(nineHangs = false)(u)
            }
        }
        val index = index(get)
        var silent: List<String> = emptyList()
        assertTrue(index.sources(film("Example", 557), null, 1, 1, silent = { silent = it }).single().bgAudio)
        assertEquals("the site answered through its category", emptyList<String>(), silent)
        val calls = fenCalls.get()
        index.sources(film("Other", 558), null, 1, 1)
        assertTrue("an error is not silence: FilmiFen is asked again", fenCalls.get() > calls)
    }

    @Test fun playbackStartingMidSearchDoesNotSilenceTheSiteItCutOff() = runBlocking {
        var playing = false
        var first = true
        val get: suspend (String) -> String = { u ->
            if (u.contains("filmi9")) {
                nineCalls.incrementAndGet()
                if (first) { first = false; delay(200); playing = true; delay(60_000) }
                """{"data":[]}"""
            } else sites(nineHangs = false)(u)
        }
        val index = BgWebIndex(temp.root, get = get, enabled = { setOf("FEN", "NINE") }, allowNetwork = { !playing },
            sitePlayers = { _, urls -> urls }, listMs = 1_500)
        index.sources(film("Example", 557), null, 1, 1)
        playing = false
        val calls = nineCalls.get()
        index.sources(film("Other", 558), null, 1, 1)
        assertTrue("Filmi9 was cut off by playback, not silent: it is asked again", nineCalls.get() > calls)
    }
}
