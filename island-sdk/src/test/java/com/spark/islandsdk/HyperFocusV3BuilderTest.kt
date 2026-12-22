package com.spark.islandsdk

import com.spark.islandsdk.direct.HyperCapability
import com.spark.islandsdk.direct.SuperIslandEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperFocusV3BuilderTest {

    @Test
    fun buildsAuthenticFocusV3JsonViaFocusApi() {
        val req = IslandRequest(
            sessionId = "dl_1",
            title = "正在下载系统更新",
            body = "已完成 65%，剩余约 2 分钟",
            shortText = "下载 65%",
            scene = IslandScene.PROGRESS,
            progress = 65,
            progressMax = 100,
            accentColor = 0xFF2563EB.toInt(),
            enableFloat = true,
            timeoutMs = 15_000L,
            businessTag = "sdk_custom",
        )

        val focus = SuperIslandEngine.buildFocusV3(
            request = req,
            notificationId = 5241,
            sequenceValue = 7L,
            allowFirstFloat = true,
            allowUpdateFloat = false,
            appPkg = "com.spark.islandsdk",
        )
        val jsonStr = focus.getFactoryJSON()

        assertTrue(jsonStr.contains("\"business\":\"sdk_custom\""))
        assertTrue(jsonStr.contains("\"notifyId\":\"5241\""))
        assertTrue(jsonStr.contains("\"ticker\":\"下载 65%\""))
        assertTrue(jsonStr.contains("\"sequence\":7"))
        assertTrue(jsonStr.contains("\"islandFirstFloat\":true"))
        assertTrue(jsonStr.contains("\"outEffectSrc\":\"glow\""))
        assertTrue(jsonStr.contains("\"multiProgressInfo\""))
        assertTrue(jsonStr.contains("\"chatInfo\""))
        assertTrue(jsonStr.contains("\"param_island\""))
        assertTrue(jsonStr.contains("\"narrowFont\":false"))
    }

    @Test
    fun updatePostOmitsMultiProgressWhenUnset() {
        val req = IslandRequest(title = "新消息", body = "会议 5 分钟后开始")
        val focus = SuperIslandEngine.buildFocusV3(
            request = req,
            notificationId = 5242,
            sequenceValue = 2L,
            allowFirstFloat = false,
            allowUpdateFloat = true,
        )
        val jsonStr = focus.getFactoryJSON()
        assertTrue(jsonStr.contains("\"islandFirstFloat\":false"))
        assertTrue(jsonStr.contains("\"enableFloat\":true"))
        assertFalse(jsonStr.contains("\"multiProgressInfo\""))
    }

    @Test
    fun parsesHyperOsMajorVersionCorrectly() {
        assertEquals(3, HyperCapability.majorVersionOf("3.0.2.0.VNCCNXM"))
        assertEquals(3, HyperCapability.majorVersionOf("OS3.0"))
        assertEquals(2, HyperCapability.majorVersionOf("OS2.0.105"))
        assertEquals(0, HyperCapability.majorVersionOf("unknown"))
    }
}
