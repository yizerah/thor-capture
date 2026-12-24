package app.thor.capture.root

import android.database.sqlite.SQLiteDatabase
import android.system.Os
import android.system.OsConstants
import app.thor.capture.core.CaptureTag.Game
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.text.Normalizer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32
import kotlin.concurrent.thread

/** Run as root with app_process: prints which game each of the given packages is running. */
object GameTool {
    private const val PEANUTS = "dev.nxnative.android.peanuts"
    private const val GAMENATIVE = "app.gamenative"
    private const val DROIDDECK = "com.droiddeck.launcher"
    private const val EMULATION_THREAD = "NativeEmulation"
    /** How long, in ms, the app waits for the tag of a screenshot or recording. */
    const val DEADLINE = 4_000L

    /** How long, in ms, the tool waits for its lookups. Part of [DEADLINE] is left for the app to read its apps and start the tool; a lookup still running by then is left out. */
    const val WAIT = DEADLINE - 2_000L
    private const val MB = 1L shl 20

    /** Holds copies of other apps' files for this run; [main] deletes it. */
    private val scratch = File("/data/local/tmp/gametool-${UUID.randomUUID()}")

    private val titleId = Regex("[0-9A-Fa-f]{16}")

    private val extension = Regex(
        "\\.(rvz|iso|gcm|gcz|wbfs|wia|ciso|3ds|cci|zcci|cia|cxi|app|nsp|nsz|xci|nca|chd|cso|pbp|cue|bin|img|m3u|nds|dsi|" +
            "z64|n64|v64|sfc|smc|gba|gbc|gb|nes|fds|md|gen|smd|sms|gg|pce|ws|wsc|ngp|zip|7z|wua|wux|rpx|elf|vpk|cdi|gdi)$",
        RegexOption.IGNORE_CASE,
    )

    private val recents by lazy {
        val process = ProcessBuilder("dumpsys", "activity", "recents").redirectErrorStream(true).start()
        try {
            process.inputStream.bufferedReader().readText()
        } finally {
            process.destroy()
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        println("OK\t" + answer(args.toList(), WAIT, ::gameOf).joinToString("\t"))
        System.out.flush()
        // a lookup still running is cut off here, so it cannot clean up after itself
        scratch.deleteRecursively()
        Runtime.getRuntime().halt(0)
    }

    /** `pkg, id, title` of each game found within [waitMs], or `pkg, (empty), why not`. A package whose lookup hangs on a /proc read is left out. */
    fun answer(pkgs: List<String>, waitMs: Long, find: (String) -> Game?): List<String> {
        val fields = CopyOnWriteArrayList<String>()
        val workers = pkgs.map { pkg ->
            thread(isDaemon = true) {
                runCatching { find(pkg)?.let { fields.addAll(listOf(pkg, it.id, it.title)) } }
                    .onFailure { fields.addAll(listOf(pkg, "", clean(it.toString()))) }
            }
        }
        val end = System.currentTimeMillis() + waitMs
        workers.forEach { it.join(maxOf(1, end - System.currentTimeMillis())) }
        return fields.toList()
    }

    fun idOf(s: String): String {
        val name = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase()
        val slug = name.replace(Regex("[^a-z0-9]+"), "-").trim('-')
        if (!name.codePoints().anyMatch { it > 127 && Character.isLetterOrDigit(it) }) {
            return slug.take(64).ifEmpty { "game" }
        }
        val bytes = name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(bytes, 0, bytes.size) }.value.toString(16).padStart(8, '0')
        return slug.take(55).trimEnd('-').ifEmpty { "game" } + "-" + crc
    }

    fun tidy(name: String): String {
        val group = Regex("\\[[^\\[\\]]*\\]|\\([^()]*\\)")
        var text = name
        do {
            val before = text
            text = text.replace(group, "")
        } while (text != before)
        text = text.replace(Regex("\\.nkit", RegexOption.IGNORE_CASE), "")
        for (tail in listOf("v\\d+(\\.\\d+)*", "(incl|dlc|update|supernsp|decrypted)")) {
            // Not \b: an underscore separates words in file names.
            val word = Regex("(?<![\\p{L}\\p{N}])$tail(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            word.find(text)?.let { text = text.substring(0, it.range.first) }
        }
        text = text.replace('_', ' ').replace(Regex("[\\s\\p{Z}]+"), " ").trim(' ', '-', '.')
        if (' ' !in text && text.count { it == '-' } >= 2) {
            text = text.split('-').filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        }
        return text.ifEmpty { name }
    }

    fun fileGame(path: String): Game {
        val base = path.substringAfterLast('/').replace(Regex("\\.[A-Za-z0-9]{1,5}$"), "").trim()
        return Game(idOf(base), clean(tidy(base)))
    }

    fun peanutsGame(record: String, gamePids: List<Int>): Game? {
        val values = record.lineSequence().filter { '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        val title = values["title"] ?: return null
        val pid = values["pid"]?.toIntOrNull() ?: return null
        if (!title.matches(titleId) || values["state"] != "running" || pid !in gamePids) return null
        return Game(idOf(title), clean(values["name"].orEmpty().ifEmpty { title }))
    }

    /** The title Eden launched last, from its `launched.json`: the title ID with the latest timestamp (an object's `timestamp`, or a bare number). */
    fun latestTitle(json: String): String? {
        val root = JSONObject(json)
        return root.keys().asSequence().filter { it.matches(titleId) }
            .maxByOrNull { root.optJSONObject(it)?.optLong("timestamp") ?: root.optLong(it) }
    }

    /** The only open file whose name holds [title]'s ID. */
    fun pathOfTitle(paths: List<String>, title: String): String? =
        paths.singleOrNull { it.substringAfterLast('/').contains(title, ignoreCase = true) }

    fun steamAppId(cmdline: String): String? =
        Regex("SteamLaunch AppId=(\\d+)").find(cmdline.replace('\u0000', ' '))?.groupValues?.get(1)

    fun manifestName(acf: String): String? =
        Regex("\"name\"\\s+\"([^\"]*)\"").find(acf)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    private fun clean(title: String): String =
        title.replace(Regex("[\\p{Cc}\\p{Zl}\\p{Zp}]"), " ").trim()
            .take(120).dropLastWhile { it.isHighSurrogate() }.trim()
            .ifEmpty { "Game" }

    private fun gameOf(pkg: String): Game {
        val uid = Os.stat("/data/data/$pkg").st_uid
        val pids = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }
            .filter { runCatching { Os.stat("/proc/$it").st_uid == uid }.getOrDefault(false) }
        check(pids.isNotEmpty()) { "not running" }
        return when {
            pkg.startsWith("com.retroarch") -> retroArch(pids)
            pkg == GAMENATIVE -> gameNative(pids)
            pkg == DROIDDECK -> droidDeck(pids)
            pkg == PEANUTS -> peanuts(pids)
            else -> emulator(pkg, pids)
        } ?: error("${pids.size} processes, ${openPaths(pids).count(extension::containsMatchIn)} open game files")
    }

    private fun cmdline(pid: Int): String = runCatching { File("/proc/$pid/cmdline").readText() }.getOrDefault("")

    private fun <T : Any> fromMaps(pids: List<Int>, pick: (String) -> T?): T? = pids.firstNotNullOfOrNull { pid ->
        runCatching { File("/proc/$pid/maps").useLines { it.firstNotNullOfOrNull(pick) } }.getOrNull()
    }

    /**
     * Copies a file that another app can write. The checks are made on the open descriptor so the file cannot be
     * swapped in between, and O_NONBLOCK keeps a FIFO from hanging the open.
     */
    private fun transfer(path: String, limit: Long, out: OutputStream) {
        val flags = OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW
        val fd = Os.open(path, flags, 0)
        try {
            val stat = Os.fstat(fd)
            require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size <= limit)
            val input = FileInputStream(fd)
            val buffer = ByteArray(65536)
            var left = stat.st_size
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) break
                out.write(buffer, 0, n)
                left -= n
            }
        } finally {
            Os.close(fd)
        }
    }

    private fun read(path: String, limit: Long): String? = runCatching {
        ByteArrayOutputStream().also { transfer(path, limit, it) }.toString("UTF-8")
    }.getOrNull()

    private fun retroArch(pids: List<Int>): Game? {
        val core = fromMaps(pids) { line ->
            line.takeIf { it.endsWith("_libretro_android.so") }?.substringAfterLast('/')
        } ?: return null
        val history = listOf("RetroArch", "Android/data/com.retroarch.aarch64/files", "Android/data/com.retroarch/files")
            .map { File("/storage/emulated/0/$it/playlists/builtin/content_history.lpl") }
            .filter { it.isFile }
            .maxByOrNull { it.lastModified() } ?: return null
        val items = JSONObject(read(history.path, 2 * MB) ?: return null).getJSONArray("items")
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val path = item.optString("path")
            if (path.isNotEmpty() && item.optString("core_path").endsWith(core)) return fileGame(path)
        }
        return null
    }

    private fun gameNative(pids: List<Int>): Game? {
        val wine = pids.any { pid ->
            cmdline(pid).let { it.contains(".exe", ignoreCase = true) || it.contains("wine") }
        }
        if (!wine) return null
        val target = Os.readlink("/data/data/$GAMENATIVE/files/imagefs_shared/home/xuser")
        val id = Regex("xuser-([^/]+)/?$").find(target)?.groupValues?.get(1) ?: return null
        val title = runCatching { gameNativeTitle(id) }.getOrNull()
        return Game(idOf(id), clean(if (title.isNullOrBlank()) id else title))
    }

    private fun gameNativeTitle(id: String): String? {
        val match = Regex("(STEAM|GOG)_(\\d+)").matchEntire(id) ?: return null
        val (store, number) = match.destructured
        val query = if (store == "STEAM") {
            "SELECT name FROM steam_app WHERE id = ?"
        } else {
            "SELECT title FROM gog_games WHERE id = ?"
        }
        val live = "/data/data/$GAMENATIVE/databases/pluvia.db"
        Os.mkdir(scratch.path, 0b111_000_000)
        val copy = File(scratch, "pluvia.db")
        for (suffix in listOf("", "-wal")) {
            if (suffix.isNotEmpty() && !File(live + suffix).exists()) continue
            FileOutputStream(copy.path + suffix).use { transfer(live + suffix, 256 * MB - 1, it) }
        }
        // Writable so that SQLite can recover the copied WAL.
        return SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery(query, arrayOf(number)).use { if (it.moveToFirst()) it.getString(0) else null }
        }
    }

    private fun droidDeck(pids: List<Int>): Game? {
        val launches = pids.mapNotNull { pid -> steamAppId(cmdline(pid))?.let { pid to it } }
        val id = launches.map { it.second }.distinct().singleOrNull() ?: return null
        val libraries = launches.filter { it.second == id }.mapNotNull { (pid, _) ->
            runCatching { File(Os.readlink("/proc/$pid/cwd")).parentFile?.parentFile?.path }.getOrNull()
        } + "/data/data/$DROIDDECK/files/linuxfs/root/.local/share/Steam/steamapps"
        val title = libraries.firstNotNullOfOrNull { read("$it/appmanifest_$id.acf", MB)?.let(::manifestName) }
        return Game(idOf("STEAM_$id"), clean(title ?: "STEAM_$id"))
    }

    private fun peanuts(pids: List<Int>): Game? {
        val games = pids.filter { cmdline(it).substringBefore('\u0000') == "$PEANUTS:game" }
        if (games.isEmpty()) return null
        val record = read("/data/data/$PEANUTS/files/last-exit.txt", 64000) ?: return null
        return peanutsGame(record, games)
    }

    private fun emulator(pkg: String, pids: List<Int>): Game? {
        val paths = openPaths(pids)
        val open = paths.filter { extension.containsMatchIn(it) }.map { fileGame(it) }.distinctBy { it.id }
        val name = runCatching { cocoonName(pkg, pids) }.getOrNull()
        val chosen = runCatching { launchedGame(pkg, pids, paths) }.getOrNull()
            ?: open.singleOrNull()
            ?: runCatching { recentGame(pkg) }.getOrNull()
                ?.takeIf { recent -> open.isEmpty() || open.any { it.id == recent.id } }
            ?: name?.let { n ->
                open.map { it to sharedWords(n, it.title) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
            }
            ?: return name?.takeIf { open.isEmpty() }?.let { Game(idOf(it), clean(it)) }
        return if (name != null && sharedWords(name, chosen.title) > 0) Game(chosen.id, clean(name)) else chosen
    }

    /** The game [pkg] launched last, if a game is running now and its file is among the open [paths]. */
    private fun launchedGame(pkg: String, pids: List<Int>, paths: List<String>): Game? {
        val json = read("/storage/emulated/0/Android/data/$pkg/files/cache/launched.json", MB) ?: return null
        if (!emulating(pids)) return null
        return latestTitle(json)?.let { pathOfTitle(paths, it) }?.let { fileGame(it) }
    }

    /** Eden keeps its process, open files and launch record after a game ends; only a running game has this thread. */
    private fun emulating(pids: List<Int>): Boolean = pids.any { pid ->
        File("/proc/$pid/task").list().orEmpty().any { tid ->
            runCatching { File("/proc/$pid/task/$tid/comm").readText().trim() }.getOrNull() == EMULATION_THREAD
        }
    }

    private fun openPaths(pids: List<Int>): List<String> {
        val storage = listOf("/storage/", "/sdcard/", "/data/media/", "/mnt/")
        return pids.flatMap { pid ->
            File("/proc/$pid/fd").list().orEmpty().mapNotNull { fd ->
                runCatching { Os.readlink("/proc/$pid/fd/$fd") }.getOrNull()
            }
        }.filter { path ->
            storage.any { path.startsWith(it) } && "/Android/data/" !in path && "/Android/obb/" !in path
        }.distinct()
    }

    private fun recentGame(pkg: String): Game? {
        val data = Regex("\\bdat=(.*?)(?= (?:typ|flg|pkg|cmp|bnds|clip)=| \\(has extras\\)|\\}|$)")
        return recents.lineSequence().filter { "cmp=$pkg/" in it }.firstNotNullOfOrNull { line ->
            data.find(line)?.let { match ->
                runCatching {
                    // URLDecoder is for forms: without this it would turn a literal + into a space.
                    URLDecoder.decode(match.groupValues[1].replace("+", "%2B"), "UTF-8")
                }.getOrNull()
            }?.substringBefore('?')?.takeIf { extension.containsMatchIn(it) }
        }?.let { fileGame(it) }
    }

    /** The name Cocoon recorded for [pkg], only if it was recorded for the session running now. */
    private fun cocoonName(pkg: String, pids: List<Int>): String? {
        val xml = read("/data/data/rip.moth.cocoonshell/shared_prefs/emulator_bindings.xml", MB) ?: return null
        val json = xml.substringAfter("<string name=\"bindings_json\">", "").substringBefore("</string>")
        val binding = JSONObject(unescapeXml(json)).optJSONObject(pkg) ?: return null
        val sinceBoot = pids.mapNotNull { pid ->
            runCatching {
                File("/proc/$pid/stat").readText().substringAfterLast(')').trim().split(' ')[19].toLong() * 10
            }.getOrNull()
        }.minOrNull() ?: return null
        val uptime = (File("/proc/uptime").readText().substringBefore(' ').toDouble() * 1000).toLong()
        val started = System.currentTimeMillis() - uptime + sinceBoot
        val bound = binding.optLong("boundAtMs")
        if (binding.optLong("lastFinalizedAtMs") >= bound || bound < started - 60_000) return null
        return binding.optString("gameName").takeIf { it.isNotBlank() }
    }

    private fun unescapeXml(text: String): String =
        Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);").replace(text) {
            when (val entity = it.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> String(
                    Character.toChars(
                        if (entity[1] == 'x') entity.drop(2).toInt(16) else entity.drop(1).toInt(),
                    ),
                )
            }
        }

    private fun sharedWords(a: String, b: String): Int {
        fun words(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()
        return words(a).intersect(words(b)).size
    }
}
