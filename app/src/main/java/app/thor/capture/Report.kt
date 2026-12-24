package app.thor.capture

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.provider.MediaStore
import android.view.InputDevice
import app.thor.capture.core.Access
import app.thor.capture.core.Journal
import app.thor.capture.core.Prefs
import app.thor.capture.core.Shell
import app.thor.capture.core.bottom
import app.thor.capture.core.start
import app.thor.capture.core.top
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The file to send when something goes wrong: the device, the settings, the [Journal] and what the system logged. Every call blocks. */
object Report {
    /** Writes it to the Download folder and returns its name. */
    fun save(context: Context): String {
        val text = text(context)
        val name = "thor-capture-log_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.txt"
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        })!!
        context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        return name
    }

    /** The last [lines] the system logged as a warning or worse; without root or Shizuku only this app's own. */
    fun system(lines: Int): String {
        val command = "logcat -d -v threadtime '*:W' | tail -n $lines | cut -c1-300"
        return Access.exec(command) ?: start("sh", "-c", command).inputStream.bufferedReader().readText()
    }

    private fun text(context: Context) = listOf(
        part("Device") {
            val app = context.packageManager.getPackageInfo(context.packageName, 0)
            """
            Thor Capture ${app.versionName} (${app.longVersionCode})
            ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}
            Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}, patch ${Build.VERSION.SECURITY_PATCH}
            """.trimIndent()
        },
        part("Access") {
            "${Access.level()}, Shizuku ${Shell.state(context)}, service ${CaptureService.running.value}, other tool ${CaptureService.otherToolRunning(context)}"
        },
        part("Settings") { Prefs.all().toSortedMap().entries.joinToString("\n") },
        part("Displays") {
            val displays = context.getSystemService(DisplayManager::class.java)
            "top ${displays.top()}, bottom ${displays.bottom()}\n" + displays.displays.joinToString("\n")
        },
        part("Input devices") {
            InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice)
                .joinToString("\n") { "%s %04x:%04x sources %x".format(it.name, it.vendorId, it.productId, it.sources) }
        },
        part("Video encoders") {
            val type = MediaFormat.MIMETYPE_VIDEO_AVC
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && type in it.supportedTypes }.joinToString("\n") {
                val video = it.getCapabilitiesForType(type).videoCapabilities
                "${it.name}: ${video.supportedWidths} x ${video.supportedHeights}, ${video.supportedFrameRates} fps, ${video.supportedPerformancePoints}"
            }
        },
        part("Past exits") {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).joinToString("\n")
        },
        part("Journal") { Journal.text() },
        part("System log") { system(800) },
    ).joinToString("\n")

    /** One that cannot be read says why, and the others are still there. */
    private fun part(title: String, read: () -> String) = "== $title\n${runCatching(read).getOrElse { it.stackTraceToString() }.trim()}\n"
}
