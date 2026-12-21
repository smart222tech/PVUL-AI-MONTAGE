package com.pvul.montage

import com.pvul.montage.editor.Cut
import com.pvul.montage.editor.EditPlan
import com.pvul.montage.editor.Pause
import com.pvul.montage.editor.Segment
import com.pvul.montage.editor.detectPauses
import org.junit.Assert.assertEquals
import org.junit.Test

class EditPlanTest {

    @Test
    fun keepSegmentsSkipsEnabledCuts() {
        val plan = EditPlan(10_000, listOf(Cut(0, 2000, 3000), Cut(1, 5000, 6000)))
        assertEquals(
            listOf(Segment(0, 2000), Segment(3000, 5000), Segment(6000, 10_000)),
            plan.keepSegments()
        )
    }

    @Test
    fun disabledCutIsKept() {
        val plan = EditPlan(10_000, listOf(Cut(0, 2000, 3000, enabled = false)))
        assertEquals(listOf(Segment(0, 10_000)), plan.keepSegments())
    }

    @Test
    fun cutsOutsideDurationAreClamped() {
        val plan = EditPlan(4_000, listOf(Cut(0, 3500, 9000)))
        assertEquals(listOf(Segment(0, 3500)), plan.keepSegments())
    }

    @Test
    fun detectsLongPauseInEnvelope() {
        // 100 окон по 30 мс: тихие окна 40..69 (900 мс), остальное — речь.
        val env = FloatArray(100) { if (it in 40..69) -80f else -20f }
        val (_, pauses) = detectPauses(env, minPauseMs = 500)
        assertEquals(listOf(Pause(1200, 2100)), pauses)
    }

    @Test
    fun shortPauseIsIgnored() {
        val env = FloatArray(100) { if (it in 40..49) -80f else -20f } // 300 мс
        val (_, pauses) = detectPauses(env, minPauseMs = 500)
        assertEquals(emptyList<Pause>(), pauses)
    }
}
