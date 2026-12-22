package com.spark.islandsdk.direct

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * 澎湃超级岛（Focus V3）独立通知渠道（完整对齐原版实况通知 `HyperIslandChannels`）。
 *
 * 首次创建即为 IMPORTANCE_HIGH，若已存在但重要性被调低则重建以保证焦点通知生效。
 */
object HyperIslandChannels {
    const val GROUP_ID = "islandsdk_hyper_island"
    const val GROUP_NAME = "超级岛"

    const val MESSAGE = "islandsdk_hyper_message"
    const val PROGRESS = "islandsdk_hyper_progress"
    const val STATUS = "islandsdk_hyper_status"

    fun ensure(context: Context, channelId: String) {
        when (channelId) {
            MESSAGE -> create(context, MESSAGE, "超级岛 · 通知", "应用通知上超级岛")
            PROGRESS -> create(context, PROGRESS, "超级岛 · 进度", "下载、传输与配送进度上超级岛")
            else -> create(context, STATUS, "超级岛 · 状态", "状态与自定义卡片上超级岛")
        }
    }

    private fun create(context: Context, id: String, name: String, description: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_ID, GROUP_NAME))
        val existing = nm.getNotificationChannel(id)
        if (existing != null) {
            if (existing.importance < NotificationManager.IMPORTANCE_DEFAULT) {
                nm.deleteNotificationChannel(id)
            } else {
                return
            }
        }
        nm.createNotificationChannel(
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                this.description = description
                group = GROUP_ID
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
    }
}
