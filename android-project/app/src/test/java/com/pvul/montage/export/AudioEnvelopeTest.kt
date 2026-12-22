package com.pvul.montage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioEnvelopeTest {
    @Test fun fadeInStartsSilentAndReachesUnity() {
        assertEquals(0f, AudioEnvelope.gainAt(0L, 5000L, 1000L, 0L), 0.0001f)
        assertEquals(1f, AudioEnvelope.gainAt(1000L, 5000L, 1000L, 0L), 0.0001f)
    }

    @Test fun fadeOutReachesSilenceAtClipEnd() {
        assertEquals(0f, AudioEnvelope.gainAt(5000L, 5000L, 0L, 500L), 0.0001f)
        assertEquals(1f, AudioEnvelope.gainAt(4500L, 5000L, 0L, 500L), 0.0001f)
    }

    @Test fun noFadePreservesBaseGain() {
        assertEquals(0.4f, AudioEnvelope.gainAt(1200L, 5000L, 0L, 0L, 0.4f), 0.0001f)
    }

    @Test fun duckingReducesMusicDuringSpeechAndRestoresAfterRelease() {
        val speech = listOf(AudioTimeRange(1000L, 2000L))
        assertEquals(1f, AudioEnvelope.duckGainAt(700L, speech, 0.2f), 0.0001f)
        assertEquals(0.2f, AudioEnvelope.duckGainAt(1500L, speech, 0.2f), 0.0001f)
        assertTrue(AudioEnvelope.duckGainAt(2100L, speech, 0.2f) < 1f)
        assertEquals(1f, AudioEnvelope.duckGainAt(2400L, speech, 0.2f), 0.0001f)
    }

    @Test fun mapsSpeechRangesAfterRemovedSegments() {
        val mapped = AudioEnvelope.mapRangesToOutput(
            listOf(AudioTimeRange(1000L, 3000L), AudioTimeRange(5000L, 7000L)),
            listOf(AudioTimeRange(0L, 2000L), AudioTimeRange(4000L, 8000L))
        )
        assertEquals(listOf(AudioTimeRange(1000L, 2000L), AudioTimeRange(2000L, 4000L)), mapped)
    }

    @Test fun speechRangesAreComplementOfMergedPauses() {
        val speech = AudioEnvelope.speechRangesFromPauses(
            5000L, listOf(AudioTimeRange(1000L, 2000L), AudioTimeRange(1800L, 2500L))
        )
        assertEquals(listOf(AudioTimeRange(0L, 1000L), AudioTimeRange(2500L, 5000L)), speech)
    }
}
