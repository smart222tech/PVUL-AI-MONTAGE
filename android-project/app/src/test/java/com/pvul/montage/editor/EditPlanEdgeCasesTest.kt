package com.pvul.montage.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class EditPlanEdgeCasesTest {

    @Test
    fun overlappingCutsAreMergedWithoutRestoringRemovedTime() {
        val plan = EditPlan(
            1_000L,
            listOf(
                Cut(1, 400L, 700L),
                Cut(0, 200L, 500L)
            )
        )

        assertEquals(
            listOf(Segment(0L, 200L), Segment(700L, 1_000L)),
            plan.keepSegments()
        )
    }

    @Test
    fun emptyAndInvertedCutsAreIgnored() {
        val plan = EditPlan(
            1_000L,
            listOf(
                Cut(0, 300L, 300L),
                Cut(1, 800L, 600L)
            )
        )

        assertEquals(listOf(Segment(0L, 1_000L)), plan.keepSegments())
    }

    @Test
    fun keptFragmentsShorterThanOneHundredMillisecondsAreFiltered() {
        val plan = EditPlan(
            1_000L,
            listOf(
                Cut(0, 0L, 950L)
            )
        )

        assertEquals(emptyList<Segment>(), plan.keepSegments())
    }

    @Test
    fun cutsAreClampedToValidTimelineBounds() {
        val plan = EditPlan(
            1_000L,
            listOf(
                Cut(0, -200L, 200L),
                Cut(1, 1_200L, 1_500L)
            )
        )

        assertEquals(listOf(Segment(200L, 1_000L)), plan.keepSegments())
    }
}
