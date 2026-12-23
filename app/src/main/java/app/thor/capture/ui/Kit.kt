package app.thor.capture.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thor.capture.R

private val Ink = Color(0xFF0A0B0E)
val Panel = Color(0xFF14161B)
private val Card = Color(0xFF1E2127)
val Accent = Color(0xFFF2B544)
val Good = Color(0xFF6FCF8F)
private val OnAccent = Color(0xFF171000)
private val Text1 = Color(0xFFECEEF1)
val Text2 = Color(0xFFA6ADB8)

// Android turns these into "confirm" when the window does not take them
val NotConfirm = setOf(
    KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
)

/** [dim]: see-through, for the picker over a game. */
@Composable
fun CaptureTheme(dim: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(darkColorScheme(primary = Accent, onPrimary = OnAccent, background = Ink, surface = Ink, onSurface = Text1)) {
        Surface(Modifier.fillMaxSize(), color = if (dim) Color(0xB3000000) else Ink, contentColor = Text1, content = content)
    }
}

/** The basic pressable block, with a ring under controller focus. */
@Composable
fun Cell(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    CompositionLocalProvider(LocalContentColor provides if (selected) OnAccent else Text1) {
        Column(
            modifier
                .alpha(if (enabled) 1f else 0.4f)
                .clip(shape)
                .background(if (selected) Accent else Card)
                .border(2.dp, if (focused) (if (selected) Text1 else Accent) else Color.Transparent, shape)
                .onFocusChanged { focused = it.isFocused }
                .clickable(enabled, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Cell(onClick, modifier.height(40.dp), selected, enabled) { Text(label, fontSize = 13.sp, maxLines = 1) }
}

/** A [name] with its [value] at the right end. When both do not fit on one line, the value goes under the name. */
@Composable
fun NameValue(name: @Composable () -> Unit, value: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout({ name(); value() }, modifier, NameValuePolicy)
}

private object NameValuePolicy : MeasurePolicy {
    private val Gap = 8.dp
    private val Line = 2.dp

    private fun IntrinsicMeasureScope.fits(name: IntrinsicMeasurable, value: IntrinsicMeasurable, width: Int) =
        name.maxIntrinsicWidth(Constraints.Infinity) + value.maxIntrinsicWidth(Constraints.Infinity) + Gap.roundToPx() <= width

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val (name, value) = measurables
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = Gap.roundToPx()
        return if (fits(name, value, width)) {
            val v = value.measure(loose)
            val n = name.measure(loose.copy(maxWidth = width - v.width - gap))
            val height = maxOf(n.height, v.height)
            layout(width, height) {
                n.placeRelative(0, (height - n.height) / 2)
                v.placeRelative(width - v.width, (height - v.height) / 2)
            }
        } else {
            val n = name.measure(loose)
            val v = value.measure(loose)
            layout(width, n.height + Line.roundToPx() + v.height) {
                n.placeRelative(0, 0)
                v.placeRelative(0, n.height + Line.roundToPx())
            }
        }
    }

    private fun IntrinsicMeasureScope.height(measurables: List<IntrinsicMeasurable>, width: Int): Int {
        val (name, value) = measurables
        val gap = Gap.roundToPx()
        return if (fits(name, value, width)) {
            val valueWidth = value.maxIntrinsicWidth(Constraints.Infinity)
            maxOf(name.minIntrinsicHeight(width - valueWidth - gap), value.minIntrinsicHeight(valueWidth))
        } else {
            name.minIntrinsicHeight(width) + Line.roundToPx() + value.minIntrinsicHeight(width)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables.maxOf { it.minIntrinsicWidth(height) }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables.sumOf { it.maxIntrinsicWidth(height) } + Gap.roundToPx()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = height(measurables, width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = height(measurables, width)
}

/** One setting on one line: its name, then its buttons. */
@Composable
fun SettingRow(title: String, buttons: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 12.sp, color = Text2, modifier = Modifier.width(88.dp))
        buttons()
    }
}

/** The size of a button in a [SettingRow]: no wider than its label needs. */
val SettingButton = Modifier.widthIn(min = 56.dp).height(32.dp)

@Composable
fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    enabled: (T) -> Boolean = { true },
    onPick: (T) -> Unit,
) {
    SettingRow(title) {
        options.forEach { option -> Choice(label(option), option == selected, SettingButton, enabled(option)) { onPick(option) } }
    }
}

/** The little markdown the guides use: `## ` headings, `- ` bullets and `**bold**`. */
@Composable
fun Markdown(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        text.split('\n').forEach { line ->
            when {
                line.startsWith("## ") -> Text(bold(line.drop(3)), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Accent)
                line.startsWith("- ") -> Row {
                    Text("•", Modifier.width(16.dp), fontSize = 14.sp)
                    Text(bold(line.drop(2)), fontSize = 14.sp)
                }
                else -> Text(bold(line), fontSize = 14.sp)
            }
        }
    }
}

private fun bold(text: String) = buildAnnotatedString {
    text.split("**").forEachIndexed { index, part ->
        if (index % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
    }
}

/** A card over a dimmed page. Overlay windows cannot show a platform dialog. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modal(title: String, onClose: () -> Unit, close: Int = R.string.combo_cancel, content: @Composable ColumnScope.() -> Unit) {
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).width(IntrinsicSize.Max).padding(8.dp).clip(RoundedCornerShape(18.dp)).background(Panel)
                // the controller stays inside: the page behind is still there
                .onFocusChanged { focused = it.hasFocus }
                .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(end = 16.dp))
                Cell(onClose, Modifier.size(36.dp).focusRequester(focus)) {
                    Icon(Icons.Filled.Close, stringResource(close), Modifier.size(16.dp))
                }
                LaunchedEffect(Unit) {
                    // in touch mode nothing takes focus, and the controller would act on the page behind
                    input.requestInputMode(InputMode.Keyboard)
                    runCatching { focus.requestFocus() }
                }
                LaunchedEffect(input.inputMode, focused) {
                    // a touch, or a button that is gone, took the focus along: the controller starts over in here
                    if (input.inputMode == InputMode.Keyboard && !focused) runCatching { focus.requestFocus() }
                }
            }
            content()
        }
    }
}
