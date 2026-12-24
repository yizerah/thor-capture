package app.thor.capture

import app.thor.capture.core.Box
import app.thor.capture.core.CaptureTag
import app.thor.capture.core.CaptureTag.Game
import app.thor.capture.core.CaptureTag.Shown
import app.thor.capture.core.Rolling
import app.thor.capture.core.SaveFolder
import app.thor.capture.core.shrink
import app.thor.capture.core.sizes
import app.thor.capture.core.stack
import app.thor.capture.root.GameTool
import java.io.File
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
    @Test fun theJournalForgetsItsOldestLinesFirst() {
        val file = File.createTempFile("journal", ".txt")
        val log = Rolling(file, 100)
        (1..100).forEach { log.add("line $it") }
        val lines = log.text().lines().dropLast(1)
        assertEquals("line 100", lines.last())
        assertEquals((100 - lines.size + 1..100).map { "line $it" }, lines)
        assertTrue(lines.size in 11..40)
    }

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

    @Test fun twoScreensAreStackedAndCentred() {
        assertEquals(listOf(Box(0, 0, 1920, 1080), Box(340, 1080, 1580, 2160)), stack(listOf(1920 to 1080, 1240 to 1080)))
        assertEquals(listOf(Box(0, 0, 848, 480), Box(152, 480, 696, 960)), stack(listOf(848 to 480, 544 to 480)))
        assertEquals(listOf(Box(0, 0, 1240, 1080)), stack(listOf(1240 to 1080)))
    }

    @Test fun scaledScreensShareTheirEdge() {
        val half = stack(listOf(1920 to 1080, 1240 to 1080)).map { it.scaled(0.4, 0.4) }
        assertEquals(half[0].bottom, half[1].top)
        assertEquals(Box(0, 0, 768, 432), half[0])
    }

    @Test fun aBoxSurvivesTheRecordersReply() {
        assertEquals(Box(152, 480, 696, 960), Box.parse(Box(152, 480, 696, 960).text()))
        assertNull(Box.parse("1,2,3"))
        assertNull(Box.parse("1,2,x,4"))
    }

    @Test fun onlyTwoScreensSayWhereTheyAre() {
        val rects = stack(listOf(1920 to 1080, 1240 to 1080))
        val json = JSONObject(CaptureTag.json(Shown("app.one"), Shown("app.two"), 60, rects))
        assertEquals("[[0,0,1920,1080],[340,1080,1580,2160]]", json.getJSONArray("rects").toString())
        assertEquals(1, json.getInt("v"))
        assertFalse(JSONObject(CaptureTag.json(Shown("app.one"), null)).has("rects"))
    }

    @Test fun twoScreensArePlacedEvenWithoutTheirApps() {
        val json = JSONObject(CaptureTag.placesOnly(stack(listOf(1920 to 1080, 1280 to 960)))!!)
        assertEquals("[[0,0,1920,1080],[320,1080,1600,2040]]", json.getJSONArray("rects").toString())
        assertTrue(listOf("top", "bottom", "topGame", "bottomGame", "fps").all(json::isNull))
        assertNull(CaptureTag.placesOnly(stack(listOf(1920 to 1080))))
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

    @Test fun edenLaunchRecordNamesTheLatestTitle() {
        val json = """{"01001F5010DFA000":{"timestamp":1789717934,"launch_count":31},
            "01009BF0072D4000":{"timestamp":1797854993,"launch_count":3},"0100F2C0115B6000":{"timestamp":1789704844,"launch_count":21}}"""
        assertEquals("01009BF0072D4000", GameTool.latestTitle(json))
        assertEquals("0100AAAAAAAAA000", GameTool.latestTitle("""{"0100AAAAAAAAA000":1797854993,"01009BF0072D4000":5}"""))
        assertNull(GameTool.latestTitle("""{"not-a-title":{"timestamp":9}}"""))
    }

    @Test fun edenTitleNamesOneOpenFile() {
        val base = "/mnt/user/0/x/ROMs/switch/Captain Toad Treasure Tracker [BASE][01009BF0072D4000][v0] (v1.0.0).nsp"
        val update = "/mnt/user/0/x/ROMs/switch/update, dlc/Captain Toad Treasure Tracker [UPD][01009BF0072D4800][v327680] (v1.4.1).nsp"
        val other = "/mnt/user/0/x/ROMs/switch/Super Mario Odyssey [BASE][0100000000010000][v0] (v1.0.0).nsp"
        assertEquals(base, GameTool.pathOfTitle(listOf(other, update, base), "01009bf0072d4000"))
        assertNull(GameTool.pathOfTitle(listOf(other, update), "01009BF0072D4000"))
        assertNull(GameTool.pathOfTitle(listOf(base, base.replace("v0", "v1")), "01009BF0072D4000"))
        assertEquals("Captain Toad Treasure Tracker", GameTool.fileGame(base).title)
        val unknown = "/storage/x/Captain Toad Treasure Tracker [01009BF0072D4000].xyz"
        assertEquals(unknown, GameTool.pathOfTitle(listOf(other, unknown), "01009BF0072D4000"))
        assertEquals("Captain Toad Treasure Tracker", GameTool.fileGame(unknown).title)
        assertNull(GameTool.pathOfTitle(listOf("/storage/x/01009BF0072D4000/readme.txt"), "01009BF0072D4000"))
    }

    @Test fun steamLaunchNamesTheRunningGame() {
        val reaper = "/root/.local/share/Steam/steamrtarm64/reaper\u0000SteamLaunch\u0000AppId=1158850\u0000--\u0000proton"
        assertEquals("1158850", GameTool.steamAppId(reaper))
        assertNull(GameTool.steamAppId("steam\u0000-silent"))
        assertNull(GameTool.steamAppId("reaper\u0000SteamLaunch\u0000AppId=\u0000--"))
        assertEquals("steam-1158850", GameTool.idOf("STEAM_1158850"))
        assertEquals("The Great Ace Attorney Chronicles", GameTool.manifestName("\"AppState\"\n{\n\t\"appid\"\t\t\"1158850\"\n\t\"name\"\t\t\"The Great Ace Attorney Chronicles\"\n}"))
        assertNull(GameTool.manifestName("\"AppState\"\n{\n\t\"name\"\t\t\"\"\n}"))
    }

    @Test fun aHungLookupDoesNotHoldBackTheOthers() {
        val find = { pkg: String ->
            when (pkg) {
                "stuck" -> { Thread.sleep(60_000); null }
                "none" -> null
                else -> Game("id-$pkg", "Title $pkg")
            }
        }
        val begin = System.currentTimeMillis()
        val fields = GameTool.answer(listOf("a", "stuck", "none", "b"), 500, find)
        assertTrue(System.currentTimeMillis() - begin < 5_000)
        assertEquals(setOf("a", "id-a", "Title a", "b", "id-b", "Title b"), fields.toSet())
        assertEquals(6, fields.size)
    }

    @Test fun aFailedLookupSaysWhyInItsOwnFields() {
        assertEquals(listOf("a", "", "java.lang.IllegalStateException: not running"), GameTool.answer(listOf("a"), 500) { error("not\trunning") })
    }

    @Test fun theToolAnswersBeforeTheAppGivesUp() {
        assertTrue(GameTool.WAIT in 1..GameTool.DEADLINE - 1_000)
    }

    @Test fun onlySizesBelowTheScreensOwnAreOffered() {
        assertEquals(listOf(0, 720, 480), sizes(1080))
        assertEquals(listOf(0, 480, 360), sizes(720))
        assertEquals(listOf(0, 360), sizes(480))
    }

    @Test fun aSizeNeverEnlargesAScreen() {
        assertEquals(1f, shrink(0, listOf(1080)))
        assertEquals(720 / 1080f, shrink(720, listOf(1080)))
        assertEquals(1f, shrink(720, listOf(720)))
        assertEquals(1f, shrink(720, listOf(480)))
        assertEquals(1f, shrink(480, listOf(480, 480)))
    }

    @Test fun theLargerScreenGetsTheChosenSize() {
        assertEquals(720 / 1080f, shrink(720, listOf(1080, 960)))
        assertEquals(720 / 1080f, shrink(720, listOf(960, 1080)))
    }

    @Test fun fastRatesNeedA120HzTopScreen() {
        assertEquals(120, frameRate(120, Target.TOP, 120f))
        assertEquals(60, frameRate(120, Target.TOP, 60f))
        assertEquals(60, frameRate(120, Target.BOTTOM, 120f))
        assertEquals(30, frameRate(30, Target.BOTH, 60f))
    }

    @Test fun onlyALossOfMoreThanATenthIsTold() {
        assertEquals(listOf(null, null, null, 11, 28, 100), listOf(0 to 0, 150 to 0, 270 to 30, 267 to 33, 160 to 63, 0 to 2).map { (saved, missed) -> loss(saved, missed) })
        assertEquals("ten hours at 120 fps", 25, loss(3_240_000, 1_080_000))
    }

    @Test fun anUnrestoredSettingIsNotOverwritten() {
        assertEquals("0", toRemember("", "0"))
        assertEquals("60.0", toRemember("", "60.0"))
        assertEquals("Infinity", toRemember("", "Infinity"))
        assertEquals("null", toRemember("", "null"))
        assertEquals(null, toRemember("", null))
        assertEquals(null, toRemember("", ""))
        assertEquals(null, toRemember("", "1; reboot"))
        assertEquals("60.0", toRemember("60.0", "120"))
        assertEquals("null", toRemember("null", "120"))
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
