package app.thor.capture.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import app.thor.capture.root.Recorder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import rikka.shizuku.Shizuku

internal fun start(vararg program: String): Process = ProcessBuilder(*program).start().also { it.outputStream.close() }

/** Started by Shizuku in a process of its own, as the adb shell or as root. */
class ShellService : IShell.Stub() {
    override fun destroy() = exitProcess(0)
    override fun exec(command: String) = start("sh", "-c", command).inputStream.bufferedReader().readText()
    override fun record(link: ParcelFileDescriptor, args: String) = Recorder.serve(link, args)
}

/** The access the Shizuku app lends: the adb shell, or root when Shizuku itself runs as root. */
object Shell {
    const val APP = "moe.shizuku.privileged.api"

    enum class State { MISSING, STOPPED, NOT_ALLOWED, READY }

    private var commands: IShell? = null

    fun state(context: Context): State = when {
        ready() -> State.READY
        Shizuku.pingBinder() -> State.NOT_ALLOWED
        runCatching { context.packageManager.getPackageInfo(APP, 0) }.isSuccess -> State.STOPPED
        else -> State.MISSING
    }

    fun ready() = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun isRoot() = ready() && runCatching { Shizuku.getUid() == 0 }.getOrDefault(false)

    @Synchronized
    fun exec(context: Context, command: String): String? = runCatching {
        val shell = commands?.takeIf { it.asBinder().pingBinder() } ?: start(context, "shell", "shell", outlives = false).also { commands = it }
        shell.exec(command)
    }.onFailure { Journal.note("Shizuku command", it) }.getOrNull()

    /** Runs the recorder on [link], in a process that finishes the file even when this app is killed and then ends itself. */
    fun record(context: Context, link: ParcelFileDescriptor, args: String) =
        start(context, "record", "record-${System.nanoTime()}", outlives = true).record(link, args)

    private fun start(context: Context, name: String, tag: String, outlives: Boolean): IShell {
        val started = CompletableFuture<IShell>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                started.complete(IShell.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {}
        }
        val service = Shizuku.UserServiceArgs(ComponentName(context, ShellService::class.java)).processNameSuffix(name).tag(tag).daemon(outlives)
        Shizuku.bindUserService(service, connection)
        return runCatching { started.get(10, TimeUnit.SECONDS) }
            .onFailure { Shizuku.unbindUserService(service, connection, true) }.getOrThrow()
    }
}
