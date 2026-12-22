package com.spark.islandsdk.shizuku

import android.os.SystemClock
import android.util.Log
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/**
 * Firewall Binder 与 UserService 均不可用时的第三级备选：经 Shizuku 以 shell 身份控制 XMSF 网络。
 * 使用独立规则注释 `islandsdk_xmsf_cut`，与实况通知本体的 `nf_standard_xmsf_cut` 互不冲突。
 */
internal object XmsfShellNetworkCut {
    private const val TAG = "IslandXmsfCut"
    private const val COMMENT = "islandsdk_xmsf_cut"

    private const val EXEC_TIMEOUT_SEC = 6L
    private const val XTABLES_WAIT_SEC = 3
    private const val RULE_RETRIES = 2
    private const val INSERT_BUDGET_MS = 12_000L
    private const val RETRY_GAP_MS = 250L

    private val newProcessMethod: Method? by lazy {
        runCatching {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).also { it.isAccessible = true }
        }.onFailure {
            Log.e(TAG, "reflect Shizuku.newProcess failed: ${it.message}")
        }.getOrNull()
    }

    fun setUidNetworkingEnabled(uid: Int, enabled: Boolean): Boolean {
        return try {
            if (enabled) {
                removeRules(uid)
            } else {
                removeRules(uid)
                insertRules(uid)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "shell cut failed uid=$uid enabled=$enabled: ${t.message}", t)
            false
        }
    }

    private fun insertRules(uid: Int): Boolean {
        val commands = listOf(
            "iptables -w $XTABLES_WAIT_SEC -I OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "iptables -w $XTABLES_WAIT_SEC -I INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -I OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -I INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
        )
        val deadline = SystemClock.elapsedRealtime() + INSERT_BUDGET_MS
        var anyOk = false
        for (command in commands) {
            if (SystemClock.elapsedRealtime() > deadline) {
                Log.w(TAG, "insert budget exhausted, stop trying more rules")
                break
            }
            var ok = false
            for (attempt in 1..RULE_RETRIES) {
                val remainingMs = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(500L)
                val timeoutSec = (remainingMs / 1000L).coerceIn(1L, EXEC_TIMEOUT_SEC)
                if (runShell(command, timeoutSec = timeoutSec)) {
                    ok = true
                    break
                }
                if (attempt < RULE_RETRIES) {
                    runCatching { Thread.sleep(RETRY_GAP_MS) }
                    if (SystemClock.elapsedRealtime() > deadline) break
                }
            }
            if (ok) anyOk = true
        }
        val verifyCmd = "iptables -w $XTABLES_WAIT_SEC -C OUTPUT -m owner --uid-owner $uid " +
            "-m comment --comment $COMMENT -j REJECT"
        val verifyExit = runShellExitCode(verifyCmd, logFailure = false)
        if (verifyExit != 0 && anyOk) {
            Log.w(TAG, "verify failed (exit=$verifyExit), retry insert with -w 8")
            runShell(
                "iptables -w 8 -I OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            )
        }
        val finalVerify = if (verifyExit != 0) runShellExitCode(verifyCmd, logFailure = false) else verifyExit
        Log.i(TAG, "insert uid=$uid anyOk=$anyOk verifyExit=$verifyExit finalVerify=$finalVerify")
        return finalVerify == 0
    }

    private fun removeRules(uid: Int): Boolean {
        val templates = listOf(
            "iptables -w $XTABLES_WAIT_SEC -D OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "iptables -w $XTABLES_WAIT_SEC -D INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -D OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -D INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
        )
        for (template in templates) {
            var removed = false
            repeat(8) {
                if (removed) return@repeat
                if (runShell(template, logFailure = false)) removed = true
            }
            if (!removed) Log.w(TAG, "delete failed after retries: $template")
        }
        val checkTemplates = listOf(
            "iptables -w $XTABLES_WAIT_SEC -C OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "iptables -w $XTABLES_WAIT_SEC -C INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -C OUTPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
            "ip6tables -w $XTABLES_WAIT_SEC -C INPUT -m owner --uid-owner $uid -m comment --comment $COMMENT -j REJECT",
        )
        val stillThere = checkTemplates.count { runShellExitCode(it, logFailure = false) == 0 }
        if (stillThere > 0) {
            Log.e(TAG, "remove uid=$uid: $stillThere rule(s) still present after delete")
            return false
        }
        Log.i(TAG, "remove uid=$uid verified gone")
        return true
    }

    private fun runShell(command: String, logFailure: Boolean = true, timeoutSec: Long = EXEC_TIMEOUT_SEC): Boolean =
        runShellExitCode(command, logFailure, timeoutSec) == 0

    private fun runShellExitCode(
        command: String,
        logFailure: Boolean = true,
        timeoutSec: Long = EXEC_TIMEOUT_SEC,
    ): Int {
        return try {
            val method = newProcessMethod
            if (method == null) {
                if (logFailure) Log.w(TAG, "newProcess unavailable")
                return -1
            }
            val process = method.invoke(
                null,
                arrayOf("sh", "-c", command),
                null,
                null,
            ) as? Process ?: return -1

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                if (logFailure) Log.w(TAG, "timeout(${timeoutSec}s): $command")
                return -1
            }
            val code = process.exitValue()
            if (code != 0 && logFailure) {
                val err = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }.trim()
                Log.w(TAG, "exit=$code cmd=$command err=${err.take(200)}")
            }
            code
        } catch (t: Throwable) {
            if (logFailure) Log.w(TAG, "exec failed: ${t.message} cmd=$command")
            -1
        }
    }
}
