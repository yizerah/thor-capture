package app.thor.capture

import app.thor.capture.root.Missed
import app.thor.capture.root.Pace
import app.thor.capture.root.landscapeRotation
import app.thor.capture.root.leading
import app.thor.capture.root.pictureTime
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

    @Test fun aPictureHasTheTimeItWasOnTheScreen() {
        val ms = 1_000_000L
        assertEquals(5_000 * ms, pictureTime(5_000 * ms, 5_018 * ms, 4_983 * ms))
        assertEquals("a bit ahead", 5_020 * ms, pictureTime(5_020 * ms, 5_018 * ms, 4_983 * ms))
        assertEquals("none", 5_018 * ms, pictureTime(0, 5_018 * ms, 4_983 * ms))
        assertEquals("another clock", 5_018 * ms, pictureTime(9_000 * ms, 5_018 * ms, 4_983 * ms))
        assertEquals("the same twice", 5_001 * ms, pictureTime(5_000 * ms, 5_018 * ms, 5_000 * ms))
        assertEquals("backwards", 5_001 * ms, pictureTime(4_990 * ms, 5_018 * ms, 5_000 * ms))
    }

    /** The times in the file of the new pictures of each screen, if it sends one at [every] so many refreshes (0: never), a little early or late, the second screen [behind] the first. */
    private fun recorded(hz: Double, fps: Int, vararg every: Int, seed: Int = 1, behind: Long = 800_000): List<List<Long>> {
        val random = Random(seed)
        val period = 1e9 / hz
        val pictures = every.mapIndexed { s, step ->
            if (step == 0) emptyList() else (0 until (SECONDS * hz).toInt() step step).map {
                (1e9 + it * period + s * behind + (random.nextDouble() - .5) * period / 10).toLong()
            }
        }
        val pace = Pace(1_000_000_000L / fps, every.size)
        val taken = IntArray(every.size)
        val drawn = List(every.size) { mutableListOf<Long>() }
        var now = 1_000_000_000L
        var shown = 0L
        var before = emptyList<Int>()
        while (true) {
            val arrived = pictures.mapIndexed { s, all -> (taken[s] until all.size).firstOrNull { all[it] > now } ?: all.size }
            val wait = pace.wait(now, arrived.indices.any { arrived[it] > taken[it] })
            if (wait > 0) {
                val next = pictures.mapIndexedNotNull { s, all -> all.getOrNull(arrived[s]) }.minOrNull() ?: return drawn
                now = minOf(now + wait, next)
                continue
            }
            val fresh = every.indices.filter { arrived[it] > taken[it] }
            fresh.forEach { taken[it] = arrived[it] }
            shown = pictureTime(leading(fresh, before).let { pictures[it][taken[it] - 1] }, now, shown)
            before = fresh
            fresh.forEach { drawn[it] += shown }
            pace.drawn(now)
        }
    }

    private fun List<Long>.perSecond() = size / SECONDS.toDouble()

    private fun List<Long>.gaps() = zipWithNext { a, b -> (b - a) / 1e6 }

    @Test fun everyPictureIsKeptWhenTheScreensAreAsFastAsTheRecording() {
        for ((hz, fps) in listOf(60.0 to 60, 59.95 to 60, 120.0 to 120)) for (every in listOf(intArrayOf(1), intArrayOf(1, 1), intArrayOf(1, 0))) for (seed in 1..5) {
            assertEquals("$hz Hz, $fps fps, ${every.toList()}", hz, recorded(hz, fps, *every, seed = seed)[0].perSecond(), .15)
        }
    }

    @Test fun aFasterScreenIsKeptToTheRateOfTheRecording() {
        for ((hz, fps) in listOf(60.0 to 30, 60.0 to 45, 120.0 to 30, 120.0 to 60)) for (every in listOf(intArrayOf(1), intArrayOf(1, 1))) {
            recorded(hz, fps, *every).forEach { assertEquals("$hz Hz, $fps fps, ${every.toList()}", fps.toDouble(), it.perSecond(), .15) }
        }
    }

    /** Saved and missed pictures per second when a screen shows [shown] a second and each drawing keeps the recorder busy for [busy] ms. */
    private fun missed(shown: Double, fps: Int, busy: Double): Pair<Double, Double> {
        val frame = 1_000_000_000L / fps
        val pace = Pace(frame, 1)
        val missed = Missed(frame)
        var next = 1_000_000_000L
        var free = 0L
        var saved = 0
        var lost = 0
        while (next < (SECONDS + 1) * 1_000_000_000L) {
            // only one picture can wait for a recorder that is busy: those after it are never sent
            val came = next
            val now = maxOf(came, free).let { it + maxOf(pace.wait(it, true), 0) }
            missed.drawn(now, came, pace.late(free, came))
            pace.drawn(now)
            free = now + (busy * 1e6).toLong()
            saved++
            lost += missed.take()
            while (next <= now) next += (1e9 / shown).toLong()
        }
        return saved / SECONDS.toDouble() to lost / SECONDS.toDouble()
    }

    @Test fun aRecorderThatKeepsUpMissesNothing() {
        for (shown in listOf(24.0, 30.0, 45.0, 60.0, 90.0, 120.0)) for (fps in listOf(30, 60)) for (busy in listOf(1.0, 12.0)) {
            assertEquals("$shown shown, $fps fps, busy $busy", 0.0, missed(shown, fps, busy).second, .2)
        }
    }

    @Test fun picturesShownWhileTheRecorderIsBusyAreMissed() {
        for ((shown, fps, busy) in listOf(Triple(60.0, 60, 25.0), Triple(60.0, 60, 40.0), Triple(45.0, 60, 30.0), Triple(30.0, 60, 45.0), Triple(60.0, 30, 45.0))) {
            val (saved, lost) = missed(shown, fps, busy)
            val real = 1 - saved / minOf(shown, fps.toDouble())
            assertEquals("$shown shown, $fps fps, busy $busy, saved $saved", real, lost / (saved + lost), .08)
        }
    }

    @Test fun oneScreenIsDrawnAtOnceAndTwoAreGathered() {
        assertEquals(0L, Pace(16_000_000, 1).wait(1_000_000_000, true))
        assertEquals(4_000_000L, Pace(16_000_000, 2).wait(1_000_000_000, true))
    }

    @Test fun aSlowerScreenDoesNotShakeTheOther() {
        for ((hz, fps) in listOf(60.0 to 60, 120.0 to 120)) for (behind in listOf(800_000L, 3_000_000L, 5_000_000L)) {
            for ((faster, every) in listOf(intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(9, 1)).map { it.indexOf(1) to it }) {
                val gaps = recorded(hz, fps, *every, behind = behind)[faster].gaps().drop(2)
                assertEquals("$hz Hz, $behind ns, ${every.toList()}, shortest", 1000 / hz, gaps.min(), 200 / hz)
                assertEquals("$hz Hz, $behind ns, ${every.toList()}, longest", 1000 / hz, gaps.max(), 200 / hz)
            }
        }
    }
}

private const val SECONDS = 30
