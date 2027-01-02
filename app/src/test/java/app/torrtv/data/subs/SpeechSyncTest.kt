package app.torrtv.data.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class SpeechSyncTest {
    /** Случаен разговор: говор 0,8-4 с, паузи 0,4-3 с, от време на време сцена без думи. */
    private fun dialogue(r: Random, fromMs: Long, toMs: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var t = fromMs + 1000
        while (t < toMs) {
            val len = 800 + r.nextLong(3200)
            out.add(t to t + len)
            t += len + 400 + r.nextLong(2600)
            if (r.nextInt(12) == 0) t += 8000 + r.nextLong(15000)
        }
        return out
    }

    /** Субтитрите не съвпадат до милисекунда с говора: малко по-рано започват и по-късно свършват. */
    private fun cuesFor(r: Random, speech: List<Pair<Long, Long>>) =
        speech.map { (s, e) -> (s - 150 + r.nextLong(250)) to (e + r.nextLong(700)) }

    /** Нива като от [SpeechLog]: тих фон, говор (изместен с [shiftMs]) и случайни шумове, несвързани с репликите. */
    private fun levels(r: Random, fromMs: Long, durMs: Long, speech: List<Pair<Long, Long>>, shiftMs: Long): FloatArray {
        val n = (durMs / SpeechLog.FRAME_MS).toInt()
        val out = FloatArray(n) { (-4.0 + r.nextDouble(-0.3, 0.3)).toFloat() }
        for ((s, e) in speech) {
            val a = ((s + shiftMs - fromMs) / 20).toInt()
            val b = ((e + shiftMs - fromMs) / 20).toInt()
            for (i in max(0, a) until min(n, b)) {
                val pause = if (r.nextInt(6) == 0) -0.9 else 0.0
                out[i] = (-2.4 + pause + r.nextDouble(-0.4, 0.4)).toFloat()
            }
        }
        var t = 0
        while (t < n) {
            t += 100 + r.nextInt(900)
            val len = 20 + r.nextInt(150)
            for (i in t until min(n, t + len)) out[i] = max(out[i], (-2.8 + r.nextDouble(-0.5, 0.5)).toFloat())
        }
        return out
    }

    @Test fun findsLateSubtitles() {
        val r = Random(1)
        val speech = dialogue(r, 0, 8 * 60_000)
        val est = SpeechSync.estimate(levels(r, 0, 8 * 60_000, speech, 2300), 0, cuesFor(r, speech))
        assertNotNull(est)
        assertEquals(2300.0, (est!!.shiftMs + 0).toDouble(), 150.0)
    }

    @Test fun findsEarlySubtitlesLaterInTheFilm() {
        val r = Random(2)
        val from = 20 * 60_000L
        val speech = dialogue(r, from - 90_000, from + 10 * 60_000 + 90_000)
        val est = SpeechSync.estimate(levels(r, from, 10 * 60_000, speech, -7800), from, cuesFor(r, speech))
        assertNotNull(est)
        assertEquals(-7800.0, est!!.shiftMs.toDouble(), 150.0)
    }

    @Test fun exactlyTimedSubtitlesToo() {
        val r = Random(7)
        val speech = dialogue(r, 0, 6 * 60_000)
        val est = SpeechSync.estimate(levels(r, 0, 6 * 60_000, speech, 4100), 0, speech)
        assertNotNull(est)
        assertEquals(4100.0, est!!.shiftMs.toDouble(), 150.0)
    }

    @Test fun manyFilmsWithinATenthOfASecondOrTwo() {
        var worst = 0L
        for (seed in 40..59) {
            val r = Random(seed)
            val shift = r.nextLong(-30_000, 30_000)
            val speech = dialogue(r, 0, 7 * 60_000)
            val est = SpeechSync.estimate(levels(r, 0, 7 * 60_000, speech, shift), 0, cuesFor(r, speech))
            assertNotNull("seed $seed", est)
            worst = max(worst, abs(est!!.shiftMs - shift))
        }
        assert(worst <= 200) { "най-голямата грешка: $worst мс" }
    }

    @Test fun alreadyInSyncStaysNearZero() {
        val r = Random(3)
        val speech = dialogue(r, 0, 6 * 60_000)
        val est = SpeechSync.estimate(levels(r, 0, 6 * 60_000, speech, 0), 0, cuesFor(r, speech))
        assertNotNull(est)
        assertEquals(0.0, est!!.shiftMs.toDouble(), 150.0)
    }

    @Test fun unrelatedSoundGivesNoAnswer() {
        for (seed in 10..29) {
            val r = Random(seed)
            val cues = cuesFor(r, dialogue(r, 0, 8 * 60_000))
            val other = dialogue(Random(seed + 1000), 0, 8 * 60_000)
            val est = SpeechSync.estimate(levels(r, 0, 8 * 60_000, other, 0), 0, cues)
            assertNull("seed $seed: ${est?.shiftMs} z=${est?.z}", est)
        }
    }

    @Test fun tooLittleSoundGivesNoAnswer() {
        val r = Random(4)
        val speech = dialogue(r, 0, 90_000)
        assertNull(SpeechSync.estimate(levels(r, 0, 90_000, speech, 2000), 0, cuesFor(r, speech)))
    }

    /** Истински звук през измервателя: 16 kHz, [channels] канала; говорът е в [speechChannel] (-1 = във всички). */
    private fun hear(r: Random, speech: List<Pair<Long, Long>>, shiftMs: Long, durMs: Long, channels: Int, speechChannel: Int): SpeechLog {
        val log = SpeechLog()
        val meter = SpeechMeter(log)
        val rate = 16_000
        meter.configure(rate, channels)
        val shifted = speech.map { (s, e) -> s + shiftMs to e + shiftMs }
        var k = 0
        val total = durMs * rate / 1000
        val chunk = 512
        val buf = ByteBuffer.allocateDirect(chunk * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0L
        while (i < total) {
            buf.clear()
            val startUs = i * 1_000_000L / rate
            val frames = min(chunk.toLong(), total - i).toInt()
            for (f in 0 until frames) {
                val tMs = (i + f) * 1000 / rate
                while (k < shifted.size && shifted[k].second < tMs) k++
                val talking = k < shifted.size && tMs >= shifted[k].first
                val env = 0.05 + 0.2 * (0.5 + 0.5 * sin(2 * PI * 4.0 * tMs / 1000.0))
                val voice = if (talking) (r.nextDouble() - 0.5) * 2 * env else 0.0
                val hum = 0.25 * sin(2 * PI * 80.0 * (i + f) / rate)
                for (c in 0 until channels) {
                    val music = if (speechChannel >= 0 && c != speechChannel) 0.3 * (r.nextDouble() - 0.5) * (1 + sin(tMs / 700.0)) else 0.0
                    val has = speechChannel < 0 || c == speechChannel
                    val x = (if (has) voice else 0.0) + hum + music + 0.005 * (r.nextDouble() - 0.5)
                    buf.putShort((x.coerceIn(-1.0, 1.0) * 32767).toInt().toShort())
                }
            }
            buf.flip()
            meter.pcm16(buf, startUs)
            assertEquals("буферът не бива да се пипа", 0, buf.position())
            i += frames
        }
        return log
    }

    @Test fun meterHearsSpeechInStereo() {
        val r = Random(5)
        val dur = 4 * 60_000L
        val speech = dialogue(r, 0, dur)
        val log = hear(r, speech, 1500, dur, 2, -1)
        val est = SpeechSync.estimate(log.snapshot(0, dur), 0, cuesFor(r, speech))
        assertNotNull(est)
        assertEquals(1500.0, est!!.shiftMs.toDouble(), 150.0)
    }

    @Test fun meterListensToTheCentreOf51() {
        val r = Random(6)
        val dur = 4 * 60_000L
        val speech = dialogue(r, 0, dur)
        // Силна музика в другите пет канала, говорът е само в средния (трети) канал.
        val log = hear(r, speech, -3200, dur, 6, 2)
        val est = SpeechSync.estimate(log.snapshot(0, dur), 0, cuesFor(r, speech))
        assertNotNull(est)
        assertEquals(-3200.0, est!!.shiftMs.toDouble(), 150.0)
    }

    @Test fun cuesKnowWhenTheyEnd() {
        val srt = "1\n00:00:01,000 --> 00:00:03,500\nЗдравей\n\n2\n00:01:02,250 --> 00:01:04,000\nКак си?\n"
        val c = SubShift.cues(srt, "srt")
        assertEquals(listOf(1000L, 62_250L), c.map { it.startMs })
        assertEquals(listOf(3500L, 64_000L), c.map { it.endMs })
        val ass = "[Events]\nDialogue: 0,0:00:05.10,0:00:07.90,Default,,0,0,0,,Здравей\n"
        val a = SubShift.cues(ass, "ass").single()
        assertEquals(5100L, a.startMs)
        assertEquals(7900L, a.endMs)
    }

    @Test fun logKeepsLevelsByTime() {
        val log = SpeechLog()
        log.put(50, -2f)
        log.put(3001, -3f)
        val s = log.snapshot(1000, 1100)
        assertEquals(-2f, s[0])
        assertEquals(5, s.size)
        assert(s[1].isNaN())
        assertEquals(-3f, log.snapshot(60_020, 60_040)[0])
        assertEquals(0, abs(0))
    }
}

class AutoSyncTest {
    @Test fun needsTwoAgreeingEstimates() {
        val a = AutoSync()
        assertEquals(0L, a.next(2300))
        assertEquals(2380L, a.next(2380))
        assertEquals(1, a.fixes)
    }

    @Test fun disagreementWaits() {
        val a = AutoSync()
        assertEquals(0L, a.next(2300))
        assertEquals(0L, a.next(-4000))
        assertEquals(0L, a.next(null))
        assertEquals(-4100L, a.next(-4100))
    }

    @Test fun inSyncSettles() {
        val a = AutoSync()
        assertEquals(0L, a.next(120))
        assertEquals(false, a.settled)
        assertEquals(0L, a.next(-80))
        assertEquals(true, a.settled)
    }

    @Test fun manualStopsIt() {
        val a = AutoSync()
        a.next(2000)
        a.off = true
        assertEquals(0L, a.next(2000))
    }

    @Test fun limitedNumberOfFixes() {
        val a = AutoSync()
        var total = 0
        repeat(20) { total += if (a.next(1000) != 0L) 1 else 0 }
        assertEquals(AutoSync.MAX_FIXES, total)
    }
}
