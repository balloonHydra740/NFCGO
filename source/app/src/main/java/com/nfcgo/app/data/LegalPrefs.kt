package com.nfcgo.app.data

import android.content.Context

/** 首次启动的使用条款/许可证同意状态（按版本号记录，条款更新后会重新弹出）。 */
object LegalPrefs {

    const val TERMS_VERSION = 1
    private const val FILE = "legal"
    private const val KEY = "accepted_terms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun accepted(context: Context): Boolean =
        prefs(context).getInt(KEY, 0) >= TERMS_VERSION

    fun accept(context: Context) {
        prefs(context).edit().putInt(KEY, TERMS_VERSION).apply()
    }

    fun reset(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }
}
