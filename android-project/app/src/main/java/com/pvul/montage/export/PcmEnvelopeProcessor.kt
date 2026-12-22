package com.pvul.montage.export

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Applies clip fades and optional timeline-aware music ducking to decoded PCM. */
class PcmEnvelopeProcessor(
    private val gain: Float,
    private val durationMs: Long,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
    private val duckRanges: List<AudioTimeRange> = emptyList(),
    private val duckGain: Float = 0.25f
) : BaseAudioProcessor() {
    private var sampleRate = 0
    private var channelCount = 0
    private var framesProcessed = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        if (sampleRate <= 0 || channelCount <= 0) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        framesProcessed = 0L
        return inputAudioFormat
    }

    override fun onFlush() {
        framesProcessed = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val bytesPerFrame = bytesPerSample * channelCount
        val input = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val frameCount = input.remaining() / bytesPerFrame
        val output = replaceOutputBuffer(frameCount * bytesPerFrame).order(ByteOrder.nativeOrder())
        repeat(frameCount) {
            val timeMs = framesProcessed * 1000L / sampleRate
            val fade = AudioEnvelope.gainAt(timeMs, durationMs, fadeInMs, fadeOutMs, gain)
            val duck = AudioEnvelope.duckGainAt(timeMs, duckRanges, duckGain)
            val frameGain = fade * duck
            repeat(channelCount) {
                when (inputAudioFormat.encoding) {
                    C.ENCODING_PCM_16BIT -> {
                        val sample = input.short.toInt()
                        output.putShort((sample * frameGain).roundToInt().coerceIn(-32768, 32767).toShort())
                    }
                    C.ENCODING_PCM_FLOAT -> {
                        val sample = input.float
                        output.putFloat((sample * frameGain).coerceIn(-1f, 1f))
                    }
                }
            }
            framesProcessed++
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }
}
