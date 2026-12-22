package com.pvul.montage.editor

/** A speech interval returned by voice activity detection. */
data class SpeechRegion(
    val startMs: Long,
    val endMs: Long,
    val confidence: Float
)

/** Converts per-frame speech probabilities into padded, hysteresis-filtered intervals. */
object SpeechTimestampBuilder {
    /** Finds long silent gaps between detected speech regions, including intro/outro silence. */
    fun silenceGaps(
        durationMs: Long,
        regions: List<SpeechRegion>,
        minGapMs: Long = 400L
    ): List<Pair<Long, Long>> {
        val duration = durationMs.coerceAtLeast(0L)
        if (duration == 0L || regions.isEmpty()) return emptyList()
        val normalized = regions.mapNotNull {
            val start = it.startMs.coerceIn(0L, duration)
            val end = it.endMs.coerceIn(0L, duration)
            if (end > start) start to end else null
        }.sortedBy { it.first }
        val merged = mutableListOf<Pair<Long, Long>>()
        normalized.forEach { region ->
            val last = merged.lastOrNull()
            if (last != null && region.first <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, region.second)
            } else merged += region
        }
        val gaps = mutableListOf<Pair<Long, Long>>()
        var cursor = 0L
        val minimumGap = minGapMs.coerceAtLeast(0L)
        merged.forEach { region ->
            if (region.first - cursor >= minimumGap) gaps += cursor to region.first
            cursor = maxOf(cursor, region.second)
        }
        if (duration - cursor >= minimumGap) gaps += cursor to duration
        return gaps
    }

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

        // Audio decoders can emit a few padded samples beyond the container's reported
        // duration. Ignore VAD frames that start outside the actual video timeline.
        val frameDuration = frameMs.coerceAtLeast(1L)
        val frameCount = (((durationMs - 1L) / frameDuration) + 1L)
            .coerceAtMost(probabilities.size.toLong())
            .toInt()
        if (frameCount == 0) return emptyList()

        val minimumSpeech = minSpeechMs.coerceAtLeast(0L)
        val minimumSilence = minSilenceMs.coerceAtLeast(0L)
        val padding = paddingMs.coerceAtLeast(0L)
        val regions = mutableListOf<SpeechRegion>()
        var activeStart: Long? = null
        var silenceStart: Long? = null
        var confidenceSum = 0.0
        var confidenceCount = 0

        fun closeRegion(endMs: Long) {
            val start = activeStart ?: return
            val cleanEnd = endMs.coerceIn(start, durationMs)
            if (cleanEnd - start >= minimumSpeech) {
                val paddedStart = (start - padding).coerceAtLeast(0L)
                val paddedEnd = (cleanEnd + padding).coerceAtMost(durationMs)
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

        probabilities.take(frameCount).forEachIndexed { index, raw ->
            val probability = raw.coerceIn(0f, 1f)
            val time = index.toLong() * frameDuration
            if (activeStart == null) {
                if (probability >= threshold) {
                    activeStart = time
                    confidenceSum = probability.toDouble()
                    confidenceCount = 1
                }
            } else {
                if (probability < negativeThreshold) {
                    if (silenceStart == null) silenceStart = time
                    if (time - silenceStart!! >= minimumSilence) {
                        closeRegion(silenceStart!!)
                    }
                } else {
                    silenceStart = null
                    confidenceSum += probability
                    confidenceCount++
                }
            }
        }
        if (activeStart != null) {
            closeRegion(silenceStart ?: minOf(durationMs, frameCount.toLong() * frameDuration))
        }
        return regions
    }
}
