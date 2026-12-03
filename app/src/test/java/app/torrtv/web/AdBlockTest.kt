package app.torrtv.web

import org.junit.Assert.*
import org.junit.Test

class AdBlockTest {
    @Test fun adsOfBgPlayersAreBlockedOnlyInsideThem() {
        for (host in listOf("cdn.cloudpiko.com", "cds.connatix.com", "go.greentrafsa.com", "nu.subgumgutwise.com",
                "ep1.adtrafficquality.google", "imasdk.googleapis.com", "youradexchange.com", "vidwestxyz.com",
                "pv.walliestreats.com", "buzzonclick.com")) {
            assertTrue(host, AdBlock.isBlockedInBgPlayer(host))
            // The general list, used by every other web source, does not change.
            assertFalse(host, AdBlock.isBlocked(host))
        }
    }

    @Test fun theGeneralListStillBlocksWhatItBlockedBefore() {
        for (host in listOf("securepubads.g.doubleclick.net", "pagead2.googlesyndication.com", "mc.yandex.ru", "s.magsrv.com")) {
            assertTrue(host, AdBlock.isBlocked(host))
        }
    }

    /** Hosts that served the players and the video itself when the list was recorded. None may ever be blocked. */
    @Test fun playersAndTheirVideoAreNeverBlocked() {
        val video = listOf(
            // rollo (ZenoPlay): the video comes from dozens of throwaway .cfd/.cyou domains.
            "rollo.uno", "galaxicon.org", "grayhouse.cfd", "smallnote.cfd", "zone51.cfd", "letitbe.cyou", "animalstory.cyou",
            // VOE
            "voe.sx", "caseyseemavoid.com", "ugc-cdn-caching-n3abygshvp0304mdif.cloudwindow-route.com",
            // vidmoly, vidon, streamtape, OK.ru, abstream
            "vidmoly.biz", "prx-1351-ant-20.vmget.online", "box-1396-t10.vmbox.space", "vidon.to", "s1.vidon.to",
            "streamtape.com", "advtpe.com", "2453340590.tapecontent.net", "ok.ru", "vd472.okcdn.ru",
            "abstream.to", "happyams1.streambucket.xyz",
            // Player libraries and the anti-bot check streamtape needs
            "ssl.p.jwpcdn.com", "code.jquery.com", "fonts.googleapis.com", "www.gstatic.com", "www.google.com"
        )
        for (host in video) {
            assertFalse(host, AdBlock.isBlockedInBgPlayer(host))
            assertFalse(host, AdBlock.isBlocked(host))
        }
    }

    @Test fun emptyOrMissingHostIsNotBlocked() {
        assertFalse(AdBlock.isBlockedInBgPlayer(null))
        assertFalse(AdBlock.isBlockedInBgPlayer(""))
    }
}
