/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateFrameTransitionTest {
    private val source = CandidatePoint(0, 0)
    private val dest = CandidatePoint(100, 60)

    @Test
    fun easeOutIsFrontLoaded() {
        val transition = CandidateFrameTransition()
        transition.start(source, dest, 0L, 120)
        assertTrue(transition.active)
        assertEquals(source, transition.sample(0L))
        // ease-out cubic: t=0.5 -> 0.875（旧 smoothstep 只有 0.5）
        assertEquals(CandidatePoint(88, 53), transition.sample(60L))
        assertEquals(dest, transition.target())
    }

    @Test
    fun interpolationIsContinuousNotQuantized() {
        val transition = CandidateFrameTransition()
        transition.start(source, dest, 0L, 120)
        val first = transition.sample(17L).x
        val second = transition.sample(33L).x
        val third = transition.sample(50L).x
        assertTrue(first > 0)
        assertTrue(second > first)
        assertTrue(third > second)
    }

    @Test
    fun landsExactlyOnTargetAndStops() {
        val transition = CandidateFrameTransition()
        transition.start(source, dest, 100L, 120)
        assertEquals(dest, transition.sample(220L))
        assertFalse(transition.active)
        assertEquals(dest, transition.sample(500L))
    }

    @Test
    fun noTransitionWhenDurationOrDistanceIsZero() {
        val zeroDuration = CandidateFrameTransition()
        zeroDuration.start(source, dest, 0L, 0)
        assertFalse(zeroDuration.active)
        assertEquals(dest, zeroDuration.sample(10L))

        val zeroDistance = CandidateFrameTransition()
        zeroDistance.start(source, source, 0L, 120)
        assertFalse(zeroDistance.active)
    }

    @Test
    fun canBeInterruptedByNewTarget() {
        val transition = CandidateFrameTransition()
        transition.start(source, dest, 0L, 120)
        transition.sample(40L)
        val redirected = CandidatePoint(-40, 20)
        transition.start(CandidatePoint(40, 30), redirected, 40L, 120)
        assertTrue(transition.active)
        assertEquals(redirected, transition.target())
        assertTrue(transition.sample(80L).x < 40)
        assertEquals(redirected, transition.sample(160L))
    }

    @Test
    fun clockGoingBackwardsDoesNotMove() {
        val transition = CandidateFrameTransition()
        transition.start(source, dest, 100L, 120)
        assertEquals(source, transition.sample(90L))
    }
}
