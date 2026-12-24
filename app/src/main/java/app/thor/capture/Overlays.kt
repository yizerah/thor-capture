package app.thor.capture

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.thor.capture.core.Access
import app.thor.capture.core.Journal
import app.thor.capture.core.bottom
import app.thor.capture.core.inAppLanguage
import app.thor.capture.ui.CaptureTheme
import app.thor.capture.ui.NotConfirm
import app.thor.capture.ui.RecordPicker
import kotlin.concurrent.thread

/** Compose needs these outside an activity. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    init {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

private class Window(val view: View, val manager: WindowManager) {
    fun remove() {
        runCatching { manager.removeViewImmediate(view) }
    }
}

/** Accessibility-overlay windows: messages, the shutter flash and the record picker. */
class Overlays(private val service: CaptureService) {
    private val main = Handler(Looper.getMainLooper())
    private var pill: Window? = null
    private var picker: Window? = null
    private var owner: OverlayOwner? = null
    private var opening = false

    val pickerOpen get() = opening || picker != null

    private fun attach(display: Int, width: Int, height: Int, flags: Int, build: (android.content.Context) -> View): Window? {
        val screen = service.getSystemService(DisplayManager::class.java).getDisplay(display) ?: return null
        val context = service.createDisplayContext(screen).createWindowContext(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val manager = context.getSystemService(WindowManager::class.java)
        val view = build(context)
        val params = LayoutParams(width, height, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        if (width == LayoutParams.WRAP_CONTENT) params.y = 48
        return runCatching { manager.addView(view, params) }
            .onFailure { Journal.note("overlay on display $display", it) }.map { Window(view, manager) }.getOrNull()
    }

    /** Shown on the bottom screen when there is one, unless [display] says otherwise. */
    fun pill(text: String, display: Int? = null) {
        main.post {
            hidePill()
            val id = display ?: service.getSystemService(DisplayManager::class.java).bottom() ?: Display.DEFAULT_DISPLAY
            val shown = attach(
                id, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
            ) { context ->
                val dp = context.resources.displayMetrics.density
                TextView(context).apply {
                    this.text = text
                    textSize = 14f
                    setTextColor(Color.parseColor("#ECEEF1"))
                    setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F21B1F24"))
                        cornerRadius = 24 * dp
                    }
                }
            }
            pill = shown
            main.postDelayed({ if (pill === shown) hidePill() }, 2200L * text.lines().size)
        }
    }

    /** True when there was a message on screen. Main thread. */
    fun hidePill(): Boolean {
        val shown = pill ?: return false
        shown.remove()
        pill = null
        return true
    }

    fun flash(display: Int) {
        val shown = attach(
            display, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        ) { View(it).apply { setBackgroundColor(Color.WHITE); alpha = 0.55f } } ?: return
        shown.view.animate().alpha(0f).setDuration(260)
        // a cancelled fade has no end action
        main.postDelayed({ shown.remove() }, 300)
    }

    /** Opens on the screen that has the controller, so its buttons drive the picker. */
    fun openPicker() {
        opening = true
        thread {
            val focused = Access.exec("dumpsys input | grep -m1 FocusedDisplayId")?.substringAfter(':')?.trim()?.toIntOrNull()
            main.post {
                if (opening) showPicker(focused ?: Display.DEFAULT_DISPLAY)
                opening = false
            }
        }
    }

    private fun showPicker(display: Int) {
        val owner = OverlayOwner()
        picker = attach(display, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.FLAG_LAYOUT_IN_SCREEN) { context ->
            val page = ComposeView(context.inAppLanguage()).apply {
                setContent {
                    CaptureTheme(dim = true) {
                        RecordPicker(onClose = ::closePicker) { target ->
                            closePicker()
                            // let the picker leave the screen before it is recorded
                            main.postDelayed({ service.capture.start(target) }, 300)
                        }
                    }
                }
            }
            object : FrameLayout(context) {
                private val pressed = HashSet<Int>()

                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) pressed += event.keyCode
                    // still held from the combo that opened the picker
                    if (event.keyCode !in pressed) return true
                    return event.keyCode in NotConfirm || super.dispatchKeyEvent(event)
                }
            }.apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                addView(page)
            }
        }
        this.owner = owner
    }

    fun closePicker() {
        opening = false
        picker?.remove()
        picker = null
        owner?.destroy()
        owner = null
    }

    fun clear() {
        hidePill()
        closePicker()
    }
}
