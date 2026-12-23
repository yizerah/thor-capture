package app.thor.capture

/**
 * Turns button downs and ups into actions. [down] and [up] return true when the key must be swallowed.
 *
 * A combo is a set of buttons held together, in any order. A one-time combo of several buttons swallows the
 * last one; tapped and held combos leave the pad buttons to the game. Home, Back and AYN in any combo are
 * swallowed, and [replay] re-emits them when let go unused — unless [ownsSystem] says that button is not ours to take.
 * AYN has a job of its own for a hold too: [replay] is then told so, while it is still down.
 *
 * [after] runs a block later on the caller's thread and returns its cancel.
 */
class Engine(
    private val combos: () -> Map<Action, Combo>,
    private val run: (Action) -> Unit,
    private val replay: (Button, held: Boolean) -> Unit,
    private val ownsSystem: (Button) -> Boolean,
    private val after: (Long, () -> Unit) -> () -> Unit,
) {
    private val held = LinkedHashSet<Button>()
    private val swallowed = HashSet<Button>()
    /** Home, Back or AYN pressed with nothing else since. */
    private var alone: Button? = null
        set(value) {
            cancelAlone()
            cancelAlone = if (value == Button.AYN) after(AYN_MS) { alone = null; settle(); replay(value, true) } else ({})
            field = value
        }
    private var cancelAlone = {}

    /** The combo whose buttons are all down now, when it has not run yet. */
    private var chord: Set<Button>? = null
    private var slow = false
    private var cancelHold = {}

    /** Taps of one combo, waiting for more. [owed] is re-emitted if they come to nothing. */
    private var series: Set<Button>? = null
    private var taps = 0
    private var owed: Button? = null
    private var cancelGap = {}

    private var record: ((Set<Button>?) -> Unit)? = null
    private var minimum = 2
    private var recorded = emptySet<Button>()

    fun consumed(button: Button) = button in swallowed

    /** Swallows everything until [minimum] or more buttons are let go, or B is pressed alone. */
    fun record(minimum: Int = 2, done: ((Set<Button>?) -> Unit)?) {
        alone = null
        endChord()
        forget()
        this.minimum = minimum
        recorded = emptySet()
        record = done
    }

    fun down(button: Button): Boolean {
        if (!held.add(button)) return button in swallowed
        // whatever is pressed while Home, Back or AYN is down, that hold is no longer a plain tap
        if (held.size > 1) alone = null
        if (record != null) {
            swallowed += button
            recorded = held.toSet()
            return true
        }
        if (series?.contains(button) == false) settle()
        endChord()
        val all = combos()
        val complete = all.values.any { it.buttons == held }
        if (complete) start(held.toSet(), all)
        // Back or AYN over a held game button keeps its own job (RetroArch's Select + Back)
        val gameHeld = !complete && button != Button.HOME && held.any { !it.system }
        val system = button.system && !gameHeld && all.values.any { button in it.buttons } && ownsSystem(button)
        val last = held.size > 1 && all.values.any { it.press == Press.ONCE && it.buttons == held }
        if (!system && !last) return false
        swallowed += button
        if (system && held.size == 1) alone = button
        return true
    }

    fun up(button: Button): Boolean {
        if (!held.remove(button)) return false
        if (record != null) {
            recordRelease()
            return swallowed.remove(button)
        }
        var again = button.takeIf { it == alone }
        if (again != null) alone = null
        val set = chord?.takeIf { button in it }
        if (set != null) {
            endChord()
            if (slow) {
                settle()
                action(set, Press.ONCE)?.let(run)
            } else {
                tap(set, again)
                again = null
            }
        }
        again?.let { replay(it, false) }
        return swallowed.remove(button)
    }

    fun reset() {
        held.clear()
        swallowed.clear()
        alone = null
        endChord()
        forget()
    }

    private fun action(set: Set<Button>, press: Press) =
        combos().entries.firstOrNull { it.value.buttons == set && it.value.press == press }?.key

    private fun start(set: Set<Button>, all: Map<Action, Combo>) {
        val own = all.filterValues { it.buttons == set }
        val only = own.entries.singleOrNull()?.takeIf { it.value.press == Press.ONCE }
        // nothing else these buttons could still become: run at once
        if (only != null && all.values.none { it.buttons.size > set.size && it.buttons.containsAll(set) }) {
            settle()
            run(only.key)
            return
        }
        chord = set
        slow = false
        if (series == set) cancelGap()
        cancelHold = after(LONG_MS) { hold(set) }
    }

    private fun hold(set: Set<Button>) {
        val long = action(set, Press.LONG)
        if (long == null) {
            slow = true
            return
        }
        chord = null
        alone = null
        if (series == set) forget() else settle()
        run(long)
    }

    private fun endChord() {
        cancelHold()
        chord = null
    }

    private fun tap(set: Set<Button>, system: Button?) {
        if (series != set) settle()
        series = set
        taps++
        owed = system ?: owed
        val most = combos().values.filter { it.buttons == set }.maxOfOrNull { it.press.taps } ?: 0
        cancelGap()
        if (taps >= most) settle() else cancelGap = after(GAP_MS) { settle() }
    }

    /** Ends the taps: runs what their number stands for. */
    private fun settle() {
        val set = series ?: return
        val action = combos().entries.firstOrNull { it.value.buttons == set && it.value.press.taps == taps }?.key
        val system = owed
        val count = taps
        forget()
        if (action != null) run(action) else if (system != null) repeat(count) { replay(system, false) }
    }

    private fun forget() {
        cancelGap()
        series = null
        taps = 0
        owed = null
    }

    private fun recordRelease() {
        val set = recorded
        recorded = emptySet()
        val done = record ?: return
        val cancelled = set == setOf(Button.B)
        if (!cancelled && set.size < minimum) return
        record = null
        done(set.takeUnless { cancelled })
    }

    companion object {
        const val LONG_MS = 500L
        /** Leaves time to press the other buttons of a combo. */
        const val AYN_MS = 900L
        const val GAP_MS = 300L
    }
}
