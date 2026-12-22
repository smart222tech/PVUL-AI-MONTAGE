package com.pvul.montage.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneChangeScorerTest {
    @Test
    fun identicalFramesHaveNoChange() {
        val frame = IntArray(64) { 0xFF202020.toInt() }
        assertEquals(0f, SceneChangeScorer.score(frame, frame.copyOf()), 0.001f)
    }

    @Test
    fun fullFrameCutHasMaximumScore() {
        val dark = IntArray(64) { 0xFF101010.toInt() }
        val bright = IntArray(64) { 0xFFF0F0F0.toInt() }
        assertEquals(1f, SceneChangeScorer.score(dark, bright), 0.001f)
    }

    @Test
    fun smallMovingObjectDoesNotLookLikeFullSceneCut() {
        val before = IntArray(100) { 0xFF303030.toInt() }
        val after = before.copyOf()
        for (index in 0 until 8) after[index] = 0xFFEFEFEF.toInt()
        assertEquals(0.08f, SceneChangeScorer.score(before, after), 0.001f)
    }

    @Test
    fun mismatchedFramesReturnZero() {
        assertEquals(0f, SceneChangeScorer.score(intArrayOf(1), intArrayOf(1, 2)), 0.001f)
    }
}
