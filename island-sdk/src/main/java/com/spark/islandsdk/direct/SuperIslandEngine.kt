package com.spark.islandsdk.direct

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import com.spark.islandsdk.IslandChannel
import com.spark.islandsdk.IslandRequest
import com.spark.islandsdk.IslandResult
import com.spark.islandsdk.IslandScene
import com.spark.islandsdk.IslandStatus
import com.xzakota.hyper.notification.focus.FocusNotification
import com.xzakota.hyper.notification.island.model.TextInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 第一部分（直发上岛）—— 小米澎湃 OS 3+ 超级岛引擎（完整对齐原版实况通知 `HyperIslandEngine`）：
 *
 * - 使用原版 `:focus-api` 的 `FocusNotification.createV3 { ... }.buildBundle()`；
 * - 完整对齐 `business = "sdk_custom"`、`notifyId`、持久化单调递增 `sequence`、`reopen = "reopen"`、
 *   `miui.focus.pic_avatar` / `pic_app` / `pic_island` / `miui.land.pic_island`、
 *   `chatInfo`、`textButton`、`multiProgressInfo`、`bigIslandArea` / `smallIslandArea`、`outEffectSrc = "glow"`；
 * - 内置首浮防闪间隔（2s）、更新展开防闪间隔（3s）与发帖后存活校验；
 * - 支持通过 [postDelegate] 注入外部前置发帖钩子（如原版实况通知的 Shizuku 鉴权流程）。
 */
object SuperIslandEngine {

    const val DEFAULT_BUSINESS = "sdk_custom"
    private const val PREFS_NAME = "islandsdk_hyper_engine"
    private const val PIC_AVATAR = "miui.focus.pic_avatar"
    private const val PIC_APP = "miui.focus.pic_app"
    private const val PIC_ISLAND = "miui.focus.pic_island"
    private const val PIC_LAND = "miui.land.pic_island"
    private const val OUT_EFFECT_SRC = "glow"
    private const val PROGRESS_RING_REACH = "#FF2563EB"
    private const val PROGRESS_RING_UNREACH = "#33FFFFFF"

    private const val BASE_NOTIFICATION_ID = 5_240
    private const val FIRST_FLOAT_MIN_INTERVAL_MS = 2_000L
    private const val UPDATE_FLOAT_MIN_INTERVAL_MS = 3_000L
    private const val ISLAND_VERIFY_DELAY_MS = 1_800L

    @Volatile
    var postDelegate: SuperIslandPostDelegate = SuperIslandPostDelegate.DIRECT

    private data class SlotState(
        val notificationId: Int,
        var posted: Boolean = false,
        var everPosted: Boolean = false,
        var lastFirstFloatMillis: Long = 0L,
        var lastEnableFloatMillis: Long = 0L,
    )

    private val slots = ConcurrentHashMap<String, SlotState>()
    private val verifyScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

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

        val slot = slots.computeIfAbsent(request.sessionId) { key ->
            SlotState(notificationId = BASE_NOTIFICATION_ID + (key.hashCode() and 0x3F))
        }
        val wasActive = slot.posted

        return runCatching {
            val notification = buildSuperIslandNotification(appContext, request, slot)
            postDelegate.dispatchPost(
                context = appContext,
                postAction = {
                    manager.notify(slot.notificationId, notification)
                    slot.posted = true
                    slot.everPosted = true
                    scheduleVerification(manager, slot.notificationId)
                },
            )
            IslandResult(
                ok = true,
                status = if (wasActive) IslandStatus.UPDATED else IslandStatus.POSTED,
                channelUsed = IslandChannel.SUPER_ISLAND,
                sessionId = request.sessionId,
                message = if (wasActive) "超级岛已更新（Focus V3）" else "超级岛已上岛（Focus V3）",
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
        val slot = slots.remove(sessionId)
        val id = slot?.notificationId ?: (BASE_NOTIFICATION_ID + (sessionId.hashCode() and 0x3F))
        manager?.cancel(id)
        return IslandResult(
            ok = true,
            status = IslandStatus.DISMISSED,
            channelUsed = IslandChannel.SUPER_ISLAND,
            sessionId = sessionId,
            message = "超级岛已撤回",
        )
    }

    fun dismissAll(context: Context): List<IslandResult> =
        slots.keys.toList().map { dismiss(context, it) }

    internal fun buildFocusV3(
        request: IslandRequest,
        notificationId: Int,
        sequenceValue: Long,
        allowFirstFloat: Boolean,
        allowUpdateFloat: Boolean,
        avatarIcon: Icon? = null,
        capsuleIcon: Icon? = null,
        appPkg: String = "",
        accentHex: String = PROGRESS_RING_REACH,
    ): FocusNotification {
        val title = request.title.trim().take(48)
        val body = request.body.trim().take(120)
        val shortText = request.resolvedShortText()
        val progress = request.resolvedProgress()
        val progressMax = request.resolvedProgressMax()
        val hasProgress = progress != null
        val percent = if (progress != null) ((progress * 100L) / progressMax).toInt().coerceIn(0, 100) else 0
        val timeoutSec = if (request.timeoutMs > 0L) (request.timeoutMs / 1000L).toInt().coerceAtLeast(1) else 300
        val timeoutMin = ((timeoutSec + 59) / 60).coerceAtLeast(1)

        return FocusNotification.createV3 {
            business = request.businessTag.trim().ifEmpty { DEFAULT_BUSINESS }
            notifyId = notificationId.toString()
            updatable = true
            isShowNotification = true
            reopen = "reopen"
            timeout = timeoutMin
            sequence = sequenceValue
            aodTitle = title.ifBlank { shortText }
            ticker = shortText.ifBlank { title }
            filterWhenNoPermission = false
            hideDeco = false
            islandFirstFloat = allowFirstFloat
            enableFloat = allowUpdateFloat
            outEffectSrc = OUT_EFFECT_SRC

            val picAvatar = avatarIcon?.let { createPicture(PIC_AVATAR, it) }
            val picApp = capsuleIcon?.let { createPicture(PIC_APP, it) }
            capsuleIcon?.let { createPicture(PIC_ISLAND, it) }
            val picLand = capsuleIcon?.let { createPicture(PIC_LAND, it) }
            if (picApp != null) {
                tickerPic = picApp
                aodPic = picApp
            }

            chatInfo {
                picProfile = picAvatar
                picProfileDark = picAvatar
                this.title = title
                content = body.ifEmpty { shortText }
                appIconPkg = appPkg
            }

            if (request.actions.isNotEmpty()) {
                textButton {
                    request.actions.take(2).forEachIndexed { idx, act ->
                        val notifAction = Notification.Action.Builder(
                            act.icon ?: capsuleIcon,
                            act.label,
                            act.pendingIntent,
                        ).build()
                        val key = createAction("miui.focus.action_sdk_$idx", notifAction)
                        addActionInfo {
                            type = 2
                            action = key
                            actionTitle = act.label
                            clickWithCollapse = true
                        }
                    }
                }
            }

            if (hasProgress) {
                multiProgressInfo {
                    this.progress = percent
                    color = accentHex
                }
            }

            island {
                islandProperty = 1
                islandTimeout = timeoutSec
                dismissIsland = false
                islandOrder = false

                bigIslandArea {
                    imageTextInfoLeft {
                        type = 1
                        if (picAvatar != null) {
                            picInfo {
                                type = 1
                                pic = picAvatar
                            }
                        }
                        textInfo {
                            this.title = shortText
                            showHighlightColor = true
                        }
                    }
                    textInfo = TextInfo().apply {
                        this.title = body.ifEmpty { title }.take(24)
                        if (hasProgress) {
                            content = "$percent%"
                        }
                        showHighlightColor = true
                        narrowFont = false
                    }
                }

                smallIslandArea {
                    if (hasProgress && picLand != null) {
                        combinePicInfo {
                            picInfo {
                                type = 1
                                pic = picLand
                            }
                            progressInfo {
                                this.progress = percent
                                colorReach = accentHex
                                colorUnReach = PROGRESS_RING_UNREACH
                                isCCW = true
                            }
                        }
                    } else if (picLand != null) {
                        picInfo {
                            type = 1
                            pic = picLand
                        }
                    }
                }
            }
        }
    }

    private fun buildSuperIslandNotification(
        appContext: Context,
        request: IslandRequest,
        slot: SlotState,
    ): Notification {
        val channelId = when (request.scene) {
            IslandScene.MESSAGE -> HyperIslandChannels.MESSAGE
            IslandScene.PROGRESS, IslandScene.TIMER -> HyperIslandChannels.PROGRESS
            else -> HyperIslandChannels.STATUS
        }
        HyperIslandChannels.ensure(appContext, channelId)

        val nowElapsed = SystemClock.elapsedRealtime()
        val firstEver = !slot.everPosted
        val allowFirstFloat = request.enableFloat && firstEver &&
            nowElapsed - slot.lastFirstFloatMillis >= FIRST_FLOAT_MIN_INTERVAL_MS
        if (allowFirstFloat) slot.lastFirstFloatMillis = nowElapsed

        val allowUpdateFloat = request.enableFloat && slot.posted && request.scene == IslandScene.MESSAGE &&
            nowElapsed - slot.lastEnableFloatMillis >= UPDATE_FLOAT_MIN_INTERVAL_MS
        if (allowUpdateFloat) slot.lastEnableFloatMillis = nowElapsed

        val resBmp = HyperIslandIcons.resourceBitmap(appContext, request.smallIconRes, HyperIslandIcons.SIZE_BIG)
        val avatarIcon = request.smallIcon ?: HyperIslandIcons.profileIcon(appContext, resBmp)
        val capsuleIcon = request.smallIcon ?: HyperIslandIcons.opaqueSmallIcon(appContext, resBmp)
        val accentHex = request.accentColor?.let { String.format("#FF%06X", it and 0xFFFFFF) } ?: PROGRESS_RING_REACH

        val focusBundle = buildFocusV3(
            request = request,
            notificationId = slot.notificationId,
            sequenceValue = nextSequence(appContext, slot.notificationId),
            allowFirstFloat = allowFirstFloat,
            allowUpdateFloat = allowUpdateFloat,
            avatarIcon = avatarIcon,
            capsuleIcon = capsuleIcon,
            appPkg = appContext.packageName,
            accentHex = accentHex,
        ).buildBundle()

        val smallIcon = request.smallIcon
            ?: if (request.smallIconRes != 0) Icon.createWithResource(appContext, request.smallIconRes)
            else Icon.createWithResource(appContext, appContext.applicationInfo.icon)

        val builder = Notification.Builder(appContext, channelId)
            .setSmallIcon(smallIcon)
            .setLargeIcon(avatarIcon)
            .setContentTitle(request.title.trim())
            .setContentText(request.body.trim().ifEmpty { request.resolvedShortText() })
            .setOngoing(!request.isTransient)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addExtras(focusBundle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        request.contentIntent?.let { builder.setContentIntent(it) }
        request.dismissIntent?.let { builder.setDeleteIntent(it) }
        val progress = request.resolvedProgress()
        if (progress != null) {
            builder.setProgress(request.resolvedProgressMax(), progress, false)
        }
        request.actions.take(2).forEach { act ->
            builder.addAction(Notification.Action.Builder(act.icon ?: smallIcon, act.label, act.pendingIntent).build())
        }
        return builder.build()
    }

    private fun nextSequence(context: Context, notificationId: Int): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "seq_$notificationId"
        val next = prefs.getLong(key, 0L) + 1L
        prefs.edit().putLong(key, next).apply()
        return next
    }

    private fun scheduleVerification(manager: NotificationManager, notificationId: Int) {
        verifyScope.launch {
            delay(ISLAND_VERIFY_DELAY_MS)
            val alive = runCatching {
                manager.activeNotifications?.any { it.id == notificationId } == true
            }.getOrDefault(true)
            postDelegate.onPostVerified(alive)
        }
    }
}
