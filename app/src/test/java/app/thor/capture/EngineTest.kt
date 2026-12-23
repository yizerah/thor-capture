package app.thor.capture

import app.thor.capture.Button.A
import app.thor.capture.Button.ANBERNIC
import app.thor.capture.Button.AYN
import app.thor.capture.Button.B
import app.thor.capture.Button.BACK
import app.thor.capture.Button.HOME
import app.thor.capture.Button.L1
import app.thor.capture.Button.L3
import app.thor.capture.Button.R1
import app.thor.capture.Button.R3
import app.thor.capture.Button.SELECT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private var combos = mapOf<Action, Combo>()
    private val ran = mutableListOf<Action>()
    private val replayed = mutableListOf<Button>()
    private val replayedHeld = mutableListOf<Button>()
    private var owns = true
    private var now = 0L
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val engine = Engine({ combos }, { ran += it }, { button, held -> (if (held) replayedHeld else replayed) += button }, { owns }) { delay, block ->
        val timer = now + delay to block
        timers += timer
        val cancel = { timers.remove(timer); Unit }
        cancel
    }

    private fun bind(vararg pairs: Pair<Action, Combo>) {
        combos = mapOf(*pairs)
    }

    private fun combo(vararg buttons: Button, press: Press = Press.ONCE) = Combo(buttons.toSet(), press)

    private fun pass(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
            timers.remove(next)
            now = next.first
            next.second()
        }
        now = end
    }

    private fun tap(button: Button) {
        engine.down(button)
        pass(50)
        engine.up(button)
        pass(50)
    }

    @Test fun oneTimeComboRunsAtOnceAndSwallowsOnlyTheLastButton() {
        bind(Action.SHOT to combo(SELECT, L1))
        assertFalse(engine.down(SELECT))
        assertTrue(engine.down(L1))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(engine.up(L1))
        assertFalse(engine.up(SELECT))
        pass(1000)
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun anbernicButtonKeepsItsOwnJobWhenPressedAlone() {
        bind(Action.SHOT to combo(ANBERNIC, L1))
        assertFalse(engine.down(ANBERNIC))
        assertFalse(engine.up(ANBERNIC))
        pass(1000)
        assertEquals(emptyList<Button>(), replayed)
        assertFalse(engine.down(ANBERNIC))
        assertTrue(engine.down(L1))
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun orderDoesNotMatter() {
        bind(Action.SHOT to combo(SELECT, L1))
        assertFalse(engine.down(L1))
        assertTrue(engine.down(SELECT))
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun threeButtonsNeedAllThree() {
        bind(Action.SHOT to combo(L3, R3, L1))
        assertFalse(engine.down(L3))
        assertFalse(engine.down(R3))
        assertTrue(ran.isEmpty())
        assertTrue(engine.down(L1))
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun aLargerComboWinsOverTheSmallerOneInsideIt() {
        bind(Action.SHOT to combo(L3, R3), Action.SHOT_TOP to combo(L3, R3, L1))
        engine.down(L3)
        engine.down(R3)
        assertTrue(ran.isEmpty())
        engine.down(L1)
        engine.up(L1)
        engine.up(R3)
        engine.up(L3)
        pass(1000)
        assertEquals(listOf(Action.SHOT_TOP), ran)
    }

    @Test fun theSmallerComboRunsOnReleaseHoweverLongItWasHeld() {
        bind(Action.SHOT to combo(L3, R3), Action.SHOT_TOP to combo(L3, R3, L1))
        engine.down(L3)
        engine.down(R3)
        pass(900)
        engine.up(R3)
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun doublePressNeedsTwoQuickTapsAndLeavesTheButtonToTheGame() {
        bind(Action.SHOT to combo(R3, press = Press.DOUBLE))
        assertFalse(engine.down(R3))
        assertFalse(engine.up(R3))
        pass(100)
        assertTrue(ran.isEmpty())
        tap(R3)
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun slowSecondTapDoesNotCount() {
        bind(Action.SHOT to combo(R3, press = Press.DOUBLE))
        tap(R3)
        pass(400)
        tap(R3)
        assertTrue(ran.isEmpty())
    }

    @Test fun anotherButtonBreaksTheSeries() {
        bind(Action.SHOT to combo(R3, press = Press.DOUBLE))
        tap(R3)
        tap(A)
        tap(R3)
        assertTrue(ran.isEmpty())
    }

    @Test fun longHoldsAreNotTaps() {
        bind(Action.SHOT to combo(R1, press = Press.DOUBLE))
        engine.down(R1)
        pass(700)
        engine.up(R1)
        tap(R1)
        assertTrue(ran.isEmpty())
    }

    @Test fun twiceAndThreeTimesOnTheSameButton() {
        bind(Action.SHOT to combo(R3, press = Press.DOUBLE), Action.RECORD to combo(R3, press = Press.TRIPLE))
        tap(R3)
        tap(R3)
        assertTrue(ran.isEmpty())
        pass(400)
        assertEquals(listOf(Action.SHOT), ran)
        ran.clear()
        repeat(3) { tap(R3) }
        assertEquals(listOf(Action.RECORD), ran)
    }

    @Test fun onceAndTwiceOnTheSameCombo() {
        bind(Action.SHOT to combo(L3, R3), Action.RECORD to combo(L3, R3, press = Press.DOUBLE))
        engine.down(L3)
        assertTrue(engine.down(R3))
        engine.up(R3)
        assertTrue(ran.isEmpty())
        pass(400)
        assertEquals(listOf(Action.SHOT), ran)
        ran.clear()
        tap(R3)
        tap(R3)
        assertEquals(listOf(Action.RECORD), ran)
    }

    @Test fun holdingOneButtonAndTappingTheOtherCounts() {
        bind(Action.SHOT to combo(SELECT, L1, press = Press.TRIPLE))
        engine.down(SELECT)
        repeat(3) { tap(L1) }
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun longPressRunsWhileStillHeld() {
        bind(Action.SHOT to combo(SELECT, press = Press.LONG))
        assertFalse(engine.down(SELECT))
        pass(499)
        assertTrue(ran.isEmpty())
        pass(1)
        assertEquals(listOf(Action.SHOT), ran)
        engine.up(SELECT)
        assertEquals(1, ran.size)
    }

    @Test fun longPressIsDroppedWhenAnotherButtonJoins() {
        bind(Action.SHOT to combo(L3, press = Press.LONG))
        engine.down(L3)
        engine.down(A)
        pass(900)
        assertTrue(ran.isEmpty())
    }

    @Test fun shortPressBesideALongOne() {
        bind(Action.SHOT to combo(L3, R3), Action.RECORD to combo(L3, R3, press = Press.LONG))
        engine.down(L3)
        engine.down(R3)
        pass(100)
        engine.up(R3)
        engine.up(L3)
        assertEquals(listOf(Action.SHOT), ran)
        ran.clear()
        engine.down(L3)
        engine.down(R3)
        pass(600)
        engine.up(R3)
        assertEquals(listOf(Action.RECORD), ran)
    }

    @Test fun homeAloneIsReplayed() {
        bind(Action.SHOT to combo(HOME, R1))
        assertTrue(engine.down(HOME))
        assertTrue(engine.up(HOME))
        assertEquals(listOf(HOME), replayed)
    }

    @Test fun homeUsedInAComboIsNotReplayed() {
        bind(Action.SHOT to combo(HOME, R1))
        engine.down(HOME)
        assertTrue(engine.down(R1))
        engine.up(R1)
        assertTrue(engine.up(HOME))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty())
    }

    @Test fun homeHeldWithAnUnboundButtonIsNotReplayed() {
        bind(Action.SHOT to combo(HOME, R1))
        engine.down(HOME)
        assertFalse(engine.down(A))
        engine.up(A)
        engine.up(HOME)
        assertTrue(replayed.isEmpty())
    }

    @Test fun singleHomeTapComesBackAfterTheWaitForASecond() {
        bind(Action.SHOT to combo(HOME, press = Press.DOUBLE))
        engine.down(HOME)
        assertTrue(engine.up(HOME))
        assertTrue(replayed.isEmpty())
        pass(300)
        assertEquals(listOf(HOME), replayed)
        assertTrue(ran.isEmpty())
    }

    @Test fun doubleHomeRunsAndDoesNotGoHome() {
        bind(Action.SHOT to combo(HOME, press = Press.DOUBLE))
        tap(HOME)
        tap(HOME)
        pass(1000)
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty())
    }

    @Test fun tapsThatComeToNothingAllComeBack() {
        bind(Action.SHOT to combo(BACK, press = Press.TRIPLE))
        tap(BACK)
        tap(BACK)
        pass(1000)
        assertTrue(ran.isEmpty())
        assertEquals(listOf(BACK, BACK), replayed)
    }

    @Test fun longHomeRunsAndAShortOneGoesHome() {
        bind(Action.SHOT to combo(HOME, press = Press.LONG))
        tap(HOME)
        assertEquals(listOf(HOME), replayed)
        engine.down(HOME)
        pass(600)
        engine.up(HOME)
        assertEquals(listOf(Action.SHOT), ran)
        assertEquals(1, replayed.size)
    }

    @Test fun aynKeepsItsTapAndItsHoldWhenPressedAlone() {
        bind(Action.SHOT to combo(AYN, L1))
        assertTrue(engine.down(AYN))
        pass(400)
        assertTrue(engine.up(AYN))
        pass(1000)
        assertEquals(listOf(AYN), replayed)
        engine.down(AYN)
        pass(800)
        assertTrue(replayedHeld.isEmpty())
        pass(200)
        assertEquals(listOf(AYN), replayedHeld)
        assertTrue(engine.up(AYN))
        assertEquals(1, replayed.size)
        assertTrue(ran.isEmpty())
    }

    @Test fun aynInAComboDoesNothingElse() {
        bind(Action.SHOT to combo(AYN, L1))
        engine.down(AYN)
        assertTrue(engine.down(L1))
        pass(1000)
        engine.up(L1)
        assertTrue(engine.up(AYN))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty() && replayedHeld.isEmpty())
    }

    @Test fun aynOverAHeldGameButtonKeepsItsOwnJob() {
        bind(Action.SHOT to combo(AYN, L1))
        engine.down(R1)
        assertFalse(engine.down(AYN))
        assertFalse(engine.up(AYN))
        engine.up(R1)
        engine.down(L1)
        assertTrue(engine.down(AYN))
        assertEquals(listOf(Action.SHOT), ran)
    }

    @Test fun aynTappedThenHeldGivesTheTapBackFirst() {
        bind(Action.SHOT to combo(AYN, press = Press.DOUBLE))
        tap(AYN)
        engine.down(AYN)
        pass(1000)
        assertEquals(listOf(AYN), replayed)
        assertEquals(listOf(AYN), replayedHeld)
        engine.up(AYN)
        pass(1000)
        assertEquals(1, replayed.size)
        assertTrue(ran.isEmpty())
    }

    @Test fun aynIsLeftToTheSystemWhenItCannotBeGivenBack() {
        bind(Action.SHOT to combo(AYN, L1))
        owns = false
        assertFalse(engine.down(AYN))
        pass(1000)
        assertTrue(engine.down(L1))
        engine.up(L1)
        assertFalse(engine.up(AYN))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty() && replayedHeld.isEmpty())
    }

    @Test fun longAynRunsInPlaceOfItsHold() {
        bind(Action.SHOT to combo(AYN, press = Press.LONG))
        engine.down(AYN)
        pass(600)
        engine.up(AYN)
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty() && replayedHeld.isEmpty())
    }

    @Test fun homeIsLeftToAnotherTool() {
        bind(Action.SHOT to combo(HOME, R1))
        owns = false
        assertFalse(engine.down(HOME))
        assertTrue(engine.down(R1))
        engine.up(R1)
        assertFalse(engine.up(HOME))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty())
    }

    @Test fun homeWithoutCombosIsUntouched() {
        assertFalse(engine.down(HOME))
        assertFalse(engine.up(HOME))
    }

    @Test fun backAsLastButtonIsSwallowedAndNotReplayed() {
        bind(Action.SHOT to combo(SELECT, BACK))
        engine.down(SELECT)
        assertTrue(engine.down(BACK))
        assertTrue(engine.up(BACK))
        assertEquals(listOf(Action.SHOT), ran)
        assertTrue(replayed.isEmpty())
    }

    @Test fun backOverAHeldGameButtonStaysTheGames() {
        bind(Action.SHOT to combo(BACK, R1))
        engine.down(A)
        assertFalse(engine.down(BACK))
        assertFalse(engine.up(BACK))
    }

    @Test fun resetDropsWaitingTaps() {
        bind(Action.SHOT to combo(L3, R3), Action.RECORD to combo(L3, R3, press = Press.DOUBLE))
        engine.down(L3)
        engine.down(R3)
        engine.up(R3)
        engine.reset()
        pass(1000)
        assertTrue(ran.isEmpty())
    }

    @Test fun recordingTakesEveryButtonHeldTogether() {
        var recorded: Set<Button>? = null
        engine.record { recorded = it }
        assertTrue(engine.down(HOME))
        assertTrue(engine.down(L1))
        assertTrue(engine.down(R1))
        assertNull(recorded)
        assertTrue(engine.up(R1))
        assertEquals(setOf(HOME, L1, R1), recorded)
        assertTrue(engine.up(L1))
        assertTrue(engine.up(HOME))
        assertTrue(ran.isEmpty())
        assertTrue(replayed.isEmpty())
    }

    @Test fun recordingWaitsForEnoughButtons() {
        var calls = 0
        var recorded: Set<Button>? = null
        engine.record { calls++; recorded = it }
        tap(A)
        assertEquals(0, calls)
        engine.down(SELECT)
        engine.down(L1)
        engine.up(L1)
        assertEquals(1, calls)
        assertEquals(setOf(SELECT, L1), recorded)
    }

    @Test fun recordingASingleButtonWhenAllowed() {
        var recorded: Set<Button>? = null
        engine.record(minimum = 1) { recorded = it }
        tap(R3)
        assertEquals(setOf(R3), recorded)
    }

    @Test fun bAloneCancelsRecording() {
        var calls = 0
        var recorded: Set<Button>? = setOf(A)
        engine.record { calls++; recorded = it }
        tap(B)
        assertEquals(1, calls)
        assertNull(recorded)
    }
}
