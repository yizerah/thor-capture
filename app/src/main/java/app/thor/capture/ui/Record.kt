package app.thor.capture.ui

import android.hardware.display.DisplayManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thor.capture.R
import app.thor.capture.Target
import app.thor.capture.core.Prefs
import app.thor.capture.core.shortSide
import app.thor.capture.core.sizes
import app.thor.capture.core.topMaxHz
import app.thor.capture.frameRate

/** Sound, touches, frame rate and resolution of the next recording. Saved as soon as picked. */
@Composable
fun RecordOptions() {
    fun audio(value: String) = when (value) {
        "none" -> R.string.audio_none
        "device" -> R.string.audio_device
        "mic" -> R.string.audio_mic
        else -> R.string.audio_both
    }
    ChoiceRow(stringResource(R.string.record_audio), listOf("none", "device", "mic", "both"), Prefs.text("record_audio", "device"), {
        stringResource(audio(it))
    }) { Prefs.set("record_audio", it) }
    ChoiceRow(stringResource(R.string.record_touches), listOf(true, false), Prefs.flag("record_touches", false), {
        stringResource(if (it) R.string.on else R.string.off)
    }) { Prefs.set("record_touches", it) }
    val context = LocalContext.current
    val maxHz = remember { context.getSystemService(DisplayManager::class.java).topMaxHz() }
    fun recorded(fps: String) = frameRate(fps.toInt(), Target.TOP, maxHz).toString()
    ChoiceRow(
        stringResource(R.string.record_fps), listOf("120", "60", "45", "30"), recorded(Prefs.text("record_fps", "30")), { it },
        enabled = { recorded(it) == it },
    ) { Prefs.set("record_fps", it) }
    SizeRow("record_size")
}

/** The resolution saved under [key], by the short side of a screen. */
@Composable
fun SizeRow(key: String) {
    val context = LocalContext.current
    val shortSide = remember { context.getSystemService(DisplayManager::class.java).shortSide() }
    val native = stringResource(R.string.size_native, shortSide)
    val sizes = sizes(shortSide)
    ChoiceRow(stringResource(R.string.record_size), sizes, Prefs.text(key, "0").toInt().takeIf { it in sizes } ?: 0, {
        if (it == 0) native else "${it}p"
    }) { Prefs.set(key, it.toString()) }
}

/** Picking a screen starts the recording. */
@Composable
fun RecordPicker(onClose: () -> Unit, onPick: (Target) -> Unit) {
    val focus = remember { FocusRequester() }
    val last = remember { Target.valueOf(Prefs.text("record_target", Target.TOP.name)) }
    Row(
        Modifier.onPreviewKeyEvent {
            val cancel = it.key == Key.ButtonB || it.key == Key.Back
            if (cancel && it.type == KeyEventType.KeyUp) onClose()
            cancel
        },
    ) {
        Modal(stringResource(R.string.record_options), onClose) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Target.entries.forEach { target ->
                    val modifier = Modifier.weight(1f).height(56.dp)
                    Cell(
                        {
                            Prefs.set("record_target", target.name)
                            onPick(target)
                        },
                        if (target == last) modifier.focusRequester(focus) else modifier,
                    ) { Text(stringResource(target.title), fontSize = 14.sp) }
                }
            }
            RecordOptions()
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
