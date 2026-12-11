package com.nfcgo.app.nfc.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo

/** 已安装的桌面应用（用于“打开应用 / 应用捷径”记录）。 */
data class AppEntry(val label: String, val pkg: String)

object InstalledApps {

    /** 查询所有可启动的应用，按名称排序。 */
    fun launchable(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                AppEntry(label, pkg)
            }
            .distinctBy { it.pkg }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
    }

    /** 该包名是否已安装且可启动。 */
    fun isInstalled(context: Context, pkg: String): Boolean {
        val pm = context.packageManager
        return runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
    }

    fun labelOf(context: Context, pkg: String): String? {
        val pm = context.packageManager
        return runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrNull()
    }
}
