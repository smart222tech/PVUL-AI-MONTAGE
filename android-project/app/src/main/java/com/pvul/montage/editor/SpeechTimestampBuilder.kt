package com.pvul.montage.editor

/** A speech interval returned by voice activity detection. */
data class SpeechRegion(
    val startMs: Long,
    val endMs: Long,
    val confidence: Float
)

/** Converts per-frame speech probabilities into padded, hysteresis-filtered intervals. */
object SpeechTimestampBuilder {
    fun build(
        probabilities: List<Float>,
        durationMs: Long,
        frameMs: Long = 32L,
        threshold: Float = 0.5f,
        negativeThreshold: Float = 0.35f,
        minSpeechMs: Long = 250L,
        minSilenceMs: Long = 120L,
        paddingMs: Long = 30L
    ): List<SpeechRegion> {
        if (probabilities.isEmpty() || durationMs <= 0L) return emptyList()
        val regions = mutableListOf<SpeechRegion>()
        var activeStart: Long? = null
        var silenceStart: Long? = null
        var confidenceSum = 0.0
        var confidenceCount = 0

        fun closeRegion(endMs: Long) {
            val start = activeStart ?: return
            val cleanEnd = endMs.coerceIn(start, durationMs)
            if (cleanEnd - start >= minSpeechMs) {
                val paddedStart = (start - paddingMs).coerceAtLeast(0L)
                val paddedEnd = (cleanEnd + paddingMs).coerceAtMost(durationMs)
                regions += SpeechRegion(
                    paddedStart,
                    paddedEnd,
                    if (confidenceCount == 0) 0f else (confidenceSum / confidenceCount).toFloat().coerceIn(0f, 1f)
                )
            }
            activeStart = null
            silenceStart = null
            confidenceSum = 0.0
            confidenceCount = 0
        }

        probabilities.forEachIndexed { index, raw ->
            val probability = raw.coerceIn(0f, 1f)
            val time = index * frameMs
            if (activeStart == null) {
                if (probability >= threshold) {
                    activeStart = time
                    confidenceSum = probability.toDouble()
                    confidenceCount = 1
                }
            } else {
                if (probability < negativeThreshold) {
                    if (silenceStart == null) silenceStart = time
                    if (time - silenceStart!! >= minSilenceMs) {
                        closeRegion(silenceStart!!)
                    } else {
                        confidenceSum += probability
                        confidenceCount++
                    }
                } else {
                    silenceStart = null
                    confidenceSum += probability
                    confidenceCount++
                }
            }
        }
        if (activeStart != null) closeRegion(silenceStart ?: minOf(durationMs, probabilities.size * frameMs))
        return regions
    }
}
