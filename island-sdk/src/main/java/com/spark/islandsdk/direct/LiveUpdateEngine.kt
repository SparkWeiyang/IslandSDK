package com.spark.islandsdk.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.spark.islandsdk.IslandChannel
import com.spark.islandsdk.IslandRequest
import com.spark.islandsdk.IslandResult
import com.spark.islandsdk.IslandScene
import com.spark.islandsdk.IslandStatus
import java.util.concurrent.ConcurrentHashMap

/**
 * 第一部分（直发上岛）—— Android 16+ 标准 Live Update 引擎。
 *
 * - Android 16（API 36 / Baklava）及以上：使用 `POST_PROMOTED_NOTIFICATIONS`、`Notification.ProgressStyle`、
 *   `setRequestPromotedOngoing(true)` 与 `android.title.capsule` 胶囊短文本直接发实况通知。
 * - Android 16 以下：自动降级为标准持续通知（带进度条/交互按钮），返回 [IslandStatus.FALLBACK_POSTED]。
 */
object LiveUpdateEngine {

    const val CHANNEL_ID = "island_sdk_live_update"
    private const val CHANNEL_NAME = "实况通知 (Live Update)"
    private const val PERMISSION_POST_PROMOTED = "android.permission.POST_PROMOTED_NOTIFICATIONS"
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val EXTRA_TITLE_CAPSULE = "android.title.capsule"
    private const val BASE_NOTIFICATION_ID = 41_000

    private val sessionNotificationIds = ConcurrentHashMap<String, Int>()
    private val activeSessions = ConcurrentHashMap.newKeySet<String>()

    /** 当前系统是否支持 Android 16+ 标准 Live Update。 */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36

    /** 是否具备系统通知权限。 */
    fun areNotificationsEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled()
    }

    /** Android 16+ 是否已授予实况通知提升权限（POST_PROMOTED_NOTIFICATIONS / canPostPromotedNotifications）。 */
    fun hasPromotedPermission(context: Context): Boolean {
        if (!isSupported()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        val canPromote = runCatching {
            val method = NotificationManager::class.java.getMethod("canPostPromotedNotifications")
            method.invoke(manager) as? Boolean
        }.getOrNull()
        if (canPromote != null) return canPromote
        return context.checkSelfPermission(PERMISSION_POST_PROMOTED) == PackageManager.PERMISSION_GRANTED
    }

    /** 打开系统实况通知（Promoted Notifications）授权页面，失败时回退到应用通知设置页。 */
    fun openPromotedNotificationSettings(context: Context) {
        val promoted = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(promoted) }
            .onFailure { runCatching { context.startActivity(fallback) } }
    }

    fun show(context: Context, request: IslandRequest): IslandResult {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(NotificationManager::class.java)
            ?: return IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.LIVE_UPDATE,
                sessionId = request.sessionId,
                message = "NotificationManager 不可用",
                errorCode = "NO_NOTIFICATION_MANAGER",
            )

        if (!manager.areNotificationsEnabled()) {
            return IslandResult(
                ok = false,
                status = IslandStatus.PERMISSION_REQUIRED,
                channelUsed = IslandChannel.LIVE_UPDATE,
                sessionId = request.sessionId,
                message = "应用通知权限未开启",
                errorCode = "NOTIFICATION_DISABLED",
            )
        }

        ensureChannel(manager)
        val notificationId = notificationIdFor(request.sessionId)
        val wasActive = activeSessions.contains(request.sessionId)
        val promotedMode = isSupported()

        val notification = buildNotification(appContext, request, promotedMode)
        return runCatching {
            manager.notify(notificationId, notification)
            activeSessions.add(request.sessionId)
            val status = when {
                !promotedMode -> IslandStatus.FALLBACK_POSTED
                wasActive -> IslandStatus.UPDATED
                else -> IslandStatus.POSTED
            }
            val msg = when {
                !promotedMode -> "当前系统低于 Android 16，已降级为标准持续通知"
                !hasPromotedPermission(appContext) -> "已发送 Live Update（提示：未授予实况通知提升权限，可能仅显示在通知栏）"
                wasActive -> "Live Update 已更新"
                else -> "Live Update 已上岛"
            }
            IslandResult(
                ok = true,
                status = status,
                channelUsed = IslandChannel.LIVE_UPDATE,
                sessionId = request.sessionId,
                message = msg,
            )
        }.getOrElse { err ->
            IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.LIVE_UPDATE,
                sessionId = request.sessionId,
                message = err.message ?: "Live Update 发送失败",
                errorCode = "NOTIFY_FAILED",
            )
        }
    }

    fun dismiss(context: Context, sessionId: String): IslandResult {
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java)
        val id = sessionNotificationIds[sessionId] ?: notificationIdFor(sessionId)
        manager?.cancel(id)
        activeSessions.remove(sessionId)
        return IslandResult(
            ok = true,
            status = IslandStatus.DISMISSED,
            channelUsed = IslandChannel.LIVE_UPDATE,
            sessionId = sessionId,
            message = "Live Update 已撤回",
        )
    }

    fun dismissAll(context: Context): List<IslandResult> =
        activeSessions.toList().map { dismiss(context, it) }

    private fun buildNotification(
        context: Context,
        request: IslandRequest,
        promotedMode: Boolean,
    ): Notification {
        val shortText = request.resolvedShortText()
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(request.title.trim())
            .setContentText(request.body.trim().ifEmpty { shortText })
            .setOngoing(!request.isTransient)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(
                when (request.scene) {
                    IslandScene.NAVIGATION -> Notification.CATEGORY_NAVIGATION
                    IslandScene.PROGRESS -> Notification.CATEGORY_PROGRESS
                    IslandScene.MESSAGE -> Notification.CATEGORY_MESSAGE
                    else -> Notification.CATEGORY_STATUS
                },
            )

        val smallIcon = request.smallIcon
            ?: if (request.smallIconRes != 0) Icon.createWithResource(context, request.smallIconRes)
            else if (context.applicationInfo.icon != 0) Icon.createWithResource(context, context.applicationInfo.icon)
            else null
        if (smallIcon != null) {
            builder.setSmallIcon(smallIcon)
        }

        request.accentColor?.let { builder.setColor(it) }
        request.contentIntent?.let { builder.setContentIntent(it) }
        request.dismissIntent?.let { builder.setDeleteIntent(it) }
        if (request.timeoutMs > 0L) {
            builder.setTimeoutAfter(request.timeoutMs)
        }

        request.actions.take(2).forEach { action ->
            val icon = action.icon ?: smallIcon
            val nb = Notification.Action.Builder(icon, action.label, action.pendingIntent)
            builder.addAction(nb.build())
        }

        val progress = request.resolvedProgress()
        val progressMax = request.resolvedProgressMax()

        if (promotedMode) {
            // Android 16+ Promoted Ongoing + Capsule short text
            val extras = Bundle().apply {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                putString(EXTRA_TITLE_CAPSULE, shortText)
            }
            builder.addExtras(extras)
            runCatching {
                builder.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
            }
            runCatching {
                builder.javaClass.getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, shortText)
            }
            if (progress != null || request.scene == IslandScene.PROGRESS || request.scene == IslandScene.NAVIGATION) {
                val pct = if (progress != null) ((progress * 100L) / progressMax).toInt().coerceIn(0, 100) else 0
                applyProgressStyleApi36(builder, pct, smallIcon)
            }
        } else if (progress != null) {
            builder.setProgress(progressMax, progress, false)
        }

        return builder.build()
    }

    private fun applyProgressStyleApi36(
        builder: Notification.Builder,
        percent: Int,
        trackerIcon: Icon?,
    ) {
        if (Build.VERSION.SDK_INT < 36) return
        runCatching {
            val styleClass = Class.forName("android.app.Notification\$ProgressStyle")
            val style = styleClass.getDeclaredConstructor().newInstance()
            runCatching {
                styleClass.getMethod("setStyledByProgress", Boolean::class.javaPrimitiveType)
                    .invoke(style, false)
            }
            runCatching {
                styleClass.getMethod("setProgress", Int::class.javaPrimitiveType)
                    .invoke(style, percent)
            }
            if (trackerIcon != null) {
                runCatching {
                    styleClass.getMethod("setProgressTrackerIcon", Icon::class.java)
                        .invoke(style, trackerIcon)
                }
            }
            builder.setStyle(style as Notification.Style)
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun notificationIdFor(sessionId: String): Int =
        sessionNotificationIds.computeIfAbsent(sessionId) { key ->
            BASE_NOTIFICATION_ID + (key.hashCode() and 0x0FFF)
        }
}
