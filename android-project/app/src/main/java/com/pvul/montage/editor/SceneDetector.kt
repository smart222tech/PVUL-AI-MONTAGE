package com.pvul.montage.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.util.concurrent.CancellationException

data class SceneMarker(val timeMs: Long, val score: Float)

/** Быстрый локальный поиск резких склеек по разнице яркости соседних кадров. */
object SceneDetector {
    private const val SAMPLE_WIDTH = 64
    private const val SAMPLE_HEIGHT = 36
    private const val CHANGE_THRESHOLD = 0.42f
    private const val MIN_SCENE_GAP_MS = 1_200L

    fun detect(
        context: Context,
        uri: Uri,
        durationMs: Long,
        onProgress: (Float) -> Unit = {}
    ): List<SceneMarker> {
        require(durationMs > 0L) { "Длительность видео неизвестна" }
        val retriever = MediaMetadataRetriever()
        val markers = mutableListOf<SceneMarker>()
        try {
            retriever.setDataSource(context, uri)
            val stepMs = maxOf(350L, durationMs / 720L)
            val totalSamples = ((durationMs + stepMs - 1L) / stepMs).coerceAtLeast(1L)
            var previousPixels: IntArray? = null
            var lastSceneMs = 0L
            var index = 0L

            while (index < totalSamples) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("Scene scan cancelled")
                val timeMs = (index * stepMs).coerceAtMost(durationMs - 1L)
                val frame = retriever.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame != null) {
                    val sample = Bitmap.createScaledBitmap(frame, SAMPLE_WIDTH, SAMPLE_HEIGHT, false)
                    val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
                    sample.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
                    previousPixels?.let { previous ->
                        val score = SceneChangeScorer.score(previous, pixels)
                        if (score >= CHANGE_THRESHOLD && timeMs - lastSceneMs >= MIN_SCENE_GAP_MS) {
                            markers += SceneMarker(timeMs, score)
                            lastSceneMs = timeMs
                        }
                    }
                    previousPixels = pixels
                    if (sample !== frame) sample.recycle()
                    frame.recycle()
                }
                index++
                onProgress((index.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f))
            }
            return markers
        } finally {
            retriever.release()
        }
    }
}

/** Доля пикселей, яркость которых резко изменилась между двумя кадрами. */
object SceneChangeScorer {
    fun score(previous: IntArray, current: IntArray): Float {
        if (previous.isEmpty() || previous.size != current.size) return 0f
        var changed = 0
        for (index in previous.indices) {
            val a = previous[index]
            val b = current[index]
            val lumaA = ((a shr 16 and 0xFF) * 299 + (a shr 8 and 0xFF) * 587 + (a and 0xFF) * 114) / 1000
            val lumaB = ((b shr 16 and 0xFF) * 299 + (b shr 8 and 0xFF) * 587 + (b and 0xFF) * 114) / 1000
            if (kotlin.math.abs(lumaA - lumaB) >= 48) changed++
        }
        return changed.toFloat() / previous.size.toFloat()
    }
}
