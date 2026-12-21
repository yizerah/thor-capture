package app.thor.capture

import app.thor.capture.root.landscapeRotation
import app.thor.capture.root.quarterTurns
import app.thor.capture.root.sameShape
import app.thor.capture.root.upsideDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
