package com.spark.islandsdk.demo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.spark.islandsdk.IslandSdk

class DemoActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID) ?: "demo_session"
        when (intent.action) {
            ACTION_COMPLETE -> {
                IslandSdk.dismiss(context, sessionId)
                DemoEventBus.append("岛内按键", "用户点击「完成并撤回」(session=$sessionId)", ok = true)
            }
            ACTION_DISMISSED -> {
                DemoEventBus.append("系统回调", "岛已被用户划掉或系统撤回 (session=$sessionId)", ok = true)
            }
        }
    }

    companion object {
        const val ACTION_COMPLETE = "com.spark.islandsdk.demo.ACTION_COMPLETE"
        const val ACTION_DISMISSED = "com.spark.islandsdk.demo.ACTION_DISMISSED"
        const val EXTRA_SESSION_ID = "session_id"
    }
}
