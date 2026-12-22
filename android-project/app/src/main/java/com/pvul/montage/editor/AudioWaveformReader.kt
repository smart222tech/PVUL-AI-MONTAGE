package com.pvul.montage.editor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/** Декодирует исходную аудиодорожку и строит компактную нормализованную огибающую. */
object AudioWaveformReader {
    private const val WINDOW_MS = 30
    private const val OUTPUT_BUCKETS = 480

    fun read(
        context: Context,
        uri: Uri,
        durationMs: Long,
        onProgress: (Float) -> Unit = {}
    ): List<Float> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("В видео нет аудиодорожки")
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("Неизвестный формат аудио")
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val samplesPerWindow = max(1, sampleRate * WINDOW_MS / 1000 * channels)
            val totalUs = (durationMs.coerceAtLeast(1L) * 1000L).toFloat()
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val windows = ArrayList<Float>()
                val info = MediaCodec.BufferInfo()
                var sumSquares = 0.0
                var sampleCount = 0
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                    if (!inputDone) {
                        val inputIndex = codec.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val input = codec.getInputBuffer(inputIndex) ?: error("Audio input buffer unavailable")
                            input.clear()
                            val size = extractor.readSampleData(input, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                    if (outputIndex >= 0) {
                        val output = codec.getOutputBuffer(outputIndex)
                        if (output != null && info.size > 0) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            val samples = output.order(ByteOrder.nativeOrder()).asShortBuffer()
                            while (samples.hasRemaining()) {
                                val sample = samples.get() / 32768.0
                                sumSquares += sample * sample
                                sampleCount++
                                if (sampleCount >= samplesPerWindow) {
                                    windows += sqrt(sumSquares / sampleCount).toFloat()
                                    sumSquares = 0.0
                                    sampleCount = 0
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        onProgress((info.presentationTimeUs / totalUs).coerceIn(0f, 1f))
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
                if (sampleCount > 0) windows += sqrt(sumSquares / sampleCount).toFloat()
                onProgress(1f)
                return WaveformReducer.reduce(windows, OUTPUT_BUCKETS)
            } finally {
                codec.stop()
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }
}

/** Равномерно сводит RMS-окна в фиксированное число столбцов и нормализует пики. */
object WaveformReducer {
    fun reduce(windows: List<Float>, bucketCount: Int): List<Float> {
        if (windows.isEmpty() || bucketCount <= 0) return emptyList()
        val buckets = List(minOf(bucketCount, windows.size)) { bucket ->
            val start = bucket * windows.size / minOf(bucketCount, windows.size)
            val end = ((bucket + 1) * windows.size / minOf(bucketCount, windows.size)).coerceAtLeast(start + 1)
            windows.subList(start, end).maxOfOrNull { it.coerceAtLeast(0f) } ?: 0f
        }
        val peak = buckets.maxOrNull() ?: 0f
        if (peak <= 0f) return buckets.map { 0f }
        return buckets.map { (it / peak).coerceIn(0f, 1f) }
    }
}
