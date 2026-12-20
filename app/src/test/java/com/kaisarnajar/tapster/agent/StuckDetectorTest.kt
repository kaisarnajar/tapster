package com.kaisarnajar.tapster.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckDetectorTest {

    @Test fun progressIsFine() {
        val d = StuckDetector()
        assertEquals(StuckDetector.Verdict.Fine, d.record("tap [1]", "a", true))
        assertEquals(StuckDetector.Verdict.Fine, d.record("tap [2]", "b", true))
    }

    @Test fun sameActionOnAScreenThatChangesByItselfStillCountsAsStuck() {
        val d = StuckDetector()
        val verdicts = (1..5).map { d.record("type \"lofi\" into [9]", "screen$it", true) }
        assertTrue(verdicts[2] is StuckDetector.Verdict.Hint)
        assertTrue(verdicts[3] is StuckDetector.Verdict.PressBack)
        assertTrue(verdicts[4] is StuckDetector.Verdict.GiveUp)
    }

    @Test fun actionsThatChangeNothingGetAHintThenBack() {
        val d = StuckDetector()
        assertEquals(StuckDetector.Verdict.Fine, d.record("tap [1]", "a", false))
        assertTrue(d.record("tap [2]", "a", false) is StuckDetector.Verdict.Hint)
        d.record("tap [3]", "a", false)
        assertTrue(d.record("tap [4]", "a", false) is StuckDetector.Verdict.PressBack)
    }
}
