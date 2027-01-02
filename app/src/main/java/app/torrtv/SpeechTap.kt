package app.torrtv

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import app.torrtv.data.subs.SpeechLog
import app.torrtv.data.subs.SpeechMeter
import java.nio.ByteBuffer

/**
 * Звуковият изход на плеъра с „ухо“: всичко минава към истинския изход непроменено, а отстрани се мери кога
 * се говори (за наместването на субтитрите по говора). Ако нещо в мерането се обърка, то просто спира - звукът не се пипа.
 */
@OptIn(UnstableApi::class)
class SpeechTap(sink: AudioSink, log: SpeechLog) : ForwardingAudioSink(sink) {
    private val meter = SpeechMeter(log)
    private var float = false
    private var on = false
    private var streamOffsetUs = Long.MIN_VALUE
    private var lastPts = Long.MIN_VALUE
    private var broken = false

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
        val pcm = MimeTypes.AUDIO_RAW == inputFormat.sampleMimeType
        float = inputFormat.pcmEncoding == C.ENCODING_PCM_FLOAT
        on = !broken && pcm && (float || inputFormat.pcmEncoding == C.ENCODING_PCM_16BIT) &&
            inputFormat.sampleRate > 0 && inputFormat.channelCount > 0
        if (on) meter.configure(inputFormat.sampleRate, inputFormat.channelCount)
        lastPts = Long.MIN_VALUE
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        streamOffsetUs = outputStreamOffsetUs
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        // Един и същ буфер идва по няколко пъти, докато изходът го поеме целия - мери се само първия път.
        if (on && presentationTimeUs != lastPts) {
            lastPts = presentationTimeUs
            try {
                val off = if (streamOffsetUs != Long.MIN_VALUE) streamOffsetUs else if (presentationTimeUs < 86_400_000_000L) 0L else -1L
                if (off >= 0) {
                    val us = presentationTimeUs - off
                    if (float) meter.pcmFloat(buffer, us) else meter.pcm16(buffer, us)
                }
            } catch (e: Throwable) {
                broken = true
                on = false
            }
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        super.flush()
        meter.reset()
        lastPts = Long.MIN_VALUE
    }

    override fun reset() {
        super.reset()
        meter.reset()
        lastPts = Long.MIN_VALUE
    }

    /** Същият като стандартния, само звуковият изход е с „ухо“. */
    class Renderers(context: Context, private val log: SpeechLog) : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? {
            val sink = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams) ?: return null
            return SpeechTap(sink, log)
        }
    }
}
