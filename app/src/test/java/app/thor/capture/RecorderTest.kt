package app.thor.capture

import app.thor.capture.root.Missed
import app.thor.capture.root.Pace
import app.thor.capture.root.landscapeRotation
import app.thor.capture.root.leading
import app.thor.capture.root.loudest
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
            pace.drawn(now, now)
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
    private fun missed(shown: Double, fps: Int, busy: Double, seconds: Int = SECONDS): Pair<Double, Double> {
        val frame = 1_000_000_000L / fps
        val pace = Pace(frame, 1)
        val missed = Missed(frame)
        val counts = mutableListOf<Pair<Int, Int>>()
        var next = 1_000_000_000L
        var told = next
        var free = 0L
        while (next < (seconds + 1) * 1_000_000_000L) {
            if (next - told > 5_000_000_000L) {
                told = next
                counts += missed.take()
            }
            // only one picture can wait for a recorder that is busy: those after it are never sent
            val came = next
            val now = maxOf(came, free).let { it + maxOf(pace.wait(it, true), 0) }
            missed.drawn(now, came, pace.late(came))
            free = now + (busy * 1e6).toLong()
            pace.drawn(now, free)
            while (next <= now) next += (1e9 / shown).toLong()
        }
        counts += missed.take()
        return counts.sumOf { it.first } / seconds.toDouble() to counts.sumOf { it.second } / seconds.toDouble()
    }

    @Test fun aScreenThatWasStillMissesNothing() {
        val ms = 1_000_000L
        val pace = Pace(16 * ms, 2)
        var missed = Missed(16 * ms)
        fun drawn(now: Long, came: Long) {
            missed.drawn(now, came, pace.late(came))
            pace.drawn(now, now + 10 * ms)
        }
        // its first picture comes while the other screen is being drawn
        val start = 3_600_000 * ms
        pace.drawn(start, start + 10 * ms)
        drawn(start + 10 * ms, start + 5 * ms)
        assertEquals(1 to 0, missed.take())
        for (k in 2L..21L) drawn(start + 16 * k * ms, start + 16 * k * ms)
        // and so does the one after a long pause
        val again = start + 15_000 * ms
        pace.drawn(again, again + 10 * ms)
        drawn(again + 10 * ms, again + 5 * ms)
        assertEquals(21 to 0, missed.take())
        // or the first of many after a time with few
        missed = Missed(16 * ms)
        for (k in 1L..3L) drawn(again + 8_000 * k * ms, again + 8_000 * k * ms)
        assertEquals(3 to 0, missed.take())
        val moving = again + 32_000 * ms
        pace.drawn(moving, moving + 10 * ms)
        drawn(moving + 10 * ms, moving + 5 * ms)
        for (k in 2L..100L) drawn(moving + 16 * k * ms, moving + 16 * k * ms)
        assertEquals(100 to 0, missed.take())
    }

    @Test fun aShortRecordingTellsItsLossToo() {
        val (saved, lost) = missed(30.0, 120, 45.0, 4)
        assertEquals(1 - saved / 30, lost / (saved + lost), .05)
    }

    @Test fun aScreenDrawnInBetweenHidesNoLoss() {
        val ms = 1_000_000L
        val pace = Pace(16 * ms, 2)
        val missed = Missed(16 * ms)
        val counts = mutableListOf<Pair<Int, Int>>()
        var free = 0L
        repeat(90) { round ->
            // of ten pictures the last three come while the other screen takes long
            for (k in 0..6) {
                val came = 1_000 * ms + (round * 10L + k) * 32 * ms
                val now = maxOf(came, free)
                missed.drawn(now, came, pace.late(came))
                pace.drawn(now, now + 5 * ms)
                free = now + 5 * ms + longArrayOf(33, 33, 33, 33, 33, 100, 5)[k] * ms
                pace.drawn(now + 5 * ms, free)
            }
            if (round % 15 == 14) counts += missed.take()
        }
        assertEquals(90 * 7, counts.sumOf { it.first })
        assertEquals(90 * 3.0, counts.sumOf { it.second }.toDouble(), 40.0)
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
        val pace = Pace(16_000_000, 2)
        pace.drawn(1_000_000_000, 1_010_000_000)
        assertEquals(0L, pace.wait(1_020_000_000, true))
        pace.drawn(1_020_000_000, 1_022_000_000)
        assertEquals(4_000_000L, pace.wait(1_040_000_000, true))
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

    @Test fun silenceIsToldFromSound() {
        assertEquals(0, loudest(ShortArray(4), 4, 0))
        assertEquals(32768, loudest(shortArrayOf(5, -32768, 9), 3, 0))
        assertEquals(5, loudest(shortArrayOf(5, -32768, 9), 1, 3))
        assertEquals(7, loudest(shortArrayOf(5), -3, 7))
    }
}

private const val SECONDS = 30
