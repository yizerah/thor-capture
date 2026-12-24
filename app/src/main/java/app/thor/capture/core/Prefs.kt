package app.thor.capture.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf

object Prefs {
    private lateinit var store: SharedPreferences

    /** Bumped on every write so composables that read a setting recompose. */
    private val version = mutableIntStateOf(0)

    fun init(ctx: Context) {
        store = ctx.applicationContext.getSharedPreferences("capture", Context.MODE_PRIVATE)
    }

    fun flag(key: String, default: Boolean): Boolean {
        version.intValue
        return store.getBoolean(key, default)
    }

    fun text(key: String, default: String): String {
        version.intValue
        return store.getString(key, default) ?: default
    }

    fun all(): Map<String, *> = store.all

    fun set(key: String, value: Boolean) = edit { putBoolean(key, value) }

    /** [now]: on disk before this returns. */
    fun set(key: String, value: String, now: Boolean = false) = edit(now) { putString(key, value) }

    private fun edit(now: Boolean = false, change: SharedPreferences.Editor.() -> Unit) {
        store.edit().apply(change).run { if (now) commit() else apply() }
        version.intValue++
    }
}
