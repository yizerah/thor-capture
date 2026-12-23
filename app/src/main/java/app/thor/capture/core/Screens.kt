package app.thor.capture.core

import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

/** Anbernic's RG DS has Android's main display below the other one. */
private val MAIN_IS_BELOW = Build.MODEL == "RG DS"

fun DisplayManager.top(): Int? = if (MAIN_IS_BELOW) second() else Display.DEFAULT_DISPLAY

fun DisplayManager.bottom(): Int? = if (MAIN_IS_BELOW) Display.DEFAULT_DISPLAY else second()

/** The fastest the top screen can run, whatever it runs at now. */
fun DisplayManager.topMaxHz(): Float = top()?.let(::getDisplay)?.supportedModes?.maxOf { it.refreshRate } ?: 60f

private fun DisplayManager.second(): Int? {
    val others = displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
    return (others.firstOrNull { it.flags and Display.FLAG_PRESENTATION != 0 } ?: others.firstOrNull())?.displayId
}
