package com.spark.islandsdk.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import com.spark.islandsdk.IslandChannel
import com.spark.islandsdk.IslandRequest
import com.spark.islandsdk.IslandResult
import com.spark.islandsdk.IslandStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 第一部分（直发上岛）—— 小米澎湃 OS 3+ 超级岛引擎。
 *
 * 通过 `miui.focus.param`（Focus V3 JSON）+ `miui.focus.pics` 直接在超级岛展示，
 * 无需安装宿主 App；当设备不支持或未授予焦点通知权限时，按调用方策略返回明确状态或自动回落到 [LiveUpdateEngine]。
 */
object SuperIslandEngine {

    const val CHANNEL_ID = "island_sdk_super_island"
    private const val CHANNEL_NAME = "超级岛通知 (Super Island)"
    private const val EXTRA_FOCUS_PARAM = "miui.focus.param"
    private const val EXTRA_FOCUS_PICS = "miui.focus.pics"
    private const val BASE_NOTIFICATION_ID = 46_000

    private val sequenceGen = AtomicLong(1L)
    private val sessionNotificationIds = ConcurrentHashMap<String, Int>()
    private val activeSessions = ConcurrentHashMap.newKeySet<String>()

    fun show(
        context: Context,
        request: IslandRequest,
        fallbackToLiveUpdate: Boolean = false,
    ): IslandResult {
        val appContext = context.applicationContext
        if (!HyperCapability.isSupported(appContext)) {
            return if (fallbackToLiveUpdate) {
                LiveUpdateEngine.show(appContext, request)
            } else {
                IslandResult(
                    ok = false,
                    status = IslandStatus.NOT_SUPPORTED,
                    channelUsed = IslandChannel.SUPER_ISLAND,
                    sessionId = request.sessionId,
                    message = "当前设备不支持澎湃 OS 3+ 超级岛",
                    errorCode = "SUPER_ISLAND_NOT_SUPPORTED",
                )
            }
        }

        if (!HyperCapability.hasFocusPermission(appContext)) {
            return if (fallbackToLiveUpdate) {
                LiveUpdateEngine.show(appContext, request)
            } else {
                IslandResult(
                    ok = false,
                    status = IslandStatus.PERMISSION_REQUIRED,
                    channelUsed = IslandChannel.SUPER_ISLAND,
                    sessionId = request.sessionId,
                    message = "未授予小米焦点通知权限，请先在应用权限页开启",
                    errorCode = "FOCUS_PERMISSION_REQUIRED",
                )
            }
        }

        val manager = appContext.getSystemService(NotificationManager::class.java)
            ?: return IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.SUPER_ISLAND,
                sessionId = request.sessionId,
                message = "NotificationManager 不可用",
                errorCode = "NO_NOTIFICATION_MANAGER",
            )

        if (!manager.areNotificationsEnabled()) {
            return IslandResult(
                ok = false,
                status = IslandStatus.PERMISSION_REQUIRED,
                channelUsed = IslandChannel.SUPER_ISLAND,
                sessionId = request.sessionId,
                message = "应用通知权限未开启",
                errorCode = "NOTIFICATION_DISABLED",
            )
        }

        ensureChannel(manager)
        val notificationId = notificationIdFor(request.sessionId)
        val wasActive = activeSessions.contains(request.sessionId)
        val seq = sequenceGen.getAndIncrement()

        val smallIcon = request.smallIcon
            ?: if (request.smallIconRes != 0) Icon.createWithResource(appContext, request.smallIconRes)
            else if (appContext.applicationInfo.icon != 0) Icon.createWithResource(appContext, appContext.applicationInfo.icon)
            else null

        val focusJson = HyperFocusV3Builder.buildFocusParamJson(
            request = request,
            sequence = seq,
            firstPost = !wasActive,
            hasIconPic = smallIcon != null,
        )

        val focusExtras = Bundle().apply {
            putString(EXTRA_FOCUS_PARAM, focusJson)
            if (smallIcon != null) {
                putBundle(EXTRA_FOCUS_PICS, Bundle().apply {
                    putParcelable(HyperFocusV3Builder.PIC_KEY_ICON, smallIcon)
                })
            }
        }

        val builder = Notification.Builder(appContext, CHANNEL_ID)
            .setContentTitle(request.title.trim())
            .setContentText(request.body.trim().ifEmpty { request.resolvedShortText() })
            .setOngoing(!request.isTransient)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addExtras(focusExtras)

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
            builder.addAction(Notification.Action.Builder(icon, action.label, action.pendingIntent).build())
        }

        return runCatching {
            manager.notify(notificationId, builder.build())
            activeSessions.add(request.sessionId)
            IslandResult(
                ok = true,
                status = if (wasActive) IslandStatus.UPDATED else IslandStatus.POSTED,
                channelUsed = IslandChannel.SUPER_ISLAND,
                sessionId = request.sessionId,
                message = if (wasActive) "超级岛已更新" else "超级岛已上岛",
            )
        }.getOrElse { err ->
            IslandResult(
                ok = false,
                status = IslandStatus.FAILED,
                channelUsed = IslandChannel.SUPER_ISLAND,
                sessionId = request.sessionId,
                message = err.message ?: "超级岛发送失败",
                errorCode = "SUPER_ISLAND_NOTIFY_FAILED",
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
            channelUsed = IslandChannel.SUPER_ISLAND,
            sessionId = sessionId,
            message = "超级岛已撤回",
        )
    }

    fun dismissAll(context: Context): List<IslandResult> =
        activeSessions.toList().map { dismiss(context, it) }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH,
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
