package app.thor.capture

import android.Manifest
import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.DocumentsContract
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.thor.capture.core.Access
import app.thor.capture.core.Journal
import app.thor.capture.core.Prefs
import app.thor.capture.core.SaveFolder
import app.thor.capture.core.Shell
import app.thor.capture.ui.Accent
import app.thor.capture.ui.CaptureTheme
import app.thor.capture.ui.Cell
import app.thor.capture.ui.Choice
import app.thor.capture.ui.ChoiceRow
import app.thor.capture.ui.Good
import app.thor.capture.ui.Markdown
import app.thor.capture.ui.Modal
import app.thor.capture.ui.NameValue
import app.thor.capture.ui.NotConfirm
import app.thor.capture.ui.Panel
import app.thor.capture.ui.RecordOptions
import app.thor.capture.ui.SettingButton
import app.thor.capture.ui.SettingRow
import app.thor.capture.ui.SizeRow
import app.thor.capture.ui.Text2
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Journal.init(this)
        Access.init(this)
        Prefs.init(this)
        if (savedInstanceState == null && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        setContent { CaptureTheme { Page() } }
    }

    override fun dispatchKeyEvent(event: KeyEvent) = event.keyCode in NotConfirm || super.dispatchKeyEvent(event)
}

private enum class Sheet(val title: Int) {
    APP(R.string.settings), SHOT(R.string.shot_settings), RECORD(R.string.record_settings), LOG(R.string.log_title)
}

@Composable
private fun Page() {
    var recording by remember { mutableStateOf<Action?>(null) }
    // saved: changing the language builds the page again, with its settings still open
    var settings by rememberSaveable { mutableStateOf<Sheet?>(null) }
    val context = LocalContext.current
    var checked by remember { mutableStateOf(false) }
    var access by remember { mutableStateOf<Access.Level?>(null) }
    var shell by remember { mutableStateOf(Shell.State.MISSING) }
    var other by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    // saved: turning the screen builds the page again
    var notThor by rememberSaveable { mutableStateOf(!IS_THOR && !Prefs.flag(NOT_THOR_SEEN, false)) }
    On(Lifecycle.Event.ON_RESUME) { tick++ }
    DisposableEffect(Unit) {
        // Shizuku connects a moment after the app starts, and can stop at any time
        val came = Shizuku.OnBinderReceivedListener { tick++ }
        val went = Shizuku.OnBinderDeadListener { tick++ }
        // its dialog may open on the other screen, and then this page is never resumed
        val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> tick++ }
        Shizuku.addBinderReceivedListener(came)
        Shizuku.addBinderDeadListener(went)
        Shizuku.addRequestPermissionResultListener(answered)
        onDispose {
            Shizuku.removeBinderReceivedListener(came)
            Shizuku.removeBinderDeadListener(went)
            Shizuku.removeRequestPermissionResultListener(answered)
        }
    }
    LaunchedEffect(tick) {
        access = withContext(Dispatchers.IO) { Access.check() }
        shell = Shell.state(context)
        checked = true
        other = CaptureService.otherToolRunning(context)
    }
    val running = CaptureService.running.value
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // only a finger finds this: the controller passes the title by
            val hold = Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { settings = Sheet.LOG }) }
            Text(stringResource(R.string.title), fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline().then(hold))
            if (running && access != null) {
                Text(stringResource(R.string.status_service_on), fontSize = 14.sp, color = Good, modifier = Modifier.alignByBaseline())
            }
            Spacer(Modifier.weight(1f))
            Help(stringResource(R.string.combo_help, MARK?.let { stringResource(R.string.combo_help_mark, it.label) }.orEmpty()))
            Cell({ settings = Sheet.APP }, Modifier.size(40.dp)) {
                Icon(Icons.Filled.Settings, stringResource(R.string.settings), Modifier.size(22.dp))
            }
        }
        if (checked && (!running || access == null)) Guide(running, access != null, shell) { tick++ }
        if (other) Notice(stringResource(R.string.status_other_tool))
        if (access == Access.Level.SHELL && Prefs.flag("capture_info", true)) Notice(stringResource(R.string.capture_info_shell))
        val (shots, records) = Action.entries.partition { it in listOf(Action.SHOT, Action.SHOT_TOP, Action.SHOT_BOTTOM) }
        val blocks: @Composable (Modifier) -> Unit = { block ->
            Block(R.string.capture_title, shots, block, { settings = Sheet.SHOT }) { recording = it }
            Block(R.string.record_options, records, block, { settings = Sheet.RECORD }) { recording = it }
        }
        // the bottom screen is too narrow for two columns of combos
        if (LocalConfiguration.current.screenWidthDp < TWO_COLUMNS) blocks(Modifier.fillMaxWidth())
        else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            blocks(Modifier.weight(1f).fillMaxHeight())
        }
        NamesRow()
    }
    recording?.let { ComboRecorder(it) { recording = null } }
    if (notThor) {
        ModalPage(stringResource(R.string.not_thor_title), { Prefs.set(NOT_THOR_SEEN, true); notThor = false }, R.string.close) {
            Markdown(stringResource(R.string.not_thor_body))
        }
    }
    settings?.let { open ->
        ModalPage(stringResource(open.title), { settings = null }, R.string.close) {
            when (open) {
                Sheet.APP -> LanguageRow()
                Sheet.SHOT -> {
                    SizeRow("shot_size")
                    FolderRow(SaveFolder.SHOT)
                }
                Sheet.RECORD -> {
                    RecordOptions()
                    FolderRow(SaveFolder.RECORD)
                }
                Sheet.LOG -> LogExport()
            }
        }
    }
}

/** The names option, with a link to the gallery that reads them. The controller goes right to the link. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NamesRow() {
    val on = Prefs.flag("capture_info", true)
    val links = LocalUriHandler.current
    val row = remember { FocusRequester() }
    val link = remember { FocusRequester() }
    var linkFocused by remember { mutableStateOf(false) }
    Cell({ Prefs.set("capture_info", !on) }, Modifier.fillMaxWidth().height(48.dp).focusRequester(row).focusProperties { right = link }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.capture_info), fontSize = 14.sp)
            val (before, after) = stringResource(R.string.capture_info_for, "|").split('|')
            // a plain space at the end of a text takes no width
            Text(before.replace(' ', '\u00A0'), fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
            Text(
                "thor-gallery", fontSize = 14.sp, color = Accent, textDecoration = TextDecoration.Underline,
                // the ring is drawn outside, so the link stays spaced like the words around it
                modifier = Modifier.drawBehind {
                    val out = 2.dp.toPx()
                    if (linkFocused) drawRoundRect(
                        Accent, Offset(-out, 0f), Size(size.width + 2 * out, size.height), CornerRadius(8.dp.toPx()), Stroke(2.dp.toPx()),
                    )
                }
                    .focusRequester(link).focusProperties { left = row }.onFocusChanged { linkFocused = it.isFocused }
                    .clickable { runCatching { links.openUri(GALLERY) } }.padding(vertical = 8.dp),
            )
            Text(after, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            Text(stringResource(if (on) R.string.on else R.string.off), fontSize = 13.sp, color = if (on) Accent else Text2)
        }
    }
}

/** One side of the page: its settings button and the combos of its [actions]. */
@Composable
private fun Block(title: Int, actions: List<Action>, modifier: Modifier, onSettings: () -> Unit, onAssign: (Action) -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Panel).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Cell(onSettings, Modifier.size(40.dp)) { Icon(Icons.Filled.Settings, stringResource(R.string.settings), Modifier.size(20.dp)) }
        }
        val combos = Combos.all()
        actions.forEach { action ->
            // a long name or a large font makes the row taller instead of cutting the text off
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Cell({ if (CaptureService.instance != null) onAssign(action) }, Modifier.weight(1f).heightIn(min = 48.dp)) {
                    val combo = combos[action]
                    val label = when {
                        combo == null -> stringResource(R.string.combo_none)
                        combo.press == Press.ONCE -> combo.label
                        else -> "${combo.label} · ${stringResource(combo.press.title)}"
                    }
                    NameValue(
                        { Text(stringResource(action.title), fontSize = 13.sp) },
                        { Text(label, fontSize = 13.sp, color = if (combo != null) Accent else Text2) },
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    )
                }
                Cell({ Combos.set(action, null) }, Modifier.width(60.dp).fillMaxHeight()) {
                    Text(stringResource(R.string.combo_clear), fontSize = 13.sp)
                }
            }
        }
    }
}

/** A round i that shows [text] in a bubble under it. */
@Composable
private fun Help(text: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        Cell({ open = !open }, Modifier.size(40.dp)) { Icon(Icons.Outlined.Info, stringResource(R.string.help), Modifier.size(22.dp)) }
        if (open) {
            val below = with(LocalDensity.current) { 46.dp.roundToPx() }
            Popup(Alignment.TopEnd, IntOffset(0, below), { open = false }, PopupProperties(focusable = true)) {
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.widthIn(max = 420.dp).clip(shape).background(Panel).border(1.dp, Text2, shape).padding(14.dp)) {
                    Markdown(text)
                }
            }
        }
    }
}

@Composable
private fun ModalPage(title: String, close: () -> Unit, button: Int = R.string.combo_cancel, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = close)
    CaptureTheme(dim = true) { Modal(title, close, button, content) }
}

/** First how to press it, then the buttons themselves. */
@Composable
private fun ComboRecorder(action: Action, close: () -> Unit) {
    var press by remember { mutableStateOf<Press?>(null) }
    // a stopped page no longer recomposes, so the effects below would keep every button
    On(Lifecycle.Event.ON_STOP) {
        CaptureService.instance?.engine?.record(done = null)
        close()
    }
    press?.let { chosen ->
        DisposableEffect(chosen) {
            CaptureService.instance?.engine?.record(chosen.minimum) { buttons ->
                if (buttons != null) Combos.set(action, Combo(buttons, chosen))
                close()
            }
            onDispose { CaptureService.instance?.engine?.record(done = null) }
        }
        LaunchedEffect(chosen) {
            delay(10_000)
            close()
        }
    }
    ModalPage(stringResource(action.title), close) {
        val chosen = press
        if (chosen == null) {
            Text(stringResource(R.string.press_pick), fontSize = 14.sp)
            val focus = remember { FocusRequester() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Press.entries.forEach {
                    val modifier = Modifier.weight(1f)
                    Choice(stringResource(it.title), false, if (it == Press.ONCE) modifier.focusRequester(focus) else modifier) { press = it }
                }
            }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        } else {
            Text(stringResource(if (chosen == Press.ONCE) R.string.combo_press else R.string.combo_press_any), fontSize = 14.sp)
        }
    }
}

@Composable
private fun On(event: Lifecycle.Event, action: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(action)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, happened -> if (happened == event) latest() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** What is missing for the app to be in service, and the way to turn it on. */
@Composable
private fun Guide(running: Boolean, access: Boolean, shell: Shell.State, changed: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!running) Text(stringResource(R.string.guide_access), fontSize = 14.sp)
        if (!running) {
            Cell({
                if (!access) context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                else thread {
                    enable(context.applicationContext)
                    changed()
                }
            }, Modifier.fillMaxWidth().height(48.dp)) {
                Text(stringResource(if (access) R.string.status_enable else R.string.open_accessibility), fontSize = 14.sp)
            }
        }
        if (!access) {
            if (IS_THOR) Text(stringResource(R.string.guide_root), fontSize = 14.sp)
            ShellGuide(shell)
        }
    }
}

/** The next step towards recording through Shizuku. */
@Composable
private fun ShellGuide(shell: Shell.State) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    fun open() = context.packageManager.getLaunchIntentForPackage(Shell.APP)?.let(context::startActivity)
    val (text, button) = when (shell) {
        Shell.State.MISSING -> R.string.guide_shizuku_missing to R.string.shizuku_install
        Shell.State.STOPPED -> R.string.guide_shizuku_stopped to R.string.shizuku_open
        else -> R.string.guide_shizuku_allow to R.string.shizuku_allow
    }
    Text(stringResource(text), fontSize = 14.sp)
    Cell({
        runCatching {
            when {
                shell == Shell.State.MISSING -> links.openUri(SHIZUKU)
                // once refused for good, Shizuku asks no more: only its own list can allow it
                shell == Shell.State.STOPPED || Shizuku.shouldShowRequestPermissionRationale() -> open()
                else -> Shizuku.requestPermission(0)
            }
        }
    }, Modifier.fillMaxWidth().height(48.dp)) {
        Text(stringResource(button), fontSize = 14.sp)
    }
}

/** A warning, outlined so that it does not read as one of the blocks below. */
@Composable
private fun Notice(text: String) {
    val shape = RoundedCornerShape(10.dp)
    Text(
        text, fontSize = 14.sp, color = Accent,
        modifier = Modifier.fillMaxWidth().background(Accent.copy(alpha = 0.1f), shape).border(1.dp, Accent, shape).padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun FolderRow(folder: SaveFolder) {
    var rejected by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val id = uri.takeIf { it.authority == STORAGE }?.let(DocumentsContract::getTreeDocumentId)
            rejected = id == null || !folder.accepts(id)
            if (!rejected) folder.picked = id!!
        }
    }
    SettingRow(stringResource(R.string.save_folder)) {
        Cell({ picker.launch(DocumentsContract.buildDocumentUri(STORAGE, folder.picked)) }, Modifier.weight(1f, fill = false).then(SettingButton)) {
            Text(SaveFolder.label(folder.picked), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (folder.picked != folder.default) {
            Cell({ folder.picked = folder.default }, SettingButton) { Text(stringResource(R.string.folder_default), fontSize = 13.sp) }
        }
    }
    if (rejected) Text(stringResource(R.string.folder_rejected, folder.roots.joinToString(", ")), fontSize = 12.sp, color = Accent)
}

@Composable
private fun LanguageRow() {
    val locales = LocalContext.current.getSystemService(LocaleManager::class.java)
    val current = if (LocalConfiguration.current.locales[0].language == "ko") "ko" else "en"
    ChoiceRow(stringResource(R.string.language), listOf("en", "ko"), current, { if (it == "ko") "한국어" else "English" }) {
        locales.applicationLocales = LocaleList.forLanguageTags(it)
    }
}

@Composable
private fun LogExport() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Result<String>?>(null) }
    Text(stringResource(R.string.log_about), fontSize = 14.sp)
    Cell({
        saving = true
        scope.launch {
            saved = withContext(Dispatchers.IO) { runCatching { Report.save(context) } }
            saving = false
        }
    }, Modifier.fillMaxWidth().height(48.dp), enabled = !saving) {
        Text(stringResource(R.string.log_save), fontSize = 14.sp)
    }
    saved?.let { result ->
        Text(result.fold({ stringResource(R.string.log_saved, it) }, { stringResource(R.string.log_failed, it.toString()) }), fontSize = 13.sp, color = Accent)
    }
}

private const val TWO_COLUMNS = 720
private const val NOT_THOR_SEEN = "not_thor_seen"
val IS_THOR = Build.MANUFACTURER.equals("AYN", ignoreCase = true) && Build.MODEL.contains("Thor", ignoreCase = true)

/** The button with the maker's mark, on a device where combos can use it. */
private val MARK = if (IS_THOR) Button.AYN else Button.ANBERNIC.takeIf { Build.MODEL == "RG DDS" }
private const val STORAGE = "com.android.externalstorage.documents"
private const val SHIZUKU = "https://shizuku.rikka.app/download/"
private const val GALLERY = "https://github.com/yizerah/thor-gallery"
private const val SERVICES = "enabled_accessibility_services"

private fun enable(context: Context) {
    // other services stay: the list is read directly, so a failed read cannot wipe it
    val mine = ComponentName(context, CaptureService::class.java).flattenToString()
    val current = android.provider.Settings.Secure.getString(context.contentResolver, SERVICES).orEmpty().split(':').filter { it.isNotBlank() && it != mine }
    val next = (current + mine).joinToString(":")
    if ('\'' !in next) Access.exec("settings put secure $SERVICES '$next'; settings put secure accessibility_enabled 1")
}
