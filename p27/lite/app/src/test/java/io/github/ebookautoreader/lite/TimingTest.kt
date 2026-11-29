package io.github.ebookautoreader.lite

import org.junit.Test
import org.junit.Assert.assertEquals

class TimingTest {
    @Test fun synthesisAndPlaybackBlockEvenForLongPeriods() {
        val t = Timing(2500)
        assertEquals(Due.NONE, t.sample(0, false, false))
        assertEquals(Due.NONE, t.sample(100, true, false))
        assertEquals(Due.NONE, t.sample(8000, true, false))
        assertEquals(Due.NONE, t.sample(9000, true, true))
        assertEquals(Due.NONE, t.sample(10000, false, true))
        assertEquals(Due.READ_END, t.sample(10050, false, false))
    }
    @Test fun noExtraWaitForLaterUtterances() {
        val t = Timing(2500)
        t.sample(0, true, true)
        assertEquals(Due.READ_END, t.sample(50, false, false))
    }
    @Test fun silentPagesCanContinueWithoutLimit() {
        val t = Timing(2500)
        repeat(30) { i ->
            t.reset()
            val start = i * 3000L
            assertEquals(Due.NONE, t.sample(start, false, false))
            assertEquals(Due.NONE, t.sample(start + 2499, false, false))
            assertEquals(Due.NO_SPEECH, t.sample(start + 2500, false, false))
        }
    }
    @Test fun unknownNeverTurnsAndRestartsWait() {
        val t = Timing(2500)
        t.sample(0, true, true)
        assertEquals(Due.NONE, t.sample(10000, null, false))
        assertEquals(Due.NONE, t.sample(20000, false, false))
        assertEquals(Due.NO_SPEECH, t.sample(22500, false, false))
    }
    @Test fun silentSynthesisPulseDoesNotTriggerImmediateTurn() {
        val t = Timing(2500)
        t.sample(0, true, false)
        assertEquals(Due.NONE, t.sample(50, false, false))
        assertEquals(Due.NONE, t.sample(2499, false, false))
        assertEquals(Due.NO_SPEECH, t.sample(2550, false, false))
    }
    @Test fun accessibilityEarconAloneDoesNotTriggerImmediateTurn() {
        val t = Timing(2500)
        t.sample(0, false, true)
        assertEquals(Due.NONE, t.sample(50, false, false))
        assertEquals(Due.NONE, t.sample(200, true, false))
        t.sample(300, true, true)
        assertEquals(Due.READ_END, t.sample(400, false, false))
    }
    @Test fun manualOrAutomaticTurnResetsPriorSpeech() {
        val t = Timing(2500)
        t.sample(0, true, true)
        t.reset()
        assertEquals(Due.NONE, t.sample(100, false, false))
        assertEquals(Due.NONE, t.sample(200, true, false))
        assertEquals(Due.NONE, t.sample(300, true, true))
        assertEquals(Due.READ_END, t.sample(350, false, false))
    }
}
