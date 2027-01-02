package app.torrtv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import app.torrtv.data.subs.SpeechLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

class SpeechTapTest {
    private val calls = ArrayList<String>()

    /** Изход, който помни какво му е подадено и поема буфера на две части (като истинския, когато е пълен). */
    private val sink = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, args ->
        calls.add(m.name)
        when (m.name) {
            "handleBuffer" -> {
                val b = args[0] as ByteBuffer
                val half = b.remaining() / 2
                if (b.remaining() > 4096) { b.position(b.position() + half); false } else { b.position(b.limit()); true }
            }
            "supportsFormat", "isEnded", "hasPendingData", "getSkipSilenceEnabled" -> false
            "getFormatSupport", "hashCode" -> 0
            "getCurrentPositionUs" -> 0L
            "equals" -> false
            "toString" -> "sink"
            else -> null
        }
    } as AudioSink

    private fun pcm(seconds: Double, rate: Int, loud: Boolean): ByteBuffer {
        val r = Random(1)
        val n = (seconds * rate).toInt()
        val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) {
            val x = if (loud) ((r.nextDouble() - 0.5) * 20000).toInt() else 0
            b.putShort(x.toShort()); b.putShort(x.toShort())
        }
        b.flip()
        return b
    }

    @Test fun passesSoundThroughAndHearsItAtFilmTime() {
        val log = SpeechLog()
        val tap = SpeechTap(sink, log)
        val fmt = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(48_000).setChannelCount(2).build()
        tap.configure(fmt, 0, null)
        val offset = 1_000_000_000_000L
        tap.setOutputStreamOffsetUs(offset)
        // 10,0-10,5 с: тихо; 10,5-11,0 с: силно. Всеки буфер се подава, докато изходът го поеме целия.
        for ((i, loud) in listOf(false, true).withIndex()) {
            val b = pcm(0.5, 48_000, loud)
            val pts = offset + 10_000_000L + i * 500_000L
            while (!tap.handleBuffer(b, pts, 1)) { }
            assertEquals(b.limit(), b.position())
        }
        assertTrue(calls.count { it == "handleBuffer" } >= 4)
        assertTrue("configure" in calls && "setOutputStreamOffsetUs" in calls)
        val lv = log.snapshot(10_000, 11_000)
        val quiet = lv.slice(2 until 24).filter { !it.isNaN() }
        val loud = lv.slice(27 until 49).filter { !it.isNaN() }
        assertEquals(22, quiet.size)
        assertEquals(22, loud.size)
        assertTrue("тихо ${quiet.max()} / силно ${loud.min()}", loud.min() > quiet.max() + 3)
        assertTrue(log.snapshot(0, 9_000).all { it.isNaN() })
        tap.flush()
        assertTrue("flush" in calls)
    }

    @Test fun encodedSoundIsOnlyPassedThrough() {
        val log = SpeechLog()
        val tap = SpeechTap(sink, log)
        tap.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setSampleRate(48_000).setChannelCount(6).build(), 0, null)
        tap.setOutputStreamOffsetUs(0)
        val b = pcm(0.05, 48_000, true)
        while (!tap.handleBuffer(b, 5_000_000L, 1)) { }
        assertTrue(log.snapshot(0, 10_000).all { it.isNaN() })
    }
}
