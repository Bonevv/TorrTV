package app.torrtv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCheckTest {
    private fun media(seconds: Int, part: Int = 6, end: Boolean = true, extra: String = ""): String {
        val sb = StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:$part\n$extra")
        repeat(seconds / part) { sb.append("#EXTINF:$part.0,\nseg$it.ts\n") }
        if (end) sb.append("#EXT-X-ENDLIST\n")
        return sb.toString()
    }

    @Test fun theFilmPassesAndAdsOrTrailersWaitForTheNextVideo() {
        assertTrue(StreamCheck.media(media(5400)).ok)
        val ad = StreamCheck.media(media(30))
        assertFalse(ad.ok)
        assertTrue(ad.retry)
        val trailer = StreamCheck.media(media(150))
        assertTrue(trailer.retry)
        // Без #EXT-X-ENDLIST, но с цялата дължина: също е филмът.
        assertTrue(StreamCheck.media(media(5400, end = false)).ok)
        assertTrue(StreamCheck.media(media(120, end = false)).retry)
        assertTrue(StreamCheck.media("not a playlist").retry)
    }

    @Test fun protectedVideoStaysOnTheSite() {
        val sample = StreamCheck.media(media(5400, extra = "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://key\"\n"))
        assertTrue(sample.locked)
        assertFalse(sample.ok)
        assertTrue(StreamCheck.media(media(5400, extra = "#EXT-X-KEY:METHOD=AES-128,URI=\"k\",KEYFORMAT=\"urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed\"\n")).locked)
        val aes = StreamCheck.media(media(5400, extra = "#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\",KEYFORMAT=\"identity\"\n"))
        assertTrue(aes.ok)
    }

    @Test fun masterPlaylistGivesTheFirstQualityAndItsSubtitleLanguages() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",LANGUAGE="bul",NAME="Български",URI="bg.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="English",URI="en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",LANGUAGE="en",NAME="English",URI="a.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,SUBTITLES="s"
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000
            high/index.m3u8
        """.trimIndent()
        assertEquals("low/index.m3u8", StreamCheck.firstVariant(master))
        assertNull(StreamCheck.firstVariant(media(600)))
        assertEquals(setOf("bg", "en"), StreamCheck.subtitleLangs(master))
    }

    @Test fun dashDurationAndProtection() {
        assertEquals(5025.5, StreamCheck.isoSeconds("PT1H23M45.5S")!!, 0.001)
        assertEquals(90000.0, StreamCheck.isoSeconds("P1DT1H")!!, 0.001)
        assertNull(StreamCheck.isoSeconds("1:23:45"))
        assertTrue(StreamCheck.mpd("<MPD mediaPresentationDuration=\"PT1H30M0S\"><Period/></MPD>").ok)
        assertTrue(StreamCheck.mpd("<MPD mediaPresentationDuration=\"PT0H0M30S\"><Period/></MPD>").retry)
        assertTrue(StreamCheck.mpd("<MPD><ContentProtection schemeIdUri=\"urn:uuid:x\"/></MPD>").locked)
        assertTrue(StreamCheck.mpd("<MPD><Period/></MPD>").ok)
    }

    @Test fun theAddressGivesTheKindForThePlayer() {
        assertEquals(StreamCheck.HLS, WebSourceActivity.streamKind("https://cdn.example.com/a/master.m3u8?t=1"))
        assertEquals(StreamCheck.DASH, WebSourceActivity.streamKind("https://cdn.example.com/a/manifest.mpd"))
        assertEquals(StreamCheck.FILE, WebSourceActivity.streamKind("https://cdn.example.com/film.mp4"))
        assertEquals(StreamCheck.HLS, WebSourceActivity.streamKind("https://cdn.example.com/x.mp4/index.m3u8"))
        assertEquals(0, WebSourceActivity.streamKind("https://cdn.example.com/script.js"))
        assertEquals("application/x-mpegURL", StreamCheck.mime(StreamCheck.HLS))
        assertEquals("application/dash+xml", StreamCheck.mime(StreamCheck.DASH))
        assertEquals("", StreamCheck.mime(StreamCheck.FILE))
    }
}
