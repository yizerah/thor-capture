package app.thor.capture

import app.thor.capture.core.Prefs

enum class Button(val label: String) {
    HOME("Home"), BACK("Back"), A("A"), B("B"), X("X"), Y("Y"), L1("L1"), R1("R1"), L2("L2"), R2("R2"),
    L3("L3"), R3("R3"), SELECT("Select"), START("Start"), AYN("AYN"), ANBERNIC("Anbernic");

    val system get() = this == HOME || this == BACK || this == AYN
}

enum class Target(val title: Int) { BOTH(R.string.both), TOP(R.string.top), BOTTOM(R.string.bottom) }

enum class Action(val title: Int) {
    SHOT(R.string.act_shot), SHOT_TOP(R.string.act_shot_top), SHOT_BOTTOM(R.string.act_shot_bottom),
    RECORD(R.string.act_record), RECORD_BOTH(R.string.act_record_both), RECORD_TOP(R.string.act_record_top),
    RECORD_BOTTOM(R.string.act_record_bottom),
}

/** [taps] is how many presses in a row it takes; a long press has none. */
enum class Press(val title: Int, val taps: Int) {
    ONCE(R.string.press_once, 1), DOUBLE(R.string.press_double, 2), TRIPLE(R.string.press_triple, 3), LONG(R.string.press_long, 0);

    /** One button pressed once would take that button from every game. */
    val minimum get() = if (this == ONCE) 2 else 1
}

/** [buttons] held together, pressed as [press] says. */
data class Combo(val buttons: Set<Button>, val press: Press = Press.ONCE) {
    val label get() = buttons.joinToString(" + ") { it.label }
}

/** One combo per action, at most. */
object Combos {
    fun all(): Map<Action, Combo> = Action.entries.mapNotNull { action ->
        decode(Prefs.text("combo_$action", ""))?.let { action to it }
    }.toMap()

    /** Saves [combo] for [action]; any other action with the same buttons and press loses it. */
    fun set(action: Action, combo: Combo?) {
        if (combo != null) all().filterValues { it == combo }.keys.forEach { Prefs.set("combo_$it", "") }
        Prefs.set("combo_$action", combo?.let(::encode).orEmpty())
    }

    fun encode(combo: Combo) = combo.buttons.joinToString(",") + ":" + combo.press

    fun decode(text: String): Combo? = runCatching {
        val press = Press.valueOf(text.substringAfter(':', Press.ONCE.name))
        val buttons = text.substringBefore(':').split(',').map(Button::valueOf).toSet()
        Combo(buttons, press).takeIf { buttons.size >= press.minimum }
    }.getOrNull()
}
