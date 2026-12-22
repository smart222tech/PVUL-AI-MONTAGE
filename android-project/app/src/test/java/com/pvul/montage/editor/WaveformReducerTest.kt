package com.pvul.montage.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformReducerTest {
    @Test
    fun reducesWindowsToRequestedBucketCount() {
        val result = WaveformReducer.reduce((1..100).map { it.toFloat() }, 20)
        assertEquals(20, result.size)
    }

    @Test
    fun normalizesLargestPeakToOne() {
        val result = WaveformReducer.reduce(listOf(0.1f, 0.5f, 1f), 3)
        assertEquals(1f, result.maxOrNull()!!, 0.0001f)
    }

    @Test
    fun silenceProducesZeroLevels() {
        val result = WaveformReducer.reduce(listOf(0f, 0f, 0f), 3)
        assertTrue(result.all { it == 0f })
    }

    @Test
    fun emptyInputProducesNoBuckets() {
        assertTrue(WaveformReducer.reduce(emptyList(), 40).isEmpty())
    }

    @Test
    fun invalidBucketCountProducesNoBuckets() {
        assertTrue(WaveformReducer.reduce(listOf(1f), 0).isEmpty())
    }
}
