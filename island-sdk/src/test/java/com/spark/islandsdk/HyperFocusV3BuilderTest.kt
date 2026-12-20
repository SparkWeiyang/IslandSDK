package com.spark.islandsdk

import com.spark.islandsdk.direct.HyperCapability
import com.spark.islandsdk.direct.HyperFocusV3Builder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperFocusV3BuilderTest {

    @Test
    fun buildsValidFocusV3JsonWithProgressAndIslandAreas() {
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
            businessTag = "demo_download",
        )

        val jsonStr = HyperFocusV3Builder.buildFocusParamJson(
            request = req,
            sequence = 7L,
            firstPost = true,
            hasIconPic = true,
        )

        assertTrue(jsonStr.startsWith("{\"param_v2\":{"))
        assertTrue(jsonStr.contains("\"business\":\"demo_download\""))
        assertTrue(jsonStr.contains("\"ticker\":\"下载 65%\""))
        assertTrue(jsonStr.contains("\"sequence\":7"))
        assertTrue(jsonStr.contains("\"timeout\":15"))
        assertTrue(jsonStr.contains("\"islandFirstFloat\":true"))
        assertTrue(jsonStr.contains("\"progressInfo\":{\"progress\":65,\"colorProgress\":\"#2563EB\"}"))
        assertTrue(jsonStr.contains("\"islandProperty\":1"))
        assertTrue(jsonStr.contains("\"bigIslandArea\":{"))
        assertTrue(jsonStr.contains("\"smallIslandArea\":{"))
        assertTrue(jsonStr.contains("\"pic\":\"${HyperFocusV3Builder.PIC_KEY_ICON}\""))
    }

    @Test
    fun updatePostDisablesFirstFloatAndOmitsProgressWhenUnset() {
        val req = IslandRequest(title = "新消息", body = "会议 \"5\" 分钟后开始\n请准时")
        val jsonStr = HyperFocusV3Builder.buildFocusParamJson(
            request = req,
            sequence = 2L,
            firstPost = false,
            hasIconPic = false,
        )
        assertTrue(jsonStr.contains("\"islandFirstFloat\":false"))
        assertFalse(jsonStr.contains("\"progressInfo\""))
        assertFalse(jsonStr.contains("\"picInfo\""))
        assertTrue(jsonStr.contains("\\\"5\\\""))
        assertTrue(jsonStr.contains("\\n"))
    }

    @Test
    fun parsesHyperOsMajorVersionCorrectly() {
        assertEquals(3, HyperCapability.majorVersionOf("3.0.2.0.VNCCNXM"))
        assertEquals(3, HyperCapability.majorVersionOf("OS3.0"))
        assertEquals(2, HyperCapability.majorVersionOf("OS2.0.105"))
        assertEquals(0, HyperCapability.majorVersionOf("unknown"))
    }
}
