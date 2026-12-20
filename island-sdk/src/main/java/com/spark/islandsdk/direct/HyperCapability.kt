package com.spark.islandsdk.direct

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings

/**
 * 小米澎湃 OS 3+ 超级岛能力与焦点通知权限探测器。
 */
object HyperCapability {

    private const val FOCUS_PROTOCOL_SETTING = "notification_focus_protocol"
    private const val PROP_ISLAND_FEATURE = "persist.sys.feature.island"
    private const val FOCUS_PERMISSION_URI = "content://miui.statusbar.notification.public"

    /** 是否为小米 / Redmi / POCO 设备。 */
    fun isXiaomiFamily(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
    ): Boolean = manufacturer.equals("Xiaomi", ignoreCase = true) ||
        brand.equals("Xiaomi", ignoreCase = true) ||
        brand.equals("Redmi", ignoreCase = true) ||
        brand.equals("POCO", ignoreCase = true)

    /** 查询焦点通知协议版本（HyperOS 3 超级岛 >= 3）。 */
    fun getFocusProtocolVersion(context: Context): Int = runCatching {
        Settings.System.getInt(context.contentResolver, FOCUS_PROTOCOL_SETTING, 0)
    }.getOrDefault(0)

    /** 当前设备是否支持澎湃超级岛（OS3+）。 */
    fun isSupported(context: Context): Boolean {
        if (getFocusProtocolVersion(context) >= 3) return true
        if (systemPropertyBoolean(PROP_ISLAND_FEATURE, false)) return true
        return isXiaomiFamily() &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isHyperOs3OrAbove()
    }

    /** 查询当前应用是否已授予小米焦点通知权限（超级岛必需）。 */
    fun hasFocusPermission(context: Context): Boolean = runCatching {
        val uri = Uri.parse(FOCUS_PERMISSION_URI)
        val extras = Bundle().apply { putString("package", context.packageName) }
        val result = context.contentResolver.call(uri, "canShowFocus", null, extras)
        result?.getBoolean("canShowFocus", false) == true
    }.getOrDefault(false)

    /** 打开小米应用权限页以开启「焦点通知」权限，失败时回退到系统通知设置。 */
    fun openFocusPermissionSettings(context: Context) {
        val miui = Intent("miui.intent.action.APP_PERM_EDITOR")
            .putExtra("extra_pkgname", context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(miui) }
            .onFailure { runCatching { context.startActivity(fallback) } }
    }

    internal fun majorVersionOf(raw: String): Int =
        Regex("""(?:^|\D)(\d{1,2})(?:\.|$)""").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

    private fun isHyperOs3OrAbove(): Boolean {
        val versions = listOf("ro.mi.os.version", "ro.mi.os.version.name")
            .mapNotNull { systemProperty(it) }
        return versions.any { majorVersionOf(it) >= 3 }
    }

    private fun systemProperty(key: String): String? = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val get = clazz.getMethod("get", String::class.java)
        (get.invoke(null, key) as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "unknown" }
    }.getOrNull()

    private fun systemPropertyBoolean(key: String, default: Boolean): Boolean = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val getBoolean = clazz.getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
        (getBoolean.invoke(null, key, default) as? Boolean) ?: default
    }.getOrDefault(default)
}
