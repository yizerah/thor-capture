package app.thor.capture.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.Parcel
import java.io.File

/** Commands run as root by AYN's `PServerBinder` service. Every call blocks: never call from the main thread. */
object Root {
    private val pkgName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private lateinit var app: Context
    @Volatile private var ok = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun isPackage(s: String) = s.length <= 255 && pkgName.matches(s)

    fun available(): Boolean {
        if (!ok) ok = exec("id")?.contains("uid=0") == true
        return ok
    }

    /** First line of the output, or null when the service is unavailable. */
    @Synchronized
    fun exec(command: String): String? {
        if (command.length <= 250 && '\n' !in command) return transact(command)?.trim()
        val script = File.createTempFile("cmd", ".sh", app.cacheDir)
        return try {
            script.writeText(command)
            transact("sh ${script.path}")?.trim()
        } finally {
            script.delete()
        }
    }

    /** Starts one of this app's `main` classes in its own root process. */
    fun spawn(cls: Class<*>, args: String) {
        exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${cls.name} $args >/dev/null 2>&1 &\nsleep 1")
    }

    /** Runs a one-shot tool and returns its `OK …` line. */
    fun tool(cls: Class<*>, args: String): String? =
        exec("CLASSPATH=${app.applicationInfo.sourceDir} app_process /system/bin ${cls.name} $args 2>/dev/null | grep -m1 '^OK'")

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
