package app.torrtv.core

import app.torrtv.data.torrents.GenericSite
import app.torrtv.state.Diagnostics
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvFixesTest {
    @After fun reset() {
        Magnets.setCustom(emptyList())
        Magnets.setDead(emptySet())
    }

    @Test fun torznabFeedIsReadWithoutFieldNames() {
        val site = GenericSite.parseLine("Tosho|https://feed.animetosho.net/api?t=search&q={q}|rss")!!
        val body = """<?xml version="1.0"?>
            <rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>
            <item>
              <title>Frieren S01E01 1080p</title>
              <link>https://example.org/file.torrent</link>
              <enclosure url="https://example.org/file.torrent" length="734003200" type="application/x-bittorrent"/>
              <torznab:attr name="seeders" value="42"/>
              <torznab:attr name="infohash" value="0123456789ABCDEF0123456789ABCDEF01234567"/>
            </item>
            </channel></rss>"""
        val r = site.parseRows(body).single()
        assertEquals("0123456789abcdef0123456789abcdef01234567", r.hash)
        assertEquals(42, r.seeders)
        assertEquals(734003200L, r.size)
        assertTrue(r.magnet.startsWith("magnet:?xt=urn:btih:0123456789abcdef"))
    }

    @Test fun torznabMagnetAttributeWinsOverTheTorrentLink() {
        val site = GenericSite.parseLine("X|https://x.example/api?q={q}|rss")!!
        val magnet = "magnet:?xt=urn:btih:abcdefabcdefabcdefabcdefabcdefabcdefabcd&dn=x"
        val body = """<rss><channel><item><title>X 2024</title><link>https://x.example/1.torrent</link>
            <torznab:attr name="magneturl" value="$magnet"/></item></channel></rss>"""
        val r = site.parseRows(body).single()
        assertEquals("abcdefabcdefabcdefabcdefabcdefabcdefabcd", r.hash)
        assertEquals(magnet, r.magnet)
    }

    @Test fun explicitAttrFieldWorks() {
        val site = GenericSite.parseLine("X|https://x.example/api?q={q}|rss||title|attr:infohash||attr:peers|size")!!
        val body = """<rss><channel><item><title>X</title><size>10</size>
            <newznab:attr name="infohash" value="abcdefabcdefabcdefabcdefabcdefabcdefabcd"/>
            <newznab:attr name="peers" value="7"/></item></channel></rss>"""
        val r = site.parseRows(body).single()
        assertEquals(7, r.seeders)
        assertEquals(10L, r.size)
    }

    @Test fun httpTrackersAreSkippedNotDead() = runBlocking {
        val r = TrackerCheck.check("http://tracker.example.org:80/announce")
        assertTrue(r.skipped)
        assertFalse(r.ok)
        assertEquals("tracker.example.org", TrackerCheck.shortName(r.url))
    }

    @Test fun httpTrackersDoNotCountWhenAllUdpAreDead() {
        Magnets.setCustom(listOf("udp://a.example:1/announce", "udp://b.example:1/announce", "http://c.example/announce"))
        // Една от двете UDP е мъртва: изключва се.
        Magnets.setDead(setOf("udp://a.example:1/announce"))
        assertEquals(setOf("udp://a.example:1/announce"), Magnets.dead)
        // И двете UDP мълчат: най-вероятно мрежата спира UDP - нищо не се изключва, макар http да не е в списъка.
        Magnets.setDead(setOf("udp://a.example:1/announce", "udp://b.example:1/announce"))
        assertTrue(Magnets.dead.isEmpty())
    }

    @Test fun webSiteVerdicts() {
        assertTrue(Diagnostics.siteVerdict("a.com", 200, 120, null).startsWith("✓"))
        assertTrue(Diagnostics.siteVerdict("a.com", 302, 90, "https://b.net/x").contains("пренасочва към b.net"))
        assertTrue(Diagnostics.siteVerdict("a.com", 403, 90, null).startsWith("?"))
        assertTrue(Diagnostics.siteVerdict("a.com", 404, 90, null).startsWith("✗"))
        assertTrue(Diagnostics.siteVerdict("a.com", 530, 90, null).startsWith("✗"))
    }

    @Test fun liteModeIsOnByDefaultForOldAndroid() {
        assertTrue(Device.liteBy(weak = false, sdk = 24))
        assertTrue(Device.liteBy(weak = false, sdk = 25))
        assertFalse(Device.liteBy(weak = false, sdk = 26))
        assertTrue(Device.liteBy(weak = true, sdk = 33))
    }
}
