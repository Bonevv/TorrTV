package app.torrtv.data

import app.torrtv.web.ConfigServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLHandshakeException

class LoginDiagnosticsTest {
    private fun handshake(cause: Throwable) = SSLHandshakeException("java.security.cert.CertPathValidatorException: wrapped").apply { initCause(cause) }

    @Test fun missingRootIsNamedAndExplained() {
        val e = handshake(CertificateException(CertPathValidatorException("Trust anchor for certification path not found.")))
        val d = Remote.detailOf(e)
        assertEquals("CertPathValidatorException: Trust anchor for certification path not found.", d)
        assertEquals("Телевизорът не познава издателя на сертификата.", Remote.detailHint(d))
    }

    @Test fun wrongClockIsRecognised() {
        val e = handshake(CertificateException(CertificateNotYetValidException("Certificate not valid until 20261101")))
        assertTrue(Remote.detailHint(Remote.detailOf(e))!!.startsWith("Часовникът"))
        assertTrue(Remote.detailHint("CertPathValidatorException: timestamp check failed")!!.startsWith("Часовникът"))
    }

    @Test fun protocolProblemIsNotBlamedOnTheClock() {
        val d = Remote.detailOf(javax.net.ssl.SSLHandshakeException("SSL handshake aborted: ssl=0x1: Failure in SSL library, usually a protocol error"))
        assertTrue(Remote.detailHint(d)!!.contains("не е датата"))
    }

    @Test fun unknownTextHasNoHintAndLongTextIsShortened() {
        assertNull(Remote.detailHint("IOException: something odd"))
        assertTrue(Remote.detailOf(java.io.IOException("x".repeat(500))).length <= 160)
        assertEquals("IOException", Remote.detailOf(java.io.IOException()))
    }

    @Test fun phoneAddressPrefersTheHomeNetworkOverWifiDirect() {
        val found = listOf("p2p0" to "192.168.49.1", "wlan0" to "192.168.1.23", "eth0" to "10.0.0.5")
        assertEquals(listOf("10.0.0.5", "192.168.1.23", "192.168.49.1"), ConfigServer.orderAddresses(found))
        // Само Wi-Fi Direct: остава, за да има поне нещо.
        assertEquals(listOf("192.168.49.1"), ConfigServer.orderAddresses(listOf("p2p-wlan0-0" to "192.168.49.1")))
    }
}
