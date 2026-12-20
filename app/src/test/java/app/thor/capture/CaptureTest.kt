package app.thor.capture

import app.thor.capture.core.CaptureTag
import app.thor.capture.core.CaptureTag.Game
import app.thor.capture.core.CaptureTag.Shown
import app.thor.capture.core.SaveFolder
import app.thor.capture.root.GameTool
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTest {
    @Test fun recordNamesAppsAndGames() {
        val json = JSONObject(CaptureTag.json(Shown("org.dolphinemu.dolphinemu", Game("luigi-s-mansion", "Luigi's \"Mansion\"\n")), null))
        assertEquals("org.dolphinemu.dolphinemu", json.getString("top"))
        assertTrue(json.isNull("bottom"))
        assertEquals("Luigi's \"Mansion\"\n", json.getJSONObject("topGame").getString("title"))
        assertTrue(json.isNull("bottomGame"))
    }

    @Test fun recordDropsAnUnsafePackage() {
        assertTrue(JSONObject(CaptureTag.json(Shown("a\";rm", Game("x", "x")), null)).isNull("top"))
        assertTrue(JSONObject(CaptureTag.json(Shown("a\";rm", Game("x", "x")), null)).isNull("topGame"))
    }

    @Test fun onlyARecordingSaysItsFrameRate() {
        assertEquals(60, JSONObject(CaptureTag.json(Shown("app.one"), null, 60)).getInt("fps"))
        assertFalse(JSONObject(CaptureTag.json(Shown("app.one"), null)).has("fps"))
    }

    @Test fun pngChunkSitsBeforeTheEnd() {
        val end = byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte())
        val png = CaptureTag.png(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8) + end, "{}")
        assertArrayEquals(end, png.copyOfRange(png.size - end.size, png.size))
        val length = ByteBuffer.wrap(png, 8, 4).int
        assertEquals("iTXt", String(png, 12, 4))
        val crc = CRC32().apply { update(png, 12, 4 + length) }.value.toInt()
        assertEquals(crc, ByteBuffer.wrap(png, 16 + length, 4).int)
    }

    @Test fun mp4BoxDeclaresItsSize() {
        val box = CaptureTag.mp4Box("{}")
        assertEquals(box.size, ByteBuffer.wrap(box).int)
        assertEquals("uuid", String(box, 4, 4))
        assertEquals("{}", String(box, 24, box.size - 24))
    }

    @Test fun gameIdsMatchTheOnesAlreadyInTheGallery() {
        assertEquals("mario-kart-8-deluxe-v2-1-0", GameTool.idOf("Mario Kart 8 Deluxe [V2.1.0]"))
        assertEquals("game", GameTool.idOf("!!!"))
        assertNotEquals(GameTool.idOf("젤다의 전설 (Korea)"), GameTool.idOf("마리오 카트 (Korea)"))
        assertTrue(GameTool.idOf("젤다의 전설 (Korea)").startsWith("korea-"))
        assertTrue(GameTool.idOf("가".repeat(80) + "a".repeat(80)).length <= 64)
    }

    @Test fun fileNamesBecomeReadableTitles() {
        assertEquals("50 Classic Games 3D", GameTool.fileGame("/storage/x/n3ds/50 Classic Games 3D (USA) (En,Fr,Es).zcci").title)
        assertEquals("마리오 카트 7", GameTool.fileGame("/storage/x/n3ds/마리오 카트 7 (한글).zcci").title)
        assertEquals("Mario Odyssey", GameTool.fileGame("/sdcard/ROMs/switch/Mario Odyssey [0100000000010000].nsz").title)
        assertEquals("Mario Kart - Double Dash!!", GameTool.tidy("Mario Kart - Double Dash!! (USA).nkit"))
    }

    @Test fun peanutsRecordCountsOnlyWhileRunning() {
        val record = "title=0100d9f01d474000\nname=Rhythm Heaven Groove\nstate=running\npid=9376\n"
        assertEquals("Rhythm Heaven Groove", GameTool.peanutsGame(record, listOf(9376))?.title)
        assertNull(GameTool.peanutsGame(record, listOf(1)))
        assertNull(GameTool.peanutsGame(record.replace("running", "exited"), listOf(9376)))
    }

    @Test fun fastRatesNeedA120HzTopScreen() {
        assertEquals(120, frameRate(120, Target.TOP, 120f))
        assertEquals(60, frameRate(120, Target.TOP, 60f))
        assertEquals(60, frameRate(120, Target.BOTTOM, 120f))
        assertEquals(30, frameRate(30, Target.BOTH, 60f))
    }

    @Test fun saveFoldersStayWhereMediaStoreTakesThem() {
        assertTrue(SaveFolder.SHOT.accepts(SaveFolder.SHOT.default))
        assertTrue(SaveFolder.RECORD.accepts(SaveFolder.RECORD.default))
        assertTrue(SaveFolder.RECORD.accepts("6533-3934:Movies/thor"))
        assertFalse(SaveFolder.SHOT.accepts("primary:Movies"))
        assertFalse(SaveFolder.RECORD.accepts("primary:Download"))
        assertFalse(SaveFolder.RECORD.accepts("primary:"))
        assertFalse(SaveFolder.RECORD.accepts("home"))
        assertEquals("external_primary", SaveFolder.volume("primary:Movies"))
        assertEquals("abcd-12ef", SaveFolder.volume("ABCD-12EF:Movies"))
        assertEquals("SD · Movies/thor", SaveFolder.label("6533-3934:Movies/thor"))
    }

    @Test fun savedCombosRoundTrip() {
        val combo = Combo(setOf(Button.HOME, Button.L1, Button.R1), Press.TRIPLE)
        assertEquals(combo, Combos.decode(Combos.encode(combo)))
        assertEquals(Combo(setOf(Button.HOME, Button.R1)), Combos.decode("HOME,R1"))
        assertEquals(Combo(setOf(Button.R3), Press.LONG), Combos.decode("R3:LONG"))
        assertNull(Combos.decode("R3"))
        assertNull(Combos.decode(""))
        assertNull(Combos.decode("HOME,NOPE"))
    }
}
