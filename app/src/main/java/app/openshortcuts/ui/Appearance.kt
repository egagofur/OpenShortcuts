package app.openshortcuts.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Light, dark, or whatever the phone says. */
enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

/**
 * User's look settings, kept in SharedPreferences. Observed by Compose, so changing them
 * repaints the whole app straight away.
 */
object Appearance {
    private var prefs: SharedPreferences? = null

    var mode by mutableStateOf(ThemeMode.System)
        private set

    /** Full Liquid Glass: cards and settings groups refract what is behind them. */
    var glass by mutableStateOf(false)
        private set

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        prefs = p
        mode = ThemeMode.entries.firstOrNull { it.name == p.getString("mode", null) } ?: ThemeMode.System
        glass = p.getBoolean("glass", false)
    }

    fun pickMode(m: ThemeMode) {
        mode = m
        prefs?.edit()?.putString("mode", m.name)?.apply()
    }

    fun pickGlass(on: Boolean) {
        glass = on
        prefs?.edit()?.putBoolean("glass", on)?.apply()
    }
}
