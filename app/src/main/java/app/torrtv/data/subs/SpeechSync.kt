package app.torrtv.data.subs

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Силата на звука в честотите на говора, на парчета от 20 мс, подредени по времето във филма. Пише я звуковият
 * изход на плеъра (от неговата нишка), чете я наместването на субтитрите. Пази последните около 40 минути изслушан звук.
 */
class SpeechLog {
    private val chunks = LinkedHashMap<Long, FloatArray>()

    @Synchronized
    fun put(frame: Long, level: Float) {
        if (frame < 0) return
        val key = frame / CHUNK
        var arr = chunks[key]
        if (arr == null) {
            if (chunks.size >= MAX_CHUNKS) chunks.remove(chunks.keys.first())
            arr = FloatArray(CHUNK) { Float.NaN }
            chunks[key] = arr
        }
        arr[(frame % CHUNK).toInt()] = level
    }

    /** Нивата от [fromMs] до [toMs] (NaN там, където звукът не е изслушан). */
    @Synchronized
    fun snapshot(fromMs: Long, toMs: Long): FloatArray {
        val f0 = max(0L, fromMs) / FRAME_MS
        val n = ((toMs / FRAME_MS) - f0).coerceIn(0L, MAX_FRAMES).toInt()
        val out = FloatArray(n) { Float.NaN }
        for (i in 0 until n) {
            val f = f0 + i
            val arr = chunks[f / CHUNK] ?: continue
            out[i] = arr[(f % CHUNK).toInt()]
        }
        return out
    }

    @Synchronized
    fun clear() = chunks.clear()

    companion object {
        const val FRAME_MS = 20L
        const val CHUNK = 3000 // 60 секунди
        const val MAX_CHUNKS = 40
        const val MAX_FRAMES = 30 * 60 * 50L
    }
}

/**
 * Мери звука в честотите на говора (около 200-4000 Hz), без да го променя. При 5.1 и повече канала слуша само
 * средния - там е говорът, а музиката и шумовете са предимно в другите. При стерео говорът е в средата (еднакъв
 * вляво и вдясно), а музиката и шумовете са широки - затова от общото се вади разликата между двата канала.
 */
class SpeechMeter(private val log: SpeechLog) {
    private var rate = 0
    private var channels = 0
    private var pick = -1
    private val hp = Biquad()
    private val lp = Biquad()
    private val hpSide = Biquad()
    private val lpSide = Biquad()
    private var frame = -1L
    private var acc = 0.0
    private var accSide = 0.0
    private var count = 0

    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate
        channels = channelCount
        pick = if (channelCount >= 6) 2 else -1
        if (rate > 0) {
            for (f in listOf(hp, hpSide)) f.highPass(200.0, rate.toDouble())
            for (f in listOf(lp, lpSide)) f.lowPass(min(4000.0, rate * 0.45), rate.toDouble())
        }
        reset()
    }

    /** След превъртане: започва наново (изслушаното дотук остава в [SpeechLog]). */
    fun reset() {
        frame = -1L
        acc = 0.0
        accSide = 0.0
        count = 0
        for (f in listOf(hp, lp, hpSide, lpSide)) f.clear()
    }

    /** 16-битов звук; [startUs] - времето във филма на първата проба. Буферът не се пипа. */
    fun pcm16(buffer: ByteBuffer, startUs: Long) {
        if (rate <= 0 || channels <= 0) return
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val stride = 2 * channels
        val frames = b.remaining() / stride
        var p = b.position()
        for (i in 0 until frames) {
            val us = startUs + i * 1_000_000L / rate
            if (channels == 2) {
                val l = b.getShort(p).toInt()
                val r = b.getShort(p + 2).toInt()
                push((l + r) / 65536.0, (l - r) / 65536.0, us)
            } else {
                val x = if (pick >= 0) b.getShort(p + 2 * pick) / 32768.0 else {
                    var s = 0
                    for (c in 0 until channels) s += b.getShort(p + 2 * c)
                    s / (32768.0 * channels)
                }
                push(x, 0.0, us)
            }
            p += stride
        }
    }

    /** Звук с плаваща запетая (-1..1). */
    fun pcmFloat(buffer: ByteBuffer, startUs: Long) {
        if (rate <= 0 || channels <= 0) return
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val stride = 4 * channels
        val frames = b.remaining() / stride
        var p = b.position()
        for (i in 0 until frames) {
            val us = startUs + i * 1_000_000L / rate
            if (channels == 2) {
                val l = b.getFloat(p).toDouble()
                val r = b.getFloat(p + 4).toDouble()
                push((l + r) / 2, (l - r) / 2, us)
            } else {
                val x = if (pick >= 0) b.getFloat(p + 4 * pick).toDouble() else {
                    var s = 0.0
                    for (c in 0 until channels) s += b.getFloat(p + 4 * c)
                    s / channels
                }
                push(x, 0.0, us)
            }
            p += stride
        }
    }

    private fun push(x: Double, side: Double, us: Long) {
        val y = lp.step(hp.step(x))
        val f = Math.floorDiv(us, SpeechLog.FRAME_MS * 1000)
        if (f != frame) {
            if (frame >= 0 && count > 0) {
                // Каквото е еднакво в двата канала (говорът) остава; широкото (музика, шумове) се изважда, до -10 dB.
                val e = max(acc - accSide, acc * 0.1)
                log.put(frame, log10(e / count + 1e-10).toFloat())
            }
            frame = f
            acc = 0.0
            accSide = 0.0
            count = 0
        }
        acc += y * y
        if (channels == 2) {
            val ys = lpSide.step(hpSide.step(side))
            accSide += ys * ys
        }
        count++
    }

    /** Двуполюсен филтър (по „Audio EQ Cookbook“). */
    private class Biquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun lowPass(f: Double, fs: Double, q: Double = 0.7071) {
            val w = 2 * PI * f / fs
            val cw = cos(w)
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha
            b0 = (1 - cw) / 2 / a0; b1 = (1 - cw) / a0; b2 = b0
            a1 = -2 * cw / a0; a2 = (1 - alpha) / a0
        }

        fun highPass(f: Double, fs: Double, q: Double = 0.7071) {
            val w = 2 * PI * f / fs
            val cw = cos(w)
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha
            b0 = (1 + cw) / 2 / a0; b1 = -(1 + cw) / a0; b2 = b0
            a1 = -2 * cw / a0; a2 = (1 - alpha) / a0
        }

        fun clear() {
            z1 = 0.0
            z2 = 0.0
        }

        fun step(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }
}

/**
 * Кога оценката да се приложи: само когато две поредни сигурни оценки са съгласни (до 0,25 с) и изместването
 * е поне 0,3 с. След две оценки „наместено“ подред проверките стават редки. Най-много [MAX_FIXES] поправки за субтитър.
 */
class AutoSync {
    /** Изключено за този субтитър (наместен е ръчно). */
    var off = false
    var settled = false
        private set
    var fixes = 0
        private set
    private var last: Long? = null

    /** Нова оценка (null - несигурна). Връща с колко мс да се преместят субтитрите сега (0 - нищо). */
    fun next(shiftMs: Long?): Long {
        if (off || shiftMs == null) return 0
        val prev = last
        last = shiftMs
        if (abs(shiftMs) < IN_SYNC_MS) {
            if (prev != null && abs(prev) < IN_SYNC_MS) settled = true
            return 0
        }
        if (prev == null || abs(prev - shiftMs) > AGREE_MS || fixes >= MAX_FIXES) return 0
        fixes++
        last = null
        settled = false
        return shiftMs
    }

    companion object {
        const val IN_SYNC_MS = 300L
        const val AGREE_MS = 250L
        const val MAX_FIXES = 4
    }
}

/**
 * Наместване на субтитрите по говора: къде във филма се говори (от [SpeechLog]) се сравнява с това кога са
 * репликите. Изместването, при което двете най-много съвпадат, е търсеното - ако съвпадението е ясно и двете
 * половини на изслушаното го намират и поотделно (случайно съвпадение не се повтаря в независими парчета).
 */
object SpeechSync {
    class Estimate(val shiftMs: Long, val z: Double, val cues: Int, val seconds: Long)

    /** Най-малко колко изслушан звук (сек) и колко реплики трябват, за да се вярва на резултата. */
    const val MIN_SECONDS = 150L
    const val MIN_CUES = 20
    /** Колко ясно трябва да е най-доброто съвпадение спрямо всички други (по медиана и средно отклонение). */
    const val MIN_Z = 5.0
    /** Колко могат да се различават находките на двете половини от общата. */
    const val AGREE_MS = 300L
    private const val SPAN = 1.2 // 12 dB над тихия фон = сигурно говор
    private const val LINGER_MS = 300L

    /**
     * С колко да се преместят субтитрите (мс, + = по-късно), за да съвпаднат с говора. [levels] са нивата от
     * [SpeechLog.snapshot] от [fromMs] нататък, [cues] - репликите (начало и край в мс) с вече приложеното
     * изместване. null - не е сигурно (малко звук или реплики, или няма ясно съвпадение).
     */
    fun estimate(levels: FloatArray, fromMs: Long, cues: List<Pair<Long, Long>>, maxShiftMs: Long = 60_000L): Estimate? {
        val frame = SpeechLog.FRAME_MS
        val n = levels.size
        val valid = levels.count { !it.isNaN() }
        if (valid * frame < MIN_SECONDS * 1000) return null
        val endMs = fromMs + n * frame
        val inside = cues.count { (s, _) -> s in fromMs until endMs }
        if (inside < MIN_CUES) return null
        val act = activity(levels)
        val m = (maxShiftMs / frame).toInt()
        // Репликата обикновено започва с говора, но остава на екрана малко след него (за четене) - краят се скъсява.
        val spans = cues.filter { (s, e) -> max(e, s + 300) > fromMs - maxShiftMs && s < endMs + maxShiftMs }.map { (s, e) ->
            val dur = if (e > s) min(e - s, 10_000L) else 2000L
            val en = s + dur - min(LINGER_MS, dur / 5)
            Math.floorDiv(s - fromMs, frame).toInt() to Math.floorDiv(en - fromMs + frame - 1, frame).toInt()
        }
        val all = scan(act, 0, n, spans, m) ?: return null
        if (all.z < MIN_Z || abs(all.best) >= m) return null
        // Двете половини (по изслушан звук) трябва да намерят същото и поотделно.
        var half = 0
        var c = 0
        while (half < n && c < valid / 2) {
            if (!levels[half].isNaN()) c++
            half++
        }
        val a = scan(act, 0, half, spans, m) ?: return null
        val b = scan(act, half, n, spans, m) ?: return null
        val agree = (AGREE_MS / frame).toInt()
        if (abs(a.best - all.best) > agree || abs(b.best - all.best) > agree) return null
        return Estimate(((all.best + all.frac) * frame).roundToLong(), all.z, inside, valid * frame / 1000)
    }

    private class Scan(val best: Int, val frac: Double, val z: Double)

    /** Съвпадението при всяко изместване от -m до m парчета, само по звука в [from, to). */
    private fun scan(act: DoubleArray, from: Int, to: Int, spans: List<Pair<Int, Int>>, m: Int): Scan? {
        val len = to - from
        if (len <= 0) return null
        var sum = 0.0
        var cnt = 0
        for (i in from until to) if (!act[i].isNaN()) { sum += act[i]; cnt++ }
        if (cnt == 0) return null
        val mean = sum / cnt
        // Суми отначало: колко "говор над средното" има до всяко парче - за бързо сумиране по реплики.
        val pre = DoubleArray(len + 1)
        for (i in 0 until len) {
            val v = act[from + i]
            pre[i + 1] = pre[i] + (if (v.isNaN()) 0.0 else v - mean)
        }
        val near = spans.filter { (k1, k2) -> k2 + m > from && k1 - m < to }
        val scores = DoubleArray(2 * m + 1)
        for (d in -m..m) {
            var sc = 0.0
            for ((k1, k2) in near) {
                val x = (k1 + d - from).coerceIn(0, len)
                val y = (k2 + d - from).coerceIn(0, len)
                if (y > x) sc += pre[y] - pre[x]
            }
            scores[d + m] = sc
        }
        var best = 0
        for (i in scores.indices) if (scores[i] > scores[best]) best = i
        // Медиана и средно отклонение: няколкото високи стойности около върха не разширяват мярката.
        val sorted = scores.copyOf()
        sorted.sort()
        val med = sorted[sorted.size / 2]
        val dev = DoubleArray(scores.size) { abs(scores[it] - med) }
        dev.sort()
        val mad = 1.4826 * dev[dev.size / 2]
        if (mad <= 1e-9) return null
        // По-точно от 20 мс: върхът на парабола през съседите.
        var frac = 0.0
        if (best in 1 until scores.size - 1) {
            val l = scores[best - 1]
            val cc = scores[best]
            val r = scores[best + 1]
            val den = l - 2 * cc + r
            if (den < 0) frac = (0.5 * (l - r) / den).coerceIn(-0.5, 0.5)
        }
        return Scan(best - m, frac, (scores[best] - med) / mad)
    }

    /** 0..1 за всяко парче: колко над тихия фон наоколо (±6 с) е звукът; NaN - няма данни. Леко изгладено (±100 мс). */
    internal fun activity(levels: FloatArray): DoubleArray {
        val n = levels.size
        val block = (1000 / SpeechLog.FRAME_MS).toInt()
        val blocks = (n + block - 1) / block
        val floors = DoubleArray(blocks)
        val tmp = FloatArray(13 * block)
        for (b in 0 until blocks) {
            var k = 0
            val from = max(0, (b - 6) * block)
            val to = min(n, (b + 7) * block)
            for (i in from until to) if (!levels[i].isNaN()) tmp[k++] = levels[i]
            floors[b] = if (k == 0) Double.NaN else {
                java.util.Arrays.sort(tmp, 0, k)
                tmp[(k * 0.15).toInt()].toDouble()
            }
        }
        val raw = DoubleArray(n) { i ->
            val x = levels[i]
            val f = floors[i / block]
            if (x.isNaN() || f.isNaN()) Double.NaN else ((x - f) / SPAN).coerceIn(0.0, 1.0)
        }
        val out = DoubleArray(n)
        for (i in 0 until n) {
            if (raw[i].isNaN()) { out[i] = Double.NaN; continue }
            var s = 0.0
            var c = 0
            for (j in max(0, i - 5)..min(n - 1, i + 5)) if (!raw[j].isNaN()) { s += raw[j]; c++ }
            out[i] = s / c
        }
        return out
    }
}
