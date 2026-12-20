package app.thor.capture.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper

/** This context in the language picked for the app: a service's windows do not follow it by themselves. */
fun Context.inAppLanguage(): Context {
    val locales = getSystemService(LocaleManager::class.java).applicationLocales
    if (locales.isEmpty) return this
    return ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault).apply {
        // zero: an empty Configuration would otherwise reset the font size
        applyOverrideConfiguration(Configuration().apply { fontScale = 0f; setLocales(locales) })
    }
}
