package com.spark.islandsdk.shizuku

import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.annotation.Keep
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * IslandSDK Shizuku UserService：以 shell 身份运行，用于澎湃超级岛发帖期间短暂控制 XMSF 网络。
 *
 * 规则注释使用独立的 `islandsdk_xmsf_cut`，与实况通知本体规则互不干扰。
 */
@Keep
class PrivilegedServiceImpl : IIslandPrivilegedService.Stub() {

    companion object {
        private const val TAG = "IslandPrivService"
        private const val COMMENT = "islandsdk_xmsf_cut"
        private const val OP_TIMEOUT_MS = 5_000L
        private const val EXEC_TIMEOUT_SEC = 6L
        private const val XTABLES_WAIT_SEC = 3
        private val workerThread: HandlerThread by lazy {
            HandlerThread("IslandPrivilegedWorker").apply { start() }
        }
        private val workerHandler: Handler by lazy { Handler(workerThread.looper) }
    }

    @Volatile
    private var logCallback: IIslandLogCallback? = null

    override fun setLogCallback(callback: IIslandLogCallback?) {
        logCallback = callback
    }

    override fun setPackageNetworkingEnabled(uid: Int, enabled: Boolean): Boolean {
        logD("setPackageNetworkingEnabled uid=$uid enabled=$enabled")
        return try {
            val resultRef = AtomicReference<Result<Boolean>?>(null)
            val latch = CountDownLatch(1)
            workerHandler.post {
                resultRef.set(
                    runCatching {
                        try {
                            FirewallCompat.setPackageNetworkingEnabled(uid, enabled) { serviceName, stubClassName, label ->
                                getSystemServiceProxy(serviceName, stubClassName, label)
                            }
                            true
                        } catch (binderFail: Throwable) {
                            logD("FirewallCompat miss, try shell: ${binderFail.message}")
                            setUidNetworkingViaShell(uid, enabled)
                        }
                    },
                )
                latch.countDown()
            }
            if (!latch.await(OP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                logE("timeout ${OP_TIMEOUT_MS}ms")
                return false
            }
            val result = resultRef.get() ?: return false
            if (result.isFailure) {
                logE("failed: ${result.exceptionOrNull()?.message}")
                return false
            }
            val ok = result.getOrDefault(false)
            if (ok) logD("success uid=$uid enabled=$enabled")
            ok
        } catch (e: Throwable) {
            logE("error: ${e.message}")
            false
        }
    }

    private fun setUidNetworkingViaShell(uid: Int, enabled: Boolean): Boolean {
        fun exec(cmd: String): Boolean {
            return try {
                val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
                val finished = p.waitFor(EXEC_TIMEOUT_SEC, TimeUnit.SECONDS)
                if (!finished) {
                    p.destroy()
                    false
                } else {
                    p.exitValue() == 0
                }
            } catch (_: Throwable) {
                false
            }
        }
        if (enabled) {
            val deleteTemplates = listOf(
                "iptables -w $XTABLES_WAIT_SEC -D OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
                "iptables -w $XTABLES_WAIT_SEC -D INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
                "ip6tables -w $XTABLES_WAIT_SEC -D OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
                "ip6tables -w $XTABLES_WAIT_SEC -D INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            )
            deleteTemplates.forEach { template ->
                var removed = false
                repeat(6) {
                    if (removed) return@repeat
                    if (exec(template)) removed = true
                }
                if (!removed) logE("remove XMSF rule failed: $template")
            }
            val stillThere = listOf("OUTPUT", "INPUT").sumOf { chain ->
                listOf("iptables", "ip6tables").count { tool ->
                    exec(
                        "$tool -w $XTABLES_WAIT_SEC -C $chain -m owner --uid-owner $uid " +
                            "-m comment --comment $COMMENT -j REJECT",
                    )
                }
            }
            if (stillThere > 0) {
                logE("remove XMSF rules: $stillThere still present")
                return false
            }
            return true
        }
        var any = false
        val insertTemplates = listOf(
            "iptables -w $XTABLES_WAIT_SEC -I OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "iptables -w $XTABLES_WAIT_SEC -I INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -I OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -I INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
        )
        insertTemplates.forEach { cmd ->
            var ok = false
            repeat(2) {
                if (!ok && exec(cmd)) ok = true
            }
            if (ok) any = true
        }
        val ipv4OutputPresent = exec(
            "iptables -w $XTABLES_WAIT_SEC -C OUTPUT -m owner --uid-owner $uid " +
                "-m comment --comment $COMMENT -j REJECT",
        )
        if (!ipv4OutputPresent) logE("insert XMSF rules: IPv4 OUTPUT rule missing (any=$any)")
        return ipv4OutputPresent
    }

    private fun getSystemServiceProxy(serviceName: String, stubClassName: String, label: String): Any {
        val smClass = Class.forName("android.os.ServiceManager")
        val getService = smClass.getMethod("getService", String::class.java)
        val binder = getService.invoke(null, serviceName) as? IBinder
            ?: throw RuntimeException("$serviceName service not found")
        val stubClass = Class.forName(stubClassName)
        val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
        return asInterface.invoke(null, binder)
            ?: throw RuntimeException("$label asInterface returned null")
    }

    private fun logD(message: String) {
        Log.d(TAG, message)
        logCallback?.let { runCatching { it.log(0, TAG, message) } }
    }

    private fun logE(message: String) {
        Log.e(TAG, message)
        logCallback?.let { runCatching { it.log(3, TAG, message) } }
    }
}
