package app.thor.capture

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.MediaMetadataRetriever
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.accessibility.AccessibilityWindowInfo
import app.thor.capture.core.Access
import app.thor.capture.core.Box
import app.thor.capture.core.CaptureTag
import app.thor.capture.core.Journal
import app.thor.capture.core.Prefs
import app.thor.capture.core.SaveFolder
import app.thor.capture.core.bottom
import app.thor.capture.core.shrink
import app.thor.capture.core.stack
import app.thor.capture.core.top
import app.thor.capture.core.topMaxHz
import app.thor.capture.root.GameTool
import app.thor.capture.root.upsideDown
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Above 60 only when the top screen can run at 120 Hz; the bottom panel is really 60 Hz. */
fun frameRate(wanted: Int, target: Target, topHz: Float) =
    if (wanted > 60 && (target == Target.BOTTOM || topHz < 119f)) 60 else wanted

/** The percentage of frames a recording missed; null up to a tenth, which hardly shows. */
fun loss(saved: Int, missed: Int) = if (missed * 10 <= saved + missed) null else (missed * 100f / (saved + missed)).roundToInt()

/** A system setting changed while recording. Its own value waits under [kept], on disk, so a killed process still puts it back. */
private enum class Borrowed(val setting: String, val kept: String) {
    TOUCHES("show_touches", "touches_before"),
    MIN_HZ("min_refresh_rate", "min_hz_before"),
    PEAK_HZ("peak_refresh_rate", "peak_hz_before"),
}

/** Held throughout: a recording may start while an earlier one is still being put back. */
private val borrowing = Any()

/** What `settings get` prints: "null" when the setting is not there. */
private val VALUE = Regex("[0-9.]+|Infinity|null")

/** The value to put back: the one still saved by an earlier recording (the live one is ours), else the current one. Null when that cannot be read. */
fun toRemember(waiting: String, current: String?) = current?.takeIf(VALUE::matches)?.let { waiting.ifEmpty { it } }

/** Screenshots and screen recordings. */
class Capture(private val service: CaptureService) {
    private val main = Handler(Looper.getMainLooper())
    private val displays = service.getSystemService(DisplayManager::class.java)
    @Volatile private var recorder: LocalSocket? = null
    @Volatile private var stopWanted = false
    @Volatile private var busy = false

    /** What is being recorded; set from the press until the file is saved. */
    @Volatile var recording: Target? = null
        private set

    private fun on(id: Int?) = id?.takeIf { displays.getDisplay(it).let { d -> d != null && d.state != Display.STATE_OFF } }

    private fun screens(target: Target): List<Int> = when (target) {
        Target.TOP -> listOfNotNull(on(displays.top()))
        Target.BOTTOM -> listOfNotNull(on(displays.bottom()))
        Target.BOTH -> listOfNotNull(on(displays.top()), on(displays.bottom()))
    }

    /** The app on top of each screen, read once, now. */
    private fun apps(): Map<Int, String> {
        service.clearCache()
        val all = service.windowsOnAllDisplays
        return (0 until all.size()).mapNotNull { i ->
            val id = all.keyAt(i)
            val size = DisplayMetrics().also { @Suppress("DEPRECATION") displays.getDisplay(id)?.getRealMetrics(it) }
            all.valueAt(i).firstNotNullOfOrNull { window ->
                // a second-screen Presentation is not an application window but covers the screen
                val covering = window.type !in KNOWN_KINDS &&
                    Rect().also(window::getBoundsInScreen).let { it.width() * it.height() * 5L >= size.widthPixels * size.heightPixels * 4L }
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION && !covering) null
                else window.root?.packageName?.toString()?.takeUnless(::ignored)
            }?.let { id to it }
        }.toMap()
    }

    private fun ignored(pkg: String) = pkg == service.packageName || pkg == "android" || pkg == "com.android.systemui" ||
        VENDOR_PANELS.any(pkg::startsWith) || "permissioncontroller" in pkg

    /** Starts reading the apps on [ids] in the background, then asks once which game each runs. The returned function, given where the screens sit in the file, waits at most [GameTool.DEADLINE] in all. If capture info is off or the apps could not be read, it gives [CaptureTag.placesOnly]. */
    private fun tag(ids: List<Int>, fps: Int? = null): (List<Box>) -> String? {
        if (!Prefs.flag("capture_info", true)) return CaptureTag::placesOnly
        val read = FutureTask(Callable {
            val apps = apps()
            fun shot(id: Int?) = id?.takeIf { it in ids }?.let(apps::get)
            shot(displays.top()) to shot(displays.bottom())
        })
        val games = FutureTask(Callable { games(read.get().toList().filterNotNull().distinct()) })
        thread { read.run(); games.run() }
        return { places ->
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GameTool.DEADLINE)
            runCatching { read.get(GameTool.DEADLINE, TimeUnit.MILLISECONDS) }.onFailure { Journal.note("no app names", it) }.getOrNull()?.let { (top, low) ->
                val left = (deadline - System.nanoTime()).coerceAtLeast(0)
                val found = runCatching { games.get(left, TimeUnit.NANOSECONDS) }
                    .onFailure { Journal.note("no game names", it) }.getOrDefault(emptyMap())
                Journal.note("apps: $top, $low; games named for ${found.keys}")
                fun shown(pkg: String?) = pkg?.let { CaptureTag.Shown(it, found[it]) }
                CaptureTag.json(shown(top), shown(low), fps, places.takeIf { it.size == 2 })
            } ?: CaptureTag.placesOnly(places)
        }
    }

    private fun games(apps: List<String>): Map<String, CaptureTag.Game> {
        val homes = service.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.toSet()
        val asked = apps.filter { it !in homes && Access.isPackage(it) }
        if (asked.isEmpty() || Access.level() != Access.Level.ROOT) return emptyMap()
        val line = Access.tool(GameTool::class.java, asked.joinToString(" ")).orEmpty()
        val answers = line.split('\t').drop(1).chunked(3).filter { it.size == 3 }.associateBy { it[0] }
        val (named, not) = asked.partition { !answers[it]?.get(1).isNullOrEmpty() }
        not.forEach { Journal.note("no game name for $it: ${answers[it]?.get(2) ?: "no answer"}") }
        return named.associateWith { pkg -> answers.getValue(pkg).let { (_, id, title) -> CaptureTag.Game(id, title) } }
    }

    private fun name(target: Target, extension: String) =
        "Thor_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}_${target.name.lowercase(Locale.ROOT)}.$extension"

    private fun row(collection: Uri, name: String, mime: String, folder: String): Uri? =
        service.contentResolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })

    private fun publish(uri: Uri) {
        service.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    /** Main thread. */
    fun screenshot(target: Target) {
        if (busy) return
        val ids = screens(target)
        if (ids.isEmpty()) return service.say(R.string.msg_no_screen)
        busy = true
        val wait = if (service.overlays.hidePill()) 100L else 0L
        main.postDelayed({
            val taken = if (ids.size > 1) target else if (ids[0] == displays.top()) Target.TOP else Target.BOTTOM
            val tag = tag(ids)
            val shots = mutableListOf<Bitmap>()
            fun take(index: Int) {
                if (index == ids.size) {
                    ids.forEach(service.overlays::flash)
                    thread { save(shots, ids.size, taken, tag) }
                    return
                }
                service.takeScreenshot(ids[index], service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        result.hardwareBuffer.use { buffer ->
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)?.let {
                                val rotation = displays.getDisplay(ids[index])?.rotation ?: Surface.ROTATION_0
                                shots.add(if (upsideDown(rotation, it.width, it.height)) it.turnedHalfway() else it)
                            }
                        }
                        // takeScreenshot is rate limited
                        if (index + 1 < ids.size) main.postDelayed({ take(index + 1) }, 380) else take(index + 1)
                    }

                    override fun onFailure(error: Int) {
                        Journal.note("screenshot of display ${ids[index]} failed: $error")
                        busy = false
                        service.say(R.string.msg_shot_failed)
                    }
                })
            }
            take(0)
        }, wait)
    }

    private fun Bitmap.turnedHalfway() = Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(180f) }, false)

    private fun save(shots: List<Bitmap>, screens: Int, target: Target, tag: (List<Box>) -> String?) {
        val saved = runCatching {
            check(shots.size == screens)
            val places = stack(shots.map { it.width to it.height })
            val image = Bitmap.createBitmap(places.maxOf { it.width }, places.last().bottom, Bitmap.Config.ARGB_8888)
            Canvas(image).apply {
                drawColor(Color.BLACK)
                shots.zip(places) { shot, at -> drawBitmap(shot, at.left.toFloat(), at.top.toFloat(), null) }
            }
            val scale = shrink(Prefs.text("shot_size", "0").toIntOrNull() ?: 0, shots.map { minOf(it.width, it.height) })
            val sized = if (scale == 1f) image else {
                Bitmap.createScaledBitmap(image, (image.width * scale).roundToInt(), (image.height * scale).roundToInt(), true)
            }
            val record = tag(places.map { it.scaled(sized.width.toDouble() / image.width, sized.height.toDouble() / image.height) })
            val png = ByteArrayOutputStream().also { check(sized.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
            val folder = SaveFolder.SHOT.picked
            val uri = row(
                MediaStore.Images.Media.getContentUri(SaveFolder.volume(folder)), name(target, "png"), "image/png",
                SaveFolder.path(folder),
            )!!
            runCatching {
                service.contentResolver.openOutputStream(uri)!!.use { it.write(if (record == null) png else CaptureTag.png(png, record)) }
                publish(uri)
            }.onFailure { service.contentResolver.delete(uri, null, null) }.getOrThrow()
        }
        busy = false
        saved.onSuccess { Journal.note("screenshot saved: $target") }.onFailure { Journal.note("screenshot failed", it) }
        service.say(if (saved.isSuccess) R.string.msg_shot_saved else R.string.msg_shot_failed)
    }

    fun toggle(target: Target) {
        if (recording != null) stop() else start(target)
    }

    fun stop() {
        stopWanted = true
        val link = recorder ?: return
        thread { runCatching { link.outputStream.write("STOP\n".toByteArray()) } }
    }

    /** Main thread. */
    fun start(target: Target) {
        if (recording != null) return
        val ids = screens(target)
        if (ids.isEmpty() || (target == Target.BOTH && ids.size < 2)) return service.say(R.string.msg_no_screen)
        recording = target
        stopWanted = false
        thread(name = "record") {
            val ended = runCatching { session(target, ids) }
                .onFailure {
                    Journal.note("recording failed", it)
                    val text = service.text(R.string.msg_record_failed, it.message ?: it.javaClass.simpleName)
                    service.say(text)
                    notifyEnded(text)
                }
            recorder = null
            recording = null
            service.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
            putBack()
            if (ended.isFailure) Journal.note("system log:\n" + runCatching { Report.system(30_000) }.getOrElse(Throwable::toString))
        }
    }

    private fun session(target: Target, ids: List<Int>) {
        val access = Access.confirm() ?: error(service.text(R.string.msg_no_access))
        val folder = SaveFolder.RECORD.picked
        val uri = row(
            MediaStore.Video.Media.getContentUri(SaveFolder.volume(folder)), name(target, "mp4"), "video/mp4",
            SaveFolder.path(folder),
        ) ?: error("MediaStore")
        var saved = false
        try {
            if (Prefs.flag("record_touches", false)) borrow(Borrowed.TOUCHES, 1)
            val fps = frameRate(Prefs.text("record_fps", "30").toIntOrNull() ?: 30, target, displays.topMaxHz())
            val socket = "${service.packageName}.record"
            LocalServerSocket(socket).use { server ->
                val args = "${Process.myUid()} ${ids.joinToString(",")} ${Prefs.text("record_audio", "device")} $fps ${Prefs.text("record_size", "0")}"
                Journal.note("recording $target with $access: $args")
                val uid = Access.record(socket, args)
                // accept() has no timeout: connect to ourselves if the recorder never does
                val give = Runnable { thread { runCatching { LocalSocket().use { it.connect(LocalSocketAddress(socket)) } } } }
                main.postDelayed(give, 12_000)
                val link = server.accept()
                main.removeCallbacks(give)
                link.use {
                    if (link.peerCredentials.uid != uid) error("start timeout")
                    service.contentResolver.openFileDescriptor(uri, "rw")!!.use { file ->
                        link.setFileDescriptorsForSend(arrayOf(file.fileDescriptor))
                        link.outputStream.write("GO\n".toByteArray())
                        link.setFileDescriptorsForSend(null)
                    }
                    val replies = link.inputStream.bufferedReader()
                    fun reply(): String {
                        while (true) {
                            val line = replies.readLine() ?: error("recorder ended")
                            if (!line.startsWith("KEPT")) Journal.note("recorder: $line")
                            if (!line.startsWith("LOG")) return line
                        }
                    }
                    link.soTimeout = 15_000
                    var line = reply()
                    var tag: (List<Box>) -> String? = { null }
                    var places = emptyList<Box>()
                    var kept = 0
                    var lost = 0
                    if (line.startsWith("STARTED")) {
                        val started = line.removePrefix("STARTED").trim().split(' ')
                        val fps = started[0].toInt()
                        places = started.drop(1).mapNotNull(Box::parse)
                        link.soTimeout = 0
                        recorder = link
                        val since = System.currentTimeMillis()
                        notifyRecording(since)
                        if (stopWanted) stop()
                        // kept off the screen being recorded when only one is
                        service.overlays.pill(service.text(R.string.msg_recording), if (target == Target.BOTTOM) displays.top() else null)
                        tag = tag(ids, fps)
                        if (fps > 60) quicken(fps)
                        var told: Int? = null
                        while (true) {
                            line = reply()
                            if (!line.startsWith("KEPT")) break
                            val (saved, missed) = line.removePrefix("KEPT ").split(' ').map(String::toInt)
                            kept += saved
                            lost += missed
                            val now = loss(saved, missed)
                            if (now == told) continue
                            told = now
                            Journal.note("frames missing: ${now ?: 0} %")
                            notifyRecording(since, now?.let { service.text(R.string.notif_missing, it) })
                        }
                    }
                    if (!line.startsWith("SAVED")) error(words(line.removePrefix("ERR ")))
                    runCatching {
                        tag(places)?.let { json -> service.contentResolver.openOutputStream(uri, "wa")!!.use { it.write(CaptureTag.mp4Box(json)) } }
                    }.onFailure { Journal.note("names not added to the recording", it) }
                    publish(uri)
                    saved = true
                    Journal.note("recording saved: $kept frames, $lost missing")
                    val reason = line.removePrefix("SAVED").trim()
                    val seconds = (runCatching { duration(uri) }.getOrNull() ?: 0) / 1000
                    val ended = if (reason.isEmpty()) service.text(R.string.msg_record_saved, seconds / 60, seconds % 60)
                        else service.text(R.string.msg_record_stopped, words(reason))
                    val text = listOfNotNull(ended, loss(kept, lost)?.let { service.text(R.string.msg_record_missing, it) }).joinToString("\n")
                    service.say(text)
                    notifyEnded(text, uri)
                }
            }
        } finally {
            if (!saved) service.contentResolver.delete(uri, null, null)
        }
    }

    /** A stop reason in words; a reason followed by ": cause" keeps its cause. */
    private fun words(reason: String): String {
        val key = reason.substringBefore(": ")
        val known = when (key) {
            "screen_off" -> service.text(R.string.reason_screen_off)
            "resized" -> service.text(R.string.reason_resized)
            "storage" -> service.text(R.string.reason_storage)
            "shizuku" -> service.text(R.string.reason_shizuku)
            else -> return reason
        }
        return known + reason.removePrefix(key)
    }

    /** Makes the top screen run at [hz]; where the recorder may not wake it, at the next input. */
    private fun quicken(hz: Int) = synchronized(borrowing) {
        val least = Access.exec("settings get system ${Borrowed.MIN_HZ.setting}")?.toFloatOrNull() ?: 0f
        if (least < hz) {
            listOf(Borrowed.MIN_HZ, Borrowed.PEAK_HZ).forEach { borrow(it, hz) }
            runCatching { recorder?.outputStream?.write("HZ\n".toByteArray()) }
        }
    }

    private fun borrow(what: Borrowed, value: Int) {
        synchronized(borrowing) {
            val before = toRemember(Prefs.text(what.kept, ""), Access.exec("settings get system ${what.setting}")) ?: return
            Prefs.set(what.kept, before, now = true)
            put(what, value.toString())
        }
    }

    private fun putBack() = synchronized(borrowing) {
        Borrowed.entries.forEach {
            val before = Prefs.text(it.kept, "")
            if (before.isNotEmpty() && put(it, before)) Prefs.set(it.kept, "")
        }
    }

    private fun put(what: Borrowed, value: String): Boolean {
        val command = if (value == "null") "delete system ${what.setting}" else "put system ${what.setting} $value"
        val done = Access.exec("settings $command") != null
        Journal.note("settings $command: $done")
        // a new rate turns the Thor's bottom screen dark for half a second, and another one meanwhile leaves it dark
        if (done && what != Borrowed.TOUCHES) Thread.sleep(HZ_GAP)
        return done
    }

    /** After the app was killed: puts the borrowed settings back and publishes a recording the recorder finished. */
    fun recover() {
        service.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
        thread {
            putBack()
            // the recorder may still be finishing its file, and after a boot the media storage may not be there yet
            var retries = 0
            while (!publishFinished() && ++retries <= RETRIES) Thread.sleep(RETRY_WAIT)
            if (retries > RETRIES) Journal.note("recordings still unpublished after $RETRIES retries")
        }
    }

    /** Milliseconds, or null for a file that was not finalized. */
    private fun duration(uri: Uri) = MediaMetadataRetriever().use {
        it.setDataSource(service, uri)
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    }

    /** False when a pending recording cannot be published yet, or the media storage cannot be read yet. */
    private fun publishFinished(): Boolean {
        var all = true
        val query = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY) }
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.VOLUME_NAME)
        val listed = runCatching {
            service.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, columns, query, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    // a row on an SD card can only be updated through its own volume
                    val uri = Uri.withAppendedPath(MediaStore.Video.Media.getContentUri(cursor.getString(1)), cursor.getString(0))
                    // anything unfinished is left to expire
                    val published = runCatching {
                        (duration(uri) != null).also { playable -> if (playable) publish(uri) }
                    }.getOrDefault(false)
                    if (!published) all = false
                }
            } ?: error("no media provider")
        }
        return all && listed.isSuccess
    }

    private fun notifications(): NotificationManager = service.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CHANNEL, service.text(R.string.record_options), NotificationManager.IMPORTANCE_LOW))
    }

    private fun notifyRecording(since: Long, text: String? = null) {
        val stop = PendingIntent.getBroadcast(service, 0, Intent(STOP).setPackage(service.packageName), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(service, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(service.text(R.string.notif_recording))
            .setContentText(text)
            .setStyle(text?.let { Notification.BigTextStyle().bigText(it) })
            .setWhen(since)
            .setUsesChronometer(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, service.text(R.string.notif_stop), stop).build())
            .build()
        notifications().notify(NOTIFICATION, notification)
    }

    /** Says how the recording ended; a tap opens the [saved] one. */
    private fun notifyEnded(text: String, saved: Uri? = null) {
        val notification = Notification.Builder(service, CHANNEL)
            .setSmallIcon(if (saved == null) R.drawable.ic_stat_failed else R.drawable.ic_stat_saved)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        if (saved != null) {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(saved, "video/mp4")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            notification.setContentIntent(
                PendingIntent.getActivity(service, 0, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        notifications().notify(ENDED, notification.build())
    }

    companion object {
        const val STOP = "app.thor.capture.STOP_RECORDING"
        private const val CHANNEL = "record"
        private const val NOTIFICATION = 1
        private const val ENDED = 2
        private const val HZ_GAP = 1_000L
        private const val RETRIES = 4
        private const val RETRY_WAIT = 15_000L
        /** The quick panels AYN and Retroid put over an app. */
        private val VENDOR_PANELS = listOf(
            "com.odin.gameassistant", "com.odin.dualscreen.assistant",
            "com.rp.gameassistant", "com.retroidpocket.gameassistant", "com.retroidpocket.dualscreen.assistant",
        )
        private val KNOWN_KINDS = setOf(
            AccessibilityWindowInfo.TYPE_APPLICATION, AccessibilityWindowInfo.TYPE_INPUT_METHOD, AccessibilityWindowInfo.TYPE_SYSTEM,
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
            AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
        )
    }
}
