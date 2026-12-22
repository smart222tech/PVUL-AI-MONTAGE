package com.pvul.montage.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTimestampBuilderTest {
    @Test fun silenceProducesNoSpeechRegions() {
        assertTrue(SpeechTimestampBuilder.build(List(30) { 0.02f }, 1000L).isEmpty())
    }

    @Test fun detectsSpeechAndAddsPadding() {
        val probabilities = List(30) { index -> if (index in 2..12) 0.9f else 0.05f }
        val result = SpeechTimestampBuilder.build(probabilities, 1000L)
        assertEquals(1, result.size)
        assertEquals(34L, result[0].startMs)
        assertEquals(446L, result[0].endMs)
        assertTrue(result[0].confidence > 0.8f)
    }

    @Test fun ignoresSpeechShorterThanMinimumDuration() {
        val probabilities = List(20) { index -> if (index in 4..8) 0.95f else 0.01f }
        assertTrue(SpeechTimestampBuilder.build(probabilities, 1000L).isEmpty())
    }

    @Test fun silenceGapsIncludeOnlyLongIntroMiddleAndOutroPauses() {
        val gaps = SpeechTimestampBuilder.silenceGaps(
            2000L,
            listOf(
                SpeechRegion(100L, 500L, 0.9f),
                SpeechRegion(1000L, 1500L, 0.8f)
            ),
            minGapMs = 400L
        )
        assertEquals(listOf(500L to 1000L, 1500L to 2000L), gaps)
    }

    @Test fun silenceGapsIgnoreShortPausesAndMergeOverlappingSpeech() {
        val gaps = SpeechTimestampBuilder.silenceGaps(
            1200L,
            listOf(SpeechRegion(0L, 500L, 0.9f), SpeechRegion(450L, 900L, 0.8f)),
            minGapMs = 400L
        )
        assertTrue(gaps.isEmpty())
    }

    @Test fun shortProbabilityDipDoesNotSplitSpeech() {
        val probabilities = List(40) { index ->
            when (index) {
                in 4..10, in 12..24 -> 0.9f
                11 -> 0.1f
                else -> 0.02f
            }
        }
        assertEquals(1, SpeechTimestampBuilder.build(probabilities, 1280L).size)
    }
}
