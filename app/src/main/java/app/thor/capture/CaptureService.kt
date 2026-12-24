package app.thor.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.mutableStateOf
import app.thor.capture.core.Access
import app.thor.capture.core.Journal
import app.thor.capture.core.Prefs
import app.thor.capture.core.inAppLanguage
import kotlin.concurrent.thread
import rikka.shizuku.Shizuku

/** Receives button presses for the combos. It asks for no window events, so nothing is watched in the background. */
class CaptureService : AccessibilityService() {
    lateinit var overlays: Overlays
        private set
    lateinit var capture: Capture
        private set

    private val main = Handler(Looper.getMainLooper())

    val engine = Engine(
        combos = Combos::all,
        run = ::perform,
        replay = ::replay,
        ownsSystem = { !otherToolRunning(this) && (it != Button.AYN || Access.hasRoot) },
        after = { delay, block ->
            val task = Runnable(block)
            main.postDelayed(task, delay)
            val cancel = { main.removeCallbacks(task) }
            cancel
        },
    )

    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
        Journal.init(this)
        Access.init(this)
        Prefs.init(this)
        Journal.note("service on")
        overlays = Overlays(this)
        capture = Capture(this)
        capture.recover()
        if (IS_THOR) thread { Access.level() }
        Shizuku.addBinderReceivedListener(shizukuCame)
        registerReceiver(stopRecording, IntentFilter(Capture.STOP), Context.RECEIVER_NOT_EXPORTED)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        getSystemService(InputManager::class.java).registerInputDeviceListener(pads, main)
        instance = this
        running.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            Journal.note("service off")
            instance = null
            running.value = false
            capture.stop()
            engine.reset()
            overlays.clear()
            getSystemService(InputManager::class.java).unregisterInputDeviceListener(pads)
            Shizuku.removeBinderReceivedListener(shizukuCame)
            unregisterReceiver(stopRecording)
            unregisterReceiver(screenOff)
        }
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {}

    override fun onInterrupt() {}

    /** Without root, what a cut-off recording left behind can only be put right once Shizuku is there. */
    private val shizukuCame = Shizuku.OnBinderReceivedListener { if (capture.recording == null) capture.recover() }

    private val stopRecording = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = capture.stop()
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            engine.reset()
            overlays.closePicker()
        }
    }

    /** A pad that goes away never lets its buttons up. */
    private val pads = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {}
        override fun onInputDeviceChanged(deviceId: Int) {}
        override fun onInputDeviceRemoved(deviceId: Int) = engine.reset()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val button = button(event)
        noteFirst(event, button)
        if (button == null) return false
        if (event.action == KeyEvent.ACTION_UP) return engine.up(button)
        return if (event.repeatCount > 0) engine.consumed(button) else engine.down(button)
    }

    private val pressed = HashSet<Triple<Int, Int, Int>>()

    /** The first press of each key and the button it was taken for: an untried device may report another one. Never what is typed. */
    private fun noteFirst(event: KeyEvent, button: Button?) {
        if (!pressed.add(Triple(event.deviceId, event.keyCode, event.scanCode)) || event.isPrintingKey) return
        Journal.note("${KeyEvent.keyCodeToString(event.keyCode)}, scan code ${event.scanCode}, from ${event.device?.name}: ${button ?: "not used"}")
    }

    private fun button(event: KeyEvent): Button? {
        val device = event.device ?: return null
        if (device.isVirtual) return null
        // only the controller's Home and Back count
        val pad = device.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD
        // AYN's and Retroid's Xbox layouts report face buttons by position: swap them back to what is printed
        val xbox = device.vendorId == 0x2020 && device.productId == 0x0112 || device.vendorId == 0x2022 && device.productId == 0x3002
        return when (event.keyCode) {
            KeyEvent.KEYCODE_HOME -> if (event.scanCode == 194) Button.AYN.takeIf { IS_THOR } else Button.HOME.takeIf { pad }
            KeyEvent.KEYCODE_BACK -> Button.BACK.takeIf { pad }
            KeyEvent.KEYCODE_BUTTON_A -> if (xbox) Button.B else Button.A
            KeyEvent.KEYCODE_BUTTON_B -> if (xbox) Button.A else Button.B
            KeyEvent.KEYCODE_BUTTON_X -> if (xbox) Button.Y else Button.X
            KeyEvent.KEYCODE_BUTTON_Y -> if (xbox) Button.X else Button.Y
            KeyEvent.KEYCODE_BUTTON_L1 -> Button.L1
            KeyEvent.KEYCODE_BUTTON_R1 -> Button.R1
            KeyEvent.KEYCODE_BUTTON_L2 -> Button.L2
            KeyEvent.KEYCODE_BUTTON_R2 -> Button.R2
            KeyEvent.KEYCODE_BUTTON_THUMBL -> Button.L3
            KeyEvent.KEYCODE_BUTTON_THUMBR -> Button.R3
            KeyEvent.KEYCODE_BUTTON_SELECT -> Button.SELECT
            KeyEvent.KEYCODE_BUTTON_START -> Button.START
            // the button with Anbernic's mark
            KeyEvent.KEYCODE_F10 -> Button.ANBERNIC.takeIf { pad && device.vendorId == 0x484B }
            else -> null
        }
    }

    private fun replay(button: Button, held: Boolean) {
        when (button) {
            Button.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Button.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            else -> thread {
                if (held) aynButton(down = true)
                if (aynButton(down = false) == null) Access.check()
            }
        }
    }

    /** What the system tells AYN's app about its button: held long enough, or let go. Only root may say so. */
    private fun aynButton(down: Boolean) =
        Access.exec("am broadcast -a action.tcc.button.key.event -p com.odin.dualscreen.assistant --ez key_action_down $down --ez key_isLongPress $down")

    fun perform(action: Action) {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        Journal.note("combo $action")
        when (action) {
            Action.SHOT -> capture.screenshot(Target.BOTH)
            Action.SHOT_TOP -> capture.screenshot(Target.TOP)
            Action.SHOT_BOTTOM -> capture.screenshot(Target.BOTTOM)
            Action.RECORD -> when {
                capture.recording != null -> capture.stop()
                overlays.pickerOpen -> overlays.closePicker()
                else -> overlays.openPicker()
            }
            Action.RECORD_TOP -> record(Target.TOP)
            Action.RECORD_BOTTOM -> record(Target.BOTTOM)
            Action.RECORD_BOTH -> record(Target.BOTH)
        }
    }

    private fun record(target: Target) {
        overlays.closePicker()
        capture.toggle(target)
    }

    fun say(text: String) = overlays.pill(text)

    fun say(id: Int) = say(text(id))

    fun text(id: Int, vararg args: Any): String = inAppLanguage().getString(id, *args)

    companion object {
        var instance: CaptureService? = null
            private set
        val running = mutableStateOf(false)

        /** Another button tool that already takes Home, Back and AYN for its own combos. */
        fun otherToolRunning(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return "app.wayfinder" in enabled || "app.thor.tools" in enabled
        }
    }
}
