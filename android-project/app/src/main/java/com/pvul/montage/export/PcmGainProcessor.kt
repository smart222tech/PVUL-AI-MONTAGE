package com.pvul.montage.export

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Applies a fixed linear gain to decoded PCM audio.
 * Supports PCM 16-bit and float, preserving the incoming format.
 */
class PcmGainProcessor(private val gain: Float) : BaseAudioProcessor() {
    private val safeGain = gain.coerceIn(0f, 1f)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        val output = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        val input = inputBuffer.duplicate().order(ByteOrder.nativeOrder())

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                while (input.remaining() >= 2) {
                    val sample = input.short.toInt()
                    output.putShort((sample * safeGain).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                while (input.remaining() >= 4) {
                    val sample = input.float
                    output.putFloat((sample * safeGain).coerceIn(-1f, 1f))
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }
}
