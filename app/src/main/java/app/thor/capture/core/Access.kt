package app.thor.capture.core

import android.annotation.SuppressLint
import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import app.thor.capture.root.Recorder
import java.io.File

/** Runs commands with the best access there is: root (AYN's `PServerBinder` service, then `su`), else the adb shell through Shizuku. Every call blocks: never call from the main thread. */
object Access {
    enum class Level { ROOT, SHELL }

    private val pkgName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private lateinit var app: Context
    @Volatile private var root: ((String) -> String?)? = null
    @Volatile private var shell = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun isPackage(s: String) = s.length <= 255 && pkgName.matches(s)

    /** Looks for root again unless it was found before: a root manager may ask the user, so only where that is expected. */
    @Synchronized
    fun check(): Level? {
        if (root == null) root = listOf(::pserver, ::su).firstOrNull { it("id")?.contains("uid=0") == true }
        shell = root == null && Shell.ready()
        return if (root != null) Level.ROOT else if (shell) Level.SHELL else null
    }

    /** What [check] found, as long as it still holds. */
    fun level(): Level? = if (root != null) Level.ROOT else if (shell && Shell.ready()) Level.SHELL else check()

    /** The output, or null when there is no access. */
    @Synchronized
    fun exec(command: String): String? = when (level()) {
        Level.ROOT -> root!!(command)
        Level.SHELL -> Shell.exec(app, command)
        null -> null
    }?.trim()

    /** Starts the recorder in a process of its own, connected to this app's [socket]. Returns the user id that connection shows. */
    fun record(socket: String, args: String): Int {
        if (level() == Level.SHELL) {
            // the adb shell may not connect to an app's socket, so it is handed a connection this app made
            LocalSocket().use { end ->
                end.connect(LocalSocketAddress(socket))
                ParcelFileDescriptor.dup(end.fileDescriptor).use { Shell.record(app, it, args) }
            }
            return Process.myUid()
        }
        exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${Recorder::class.java.name} $socket $args >/dev/null 2>&1 &\nsleep 1")
        return 0
    }

    /** Runs a one-shot tool and returns its `OK …` line. */
    fun tool(cls: Class<*>, args: String): String? =
        exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${cls.name} $args 2>/dev/null | grep -m1 '^OK'")

    private fun su(command: String): String? = runCatching { run("su", "-c", command) }.getOrNull()

    private fun pserver(command: String): String? {
        if (command.length <= 250 && '\n' !in command) return transact(command)
        val script = File.createTempFile("cmd", ".sh", app.cacheDir)
        return try {
            script.writeText(command)
            transact("sh ${script.path}")
        } finally {
            script.delete()
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun transact(command: String): String? = runCatching {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "PServerBinder") as IBinder
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeStringArray(arrayOf(command, "0"))
            binder.transact(0, data, reply, 0)
            reply.createByteArray()?.toString(Charsets.UTF_8) ?: ""
        } finally {
            data.recycle()
            reply.recycle()
        }
    }.getOrNull()
}
