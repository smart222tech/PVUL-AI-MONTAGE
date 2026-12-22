package com.pvul.montage.export

import kotlin.math.max
import kotlin.math.min

data class AudioTimeRange(val startMs: Long, val endMs: Long)

/** Pure timeline math shared by export processing and unit tests. */
object AudioEnvelope {
    fun gainAt(timeMs: Long, durationMs: Long, fadeInMs: Long, fadeOutMs: Long, baseGain: Float = 1f): Float {
        val duration = durationMs.coerceAtLeast(0L)
        val time = timeMs.coerceIn(0L, duration)
        val fadeIn = fadeInMs.coerceAtLeast(0L)
        val fadeOut = fadeOutMs.coerceAtLeast(0L)
        val inGain = if (fadeIn == 0L) 1f else smoothStep((time.toFloat() / fadeIn).coerceIn(0f, 1f))
        val remaining = (duration - time).coerceAtLeast(0L)
        val outGain = if (fadeOut == 0L) 1f else smoothStep((remaining.toFloat() / fadeOut).coerceIn(0f, 1f))
        return (baseGain.coerceIn(0f, 1f) * min(inGain, outGain)).coerceIn(0f, 1f)
    }

    fun duckGainAt(timeMs: Long, ranges: List<AudioTimeRange>, duckGain: Float, attackMs: Long = 120L, releaseMs: Long = 240L): Float {
        val target = duckGain.coerceIn(0f, 1f)
        if (ranges.isEmpty()) return 1f
        var result = 1f
        ranges.forEach { range ->
            if (range.endMs <= range.startMs) return@forEach
            val attack = attackMs.coerceAtLeast(0L)
            val release = releaseMs.coerceAtLeast(0L)
            val factor = when {
                timeMs < range.startMs - attack -> 1f
                timeMs < range.startMs -> {
                    val p = if (attack == 0L) 1f else ((timeMs - (range.startMs - attack)).toFloat() / attack).coerceIn(0f, 1f)
                    1f - (1f - target) * smoothStep(p)
                }
                timeMs <= range.endMs -> target
                timeMs < range.endMs + release -> {
                    val p = if (release == 0L) 1f else ((timeMs - range.endMs).toFloat() / release).coerceIn(0f, 1f)
                    target + (1f - target) * smoothStep(p)
                }
                else -> 1f
            }
            result = min(result, factor)
        }
        return result.coerceIn(0f, 1f)
    }

    /** Converts source-timeline ranges into the concatenated timeline after cuts are removed. */
    fun mapRangesToOutput(sourceRanges: List<AudioTimeRange>, keptSegments: List<AudioTimeRange>): List<AudioTimeRange> {
        val output = mutableListOf<AudioTimeRange>()
        var outputCursor = 0L
        keptSegments.sortedBy { it.startMs }.forEach { segment ->
            val start = segment.startMs.coerceAtLeast(0L)
            val end = segment.endMs.coerceAtLeast(start)
            sourceRanges.forEach { range ->
                val intersectionStart = max(start, range.startMs)
                val intersectionEnd = min(end, range.endMs)
                if (intersectionEnd > intersectionStart) {
                    output += AudioTimeRange(outputCursor + intersectionStart - start, outputCursor + intersectionEnd - start)
                }
            }
            outputCursor += end - start
        }
        return output.sortedBy { it.startMs }
    }

    /** Speech is the complement of detected silence intervals on the source timeline. */
    fun speechRangesFromPauses(durationMs: Long, pauses: List<AudioTimeRange>): List<AudioTimeRange> {
        val duration = durationMs.coerceAtLeast(0L)
        if (duration == 0L) return emptyList()
        val normalized = pauses.mapNotNull {
            val start = it.startMs.coerceIn(0L, duration)
            val end = it.endMs.coerceIn(0L, duration)
            if (end > start) AudioTimeRange(start, end) else null
        }.sortedBy { it.startMs }
        if (normalized.isEmpty()) return emptyList()
        val merged = mutableListOf<AudioTimeRange>()
        normalized.forEach { range ->
            val last = merged.lastOrNull()
            if (last != null && range.startMs <= last.endMs) {
                merged[merged.lastIndex] = AudioTimeRange(last.startMs, max(last.endMs, range.endMs))
            } else merged += range
        }
        val speech = mutableListOf<AudioTimeRange>()
        var cursor = 0L
        merged.forEach { pause ->
            if (pause.startMs > cursor) speech += AudioTimeRange(cursor, pause.startMs)
            cursor = max(cursor, pause.endMs)
        }
        if (cursor < duration) speech += AudioTimeRange(cursor, duration)
        return speech
    }

    private fun smoothStep(value: Float): Float = value * value * (3f - 2f * value)
}
