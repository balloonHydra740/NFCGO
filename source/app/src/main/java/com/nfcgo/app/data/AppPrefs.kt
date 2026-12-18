package com.nfcgo.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 设置项偏好（主题色、深色模式、写入工坊建议显示）。
 * 使用 Compose state 持有，设置页修改后界面即时生效，同时落盘 SharedPreferences。
 */
object AppPrefs {

    private const val FILE = "app_prefs"
    private const val K_THEME = "theme_color"
    private const val K_DARK = "dark_mode"
    private const val K_CLONE_SUGGEST = "show_clone_suggestion"

    /** 主题色 key（default/green/cyan/pink/amber/violet）。 */
    var themeColor by mutableStateOf("default")
        private set

    /** 深色模式：0=跟随系统，1=浅色，2=深色。 */
    var darkMode by mutableStateOf(0)
        private set

    /** 写入工坊首页是否显示「复制 / 克隆已有卡片」建议区。 */
    var showCloneSuggestion by mutableStateOf(true)
        private set

    private var inited = false

    fun init(context: Context) {
        if (inited) return
        inited = true
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        themeColor = p.getString(K_THEME, "default") ?: "default"
        darkMode = p.getInt(K_DARK, 0).coerceIn(0, 2)
        showCloneSuggestion = p.getBoolean(K_CLONE_SUGGEST, true)
    }

    fun setThemeColor(context: Context, key: String) {
        themeColor = key
        prefs(context).edit().putString(K_THEME, key).apply()
    }

    fun setDarkMode(context: Context, mode: Int) {
        darkMode = mode.coerceIn(0, 2)
        prefs(context).edit().putInt(K_DARK, darkMode).apply()
    }

    fun setShowCloneSuggestion(context: Context, show: Boolean) {
        showCloneSuggestion = show
        prefs(context).edit().putBoolean(K_CLONE_SUGGEST, show).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
