package app.thor.capture.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.zip.CRC32

/** The record Thor Gallery reads to group captures: a PNG `iTXt` chunk, or a trailing MP4 `uuid` box. */
object CaptureTag {
    private const val KEY = "thor.capture"
    private const val END = 12
    private val uuid = UUID.fromString("131f3fd6-2318-473e-9483-e4e935d58c1c")

    data class Game(val id: String, val title: String)

    /** The app on one screen at the moment of capture, and the game it was running. */
    data class Shown(val pkg: String, val game: Game? = null)

    /** [fps]: the rate a recording was encoded for; its average is lower when the screen stood still. [rects]: where the two screens sit in the file, top screen first. */
    fun json(top: Shown?, bottom: Shown?, fps: Int? = null, rects: List<Box>? = null): String {
        fun app(s: Shown?) = s?.pkg?.takeIf(Access::isPackage)?.let(::text) ?: "null"
        fun game(s: Shown?) = s?.takeIf { Access.isPackage(it.pkg) }?.game
            ?.let { """{"id":${text(it.id)},"title":${text(it.title)}}""" } ?: "null"
        val rate = fps?.let { ""","fps":$it""" }.orEmpty()
        val places = rects?.joinToString(",", prefix = ""","rects":[""", postfix = "]") { "[${it.text()}]" }.orEmpty()
        return """{"v":1,"top":${app(top)},"bottom":${app(bottom)},"topGame":${game(top)},"bottomGame":${game(bottom)}$rate$places}"""
    }

    /** The record without apps, games or rate: only where two screens sit in the file. Null for one screen, which has nothing to say. */
    fun placesOnly(places: List<Box>): String? = places.takeIf { it.size == 2 }?.let { json(null, null, rects = it) }

    private fun text(s: String) = buildString {
        append('"')
        s.forEach { c -> if (c == '"' || c == '\\') append('\\').append(c) else if (c < ' ') append("\\u%04x".format(c.code)) else append(c) }
        append('"')
    }

    fun png(image: ByteArray, json: String): ByteArray {
        // keyword, uncompressed, empty language and translated keyword, text
        val data = KEY.toByteArray() + byteArrayOf(0, 0, 0, 0, 0) + json.toByteArray()
        val body = "iTXt".toByteArray() + data
        val out = ByteArrayOutputStream()
        out.write(image, 0, image.size - END)
        DataOutputStream(out).apply {
            writeInt(data.size)
            write(body)
            writeInt(CRC32().apply { update(body) }.value.toInt())
        }
        out.write(image, image.size - END, END)
        return out.toByteArray()
    }

    fun mp4Box(json: String): ByteArray {
        val payload = json.toByteArray()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(24 + payload.size)
            write("uuid".toByteArray())
            writeLong(uuid.mostSignificantBits)
            writeLong(uuid.leastSignificantBits)
            write(payload)
        }
        return out.toByteArray()
    }
}
