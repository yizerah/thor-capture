package app.thor.capture.core

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A text file that forgets its oldest part: past [limit] bytes it becomes the older half, in place of the one before. */
class Rolling(private val file: File, private val limit: Long) {
    private val older = File("${file.path}.old")

    @Synchronized
    fun add(line: String) {
        if (file.length() > limit) {
            older.delete()
            file.renameTo(older)
        }
        file.appendText("$line\n")
    }

    @Synchronized
    fun text() = listOf(older, file).filter(File::exists).joinToString("") { it.readText() }
}

/** What the app did and what went wrong, kept inside the app and out of Android's backup. */
object Journal {
    private const val HALF = 256L shl 10
    private val time = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    private var kept: Rolling? = null

    @Synchronized
    fun init(ctx: Context) {
        if (kept != null) return
        kept = Rolling(File(ctx.applicationContext.noBackupFilesDir, "journal.txt"), HALF)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            note("crash in ${thread.name}", error)
            before?.uncaughtException(thread, error)
        }
    }

    fun note(text: String, error: Throwable? = null) {
        runCatching {
            val trace = error?.let { "\n" + it.stackTraceToString().trimEnd() }.orEmpty()
            kept?.add("${LocalDateTime.now().format(time)} $text$trace")
        }
    }

    fun text() = kept?.text().orEmpty()
}
