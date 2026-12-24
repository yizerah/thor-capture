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
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Runs commands with the best access there is: root (AYN's `PServerBinder` service, then `su`, then a Shizuku that runs as root), else the adb shell through Shizuku. Every call blocks: never call from the main thread. */
object Access {
    enum class Level { ROOT, SHELL }

    private val pkgName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private lateinit var app: Context
    @Volatile private var root: ((String) -> String?)? = null
    @Volatile private var checked = false
    private var noted = ""

    /** Why each way to root failed the last time. */
    private val refused = ConcurrentHashMap<String, String>()

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun isPackage(s: String) = s.length <= 255 && pkgName.matches(s)

    /** Looks for root: a root manager may ask the user, so only where that is expected. */
    @Synchronized
    fun check(): Level? {
        val found = listOf(::pserver, ::su).firstOrNull(::isRoot)
        root = found
        checked = true
        val access = "root ${found?.name ?: "none $refused"}, Shizuku ${Shell.state(app)}"
        if (access != noted) Journal.note(access)
        noted = access
        return level()
    }

    /** By what the last look found, so it does not block. */
    val hasRoot get() = root != null || Shell.isRoot()

    /** Looks for root only the first time. */
    fun level(): Level? = when {
        !checked -> check()
        hasRoot -> Level.ROOT
        Shell.ready() -> Level.SHELL
        else -> null
    }

    /** For the start of a recording: looks again when there is no access, or when root was taken away. */
    fun confirm(): Level? = if (level() == null || root?.let(::isRoot) == false) check() else level()

    private fun isRoot(run: (String) -> String?) = run("id")?.contains("uid=0") == true

    /** The output, or null when there is no access. */
    @Synchronized
    fun exec(command: String): String? {
        if (level() == null) return null
        val run = root ?: { Shell.exec(app, it) }
        return run(command)?.trim()
    }

    /** Starts the recorder in a process of its own, connected to this app's [socket]. Returns the user id that connection shows. */
    fun record(socket: String, args: String): Int {
        if (root == null) {
            // the adb shell may not connect to an app's socket, so it is handed a connection this app made
            LocalSocket().use { end ->
                end.connect(LocalSocketAddress(socket))
                ParcelFileDescriptor.dup(end.fileDescriptor).use { Shell.record(app, it, args) }
            }
            return Process.myUid()
        }
        // the shell has to stay for a second or the recorder ends with it; the recorder connects long before that
        thread {
            runCatching {
                exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${Recorder::class.java.name} $socket $args >/dev/null 2>&1 &\nsleep 1")
            }
        }
        return 0
    }

    /** Runs a one-shot tool and returns its `OK …` line. */
    fun tool(cls: Class<*>, args: String): String? =
        exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${cls.name} $args 2>/dev/null | grep -m1 '^OK'")

    /** A refusal prints nothing and fails. */
    private fun su(command: String): String? = runCatching {
        val process = start("su", "-c", command)
        process.inputStream.bufferedReader().readText().also { check(it.isNotEmpty() || process.waitFor() == 0) { "exit ${process.exitValue()}" } }
    }.onFailure { refused["su"] = it.toString() }.getOrNull()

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
    }.onFailure { refused["pserver"] = (it.cause ?: it).toString() }.getOrNull()
}
