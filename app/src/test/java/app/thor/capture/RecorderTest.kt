package app.thor.capture

import app.thor.capture.root.Pace
import app.thor.capture.root.landscapeRotation
import app.thor.capture.root.quarterTurns
import app.thor.capture.root.sameShape
import app.thor.capture.root.upsideDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RecorderTest {
    private val wide = 1920 to 1080
    private val tall = 1080 to 1920

    private fun landscapeOf(rotation: Int, size: Pair<Int, Int>) = landscapeRotation(rotation, size.first, size.second)

    // the Thor's panels are portrait at rotation 0, and wide at 1 and 3
    @Test fun aPortraitPanelHasTheSameLandscapeWhicheverWayItIsHeldWhenRecordingStarts() {
        val landscapes = listOf(0 to tall, 1 to wide, 2 to tall, 3 to wide).map { (rotation, size) -> landscapeOf(rotation, size) }
        assertEquals(listOf(1, 1, 1, 1), landscapes)
    }

    @Test fun aPanelThatIsLandscapeAtRotationZeroHasTheSameLandscapeToo() {
        val landscapes = listOf(0 to wide, 1 to tall, 2 to wide, 3 to tall).map { (rotation, size) -> landscapeOf(rotation, size) }
        assertEquals(listOf(0, 0, 0, 0), landscapes)
    }

    @Test fun aPortraitPanelIsTurnedByItsDistanceFromLandscape() {
        assertEquals(listOf(3, 0, 1, 2), (0..3).map { quarterTurns(it, 1) })
    }

    @Test fun onlyAWideScreenHeldTheOtherWayRoundIsUpsideDown() {
        assertEquals(listOf(false, false, false, true), listOf(0 to tall, 1 to wide, 2 to tall, 3 to wide).map { (rotation, size) -> upsideDown(rotation, size.first, size.second) })
    }

    @Test fun aScreenTurnedOnItsSideIsStillTheSameSize() {
        assertTrue(sameShape(1080, 1920, 1920, 1080))
        assertTrue(sameShape(1920, 1080, 1920, 1080))
    }

    @Test fun aScreenOfAnotherSizeIsResized() {
        assertFalse(sameShape(1080, 1920, 1080, 1240))
        assertFalse(sameShape(1920, 1080, 1240, 1080))
        assertFalse(sameShape(1080, 1920, 1000, 1920))
        assertFalse(sameShape(1920, 1080, 1920, 1000))
    }

    /** The new pictures per second of each screen in a minute's recording, when the screens send theirs a few ms early or late. */
    private fun recorded(hz: Double, fps: Int, screens: Int, stillFrom: Int = screens, seed: Int = 1): List<Double> {
        val random = Random(seed)
        val period = 1e9 / hz
        val pictures = List(screens) { s ->
            if (s >= stillFrom) emptyList() else List((60 * hz).toInt()) { (1e9 + it * period + s * 800_000 + (random.nextDouble() - .5) * period / 3).toLong() }
        }
        val pace = Pace(1_000_000_000L / fps)
        val taken = IntArray(screens)
        val shown = IntArray(screens)
        var now = 1_000_000_000L
        while (now < 61_000_000_000L) {
            val waiting = pictures.mapIndexed { s, all -> all.drop(taken[s]).takeWhile { it <= now }.size }
            val wait = pace.wait(now, waiting.count { it > 0 }, screens)
            if (wait > 0) {
                val arrival = pictures.mapIndexedNotNull { s, all -> all.getOrNull(taken[s] + waiting[s]) }.minOrNull() ?: break
                now = minOf(now + wait, arrival)
                continue
            }
            waiting.forEachIndexed { s, n ->
                taken[s] += n
                if (n > 0) shown[s]++
            }
            pace.drawn(now)
        }
        return shown.map { it / 60.0 }
    }

    @Test fun everyPictureIsKeptWhenTheScreensAreAsFastAsTheRecording() {
        for ((hz, fps) in listOf(60.0 to 60, 59.95 to 60, 120.0 to 120)) for (screens in 1..2) for (seed in 1..5) {
            recorded(hz, fps, screens, seed = seed).forEach { assertEquals("$hz Hz, $fps fps, $screens screens", hz, it, .1) }
        }
    }

    @Test fun aStillScreenDoesNotHoldBackTheOther() {
        assertEquals(60.0, recorded(60.0, 60, 2, stillFrom = 1)[0], .1)
    }

    @Test fun aFasterScreenIsKeptToTheRateOfTheRecording() {
        for ((hz, fps) in listOf(60.0 to 30, 60.0 to 45, 120.0 to 30, 120.0 to 60)) for (screens in 1..2) {
            recorded(hz, fps, screens).forEach { assertEquals("$hz Hz, $fps fps, $screens screens", fps.toDouble(), it, .1) }
        }
    }
}
