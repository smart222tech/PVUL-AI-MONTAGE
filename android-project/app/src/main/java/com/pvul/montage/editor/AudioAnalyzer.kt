package com.pvul.montage.editor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.max

/** Шаг анализа огибающей громкости, миллисекунды. Совпадает с окном cutsnap (30 мс). */
const val WINDOW_MS = 30

data class AnalysisResult(val pauses: List<Pause>, val thresholdDb: Float)

/**
 * Локальный анализ звука без нейросетей: декодирует аудио аппаратным декодером,
 * считает громкость окнами по 30 мс и ищет длинные провалы громкости (паузы).
 * Логика порога взята из cut-by-sound: порог = нижние 20% громкости + 12 дБ.
 */
object AudioAnalyzer {

    fun analyze(
        context: Context,
        uri: Uri,
        minPauseMs: Long,
        onProgress: (Float) -> Unit = {}
    ): AnalysisResult {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("В видео нет аудиодорожки")

            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val samplesPerWindow = max(1, sampleRate * WINDOW_MS / 1000 * channels)
            val totalUs = if (durationUs > 0) durationUs.toFloat() else 1f

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()

                val envelope = ArrayList<Float>()
                val info = MediaCodec.BufferInfo()
                var sumSq = 0.0
                var count = 0
                var inputDone = false
                var outputDone = false

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val shorts = codec.getOutputBuffer(outIdx)!!
                            .order(ByteOrder.nativeOrder())
                            .asShortBuffer()
                        while (shorts.hasRemaining()) {
                            val v = shorts.get() / 32768.0
                            sumSq += v * v
                            count++
                            if (count >= samplesPerWindow) {
                                envelope += dbOf(sumSq / count)
                                sumSq = 0.0
                                count = 0
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        onProgress((info.presentationTimeUs / totalUs).coerceIn(0f, 1f))
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
                if (count > 0) envelope += dbOf(sumSq / count)

                val (threshold, pauses) = detectPauses(envelope.toFloatArray(), minPauseMs)
                return AnalysisResult(pauses = pauses, thresholdDb = threshold)
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun dbOf(meanSquare: Double): Float = (10.0 * log10(meanSquare + 1e-12)).toFloat()
}

/** Чистая функция поиска пауз по огибающей, пригодна для модульных тестов. */
internal fun detectPauses(envelope: FloatArray, minPauseMs: Long): Pair<Float, List<Pause>> {
    if (envelope.isEmpty()) return -60f to emptyList()

    val sorted = envelope.sortedArray()
    val floor = sorted[(sorted.size * 0.2f).toInt().coerceIn(0, sorted.lastIndex)]
    val threshold = (floor + 12f).coerceIn(-55f, -30f)

    val minWindows = max(1, (minPauseMs / WINDOW_MS).toInt())
    val pauses = mutableListOf<Pause>()
    var runStart = -1
    for (i in 0..envelope.size) {
        val silent = i < envelope.size && envelope[i] < threshold
        if (silent && runStart < 0) runStart = i
        if (!silent && runStart >= 0) {
            if (i - runStart >= minWindows) {
                pauses += Pause(runStart * WINDOW_MS.toLong(), i * WINDOW_MS.toLong())
            }
            runStart = -1
        }
    }
    return threshold to pauses
}
