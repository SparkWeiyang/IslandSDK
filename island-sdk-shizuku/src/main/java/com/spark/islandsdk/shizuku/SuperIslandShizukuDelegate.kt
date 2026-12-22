package com.spark.islandsdk.shizuku

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.spark.islandsdk.direct.SuperIslandEngine
import com.spark.islandsdk.direct.SuperIslandPostDelegate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 小米澎湃 OS 3+ 超级岛官方 Shizuku 过审委托实现（完整对齐实况通知 `HyperIslandBypass`）。
 *
 * 接入方式（一行挂载）：
 * ```kotlin
 * SuperIslandShizukuDelegate.install(applicationContext)
 * ```
 *
 * 工作机制：
 * - 发帖前通过 [IslandShizukuManager] 短暂切断 XMSF 网络窗口，在主线程同步执行 `postAction` 后按自适应时长自动恢复；
 * - 结合 [onPostVerified] 反馈动态调节保持倍率（被撤岛时自动拉长，连续存活后回落基准值）；
 * - 若未授予 Shizuku 权限，自动优雅降级为直发，不阻断调用；
 * - 提供 [restoreIfNeeded] 兜底恢复与持久化待恢复标记，防止异常退出导致 XMSF 断网残留。
 */
object SuperIslandShizukuDelegate : SuperIslandPostDelegate {

    private const val TAG = "SuperIslandShizuku"
    private const val PREFS_NAME = "islandsdk_shizuku_prefs"
    private const val KEY_HOLD_MS = "xmsf_hold_ms"
    private const val KEY_RESTORE_PENDING = "xmsf_restore_pending"

    const val MIN_HOLD_MS = 100L
    const val MAX_HOLD_MS = 6_000L
    const val DEFAULT_HOLD_MS = 1_500L

    private const val CUT_RETRY_DELAY_MS = 120L
    private const val ADAPTIVE_MAX_MULTIPLIER = 2.5f
    private const val ADAPTIVE_STEP_UP = 0.5f
    private const val ADAPTIVE_STEP_DOWN = 0.25f
    private const val ADAPTIVE_RECOVERY_STREAK = 3

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val mutex = Mutex()

    @Volatile
    private var restoreGeneration: Long = 0L

    @Volatile
    private var cutActive: Boolean = false

    @Volatile
    private var adaptiveMultiplier: Float = 1.0f

    @Volatile
    private var consecutiveAliveCount: Int = 0

    @Volatile
    private var cachedBaseHoldMs: Long = DEFAULT_HOLD_MS

    /**
     * 一键挂载到 [SuperIslandEngine.postDelegate]，初始化 Shizuku 监听并按需执行兜底恢复。
     */
    @JvmStatic
    @JvmOverloads
    fun install(context: Context, holdDurationMs: Long? = null): SuperIslandShizukuDelegate {
        val appContext = context.applicationContext
        IslandShizukuManager.init(appContext)
        if (holdDurationMs != null) {
            setHoldDurationMs(appContext, holdDurationMs)
        } else {
            cachedBaseHoldMs = getHoldDurationMs(appContext)
        }
        SuperIslandEngine.postDelegate = this
        if (isRestorePending(appContext) && IslandShizukuManager.hasPermission(appContext)) {
            restoreIfNeeded(appContext)
        }
        return this
    }

    /** 卸载并恢复 [SuperIslandEngine.postDelegate] 为默认直发实现。 */
    @JvmStatic
    fun uninstall() {
        if (SuperIslandEngine.postDelegate === this) {
            SuperIslandEngine.postDelegate = SuperIslandPostDelegate.DIRECT
        }
    }

    /** 当前是否已挂载为 [SuperIslandEngine.postDelegate]。 */
    @JvmStatic
    fun isInstalled(): Boolean = SuperIslandEngine.postDelegate === this

    /** 设置基准断网保持时长（自动钳位到 100ms ~ 6000ms）。 */
    @JvmStatic
    fun setHoldDurationMs(context: Context, durationMs: Long) {
        val clamped = clampHoldMs(durationMs)
        cachedBaseHoldMs = clamped
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_HOLD_MS, clamped)
                .apply()
        }
    }

    /** 读取基准断网保持时长。 */
    @JvmStatic
    fun getHoldDurationMs(context: Context): Long {
        return runCatching {
            val stored = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_HOLD_MS, cachedBaseHoldMs)
            clampHoldMs(stored).also { cachedBaseHoldMs = it }
        }.getOrDefault(cachedBaseHoldMs)
    }

    /** 当前实际生效的保持时长（基准时长 × 自适应倍率，上限 [MAX_HOLD_MS]）。 */
    @JvmStatic
    fun effectiveHoldMs(context: Context): Long = computeEffectiveHoldMs(getHoldDurationMs(context))

    internal fun clampHoldMs(durationMs: Long): Long = durationMs.coerceIn(MIN_HOLD_MS, MAX_HOLD_MS)

    internal fun computeEffectiveHoldMs(baseMs: Long): Long {
        val clampedBase = clampHoldMs(baseMs)
        return (clampedBase * adaptiveMultiplier).toLong().coerceIn(clampedBase, MAX_HOLD_MS)
    }

    internal fun currentAdaptiveMultiplier(): Float = adaptiveMultiplier

    internal fun resetAdaptiveStateForTest() {
        adaptiveMultiplier = 1.0f
        consecutiveAliveCount = 0
        cachedBaseHoldMs = DEFAULT_HOLD_MS
    }

    @JvmStatic
    fun isCutActive(): Boolean = cutActive

    override fun isReady(context: Context): Boolean = IslandShizukuManager.hasPermission(context)

    override fun dispatchPost(
        context: Context,
        postAction: () -> Unit,
        onComplete: (() -> Unit)?,
        onFailed: (() -> Unit)?,
    ) {
        val appContext = context.applicationContext
        if (!IslandShizukuManager.hasPermission(appContext)) {
            Log.w(TAG, "Shizuku 未授权，降级为直发（无离线鉴权窗口）")
            runPostOnMain(postAction, onComplete, onFailed, "no-shizuku")
            return
        }
        scope.launch { postTimedCut(appContext, postAction, onComplete, onFailed) }
    }

    override fun onPostVerified(alive: Boolean) {
        if (!alive) {
            consecutiveAliveCount = 0
            val next = (adaptiveMultiplier + ADAPTIVE_STEP_UP).coerceAtMost(ADAPTIVE_MAX_MULTIPLIER)
            if (next != adaptiveMultiplier) {
                adaptiveMultiplier = next
                Log.w(TAG, "超级岛存活校验失败，自适应保持倍率提升至 ${"%.2f".format(adaptiveMultiplier)}")
            }
        } else {
            consecutiveAliveCount++
            if (adaptiveMultiplier > 1.0f && consecutiveAliveCount >= ADAPTIVE_RECOVERY_STREAK) {
                consecutiveAliveCount = 0
                adaptiveMultiplier = (adaptiveMultiplier - ADAPTIVE_STEP_DOWN).coerceAtLeast(1.0f)
                Log.d(TAG, "超级岛连续存活，自适应保持倍率回落至 ${"%.2f".format(adaptiveMultiplier)}")
            }
        }
    }

    /** 兜底恢复 XMSF 网络（建议在应用启动 / 亮屏时调用，幂等）。 */
    @JvmStatic
    fun restoreIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (!IslandShizukuManager.hasPermission(appContext)) {
            Log.w(TAG, "restoreIfNeeded 跳过：Shizuku 未授权，登记待恢复标记")
            markRestorePending(appContext)
            return
        }
        restoreGeneration++
        scope.launch {
            mutex.withLock {
                cutActive = false
                val restored = withContext(NonCancellable) {
                    runCatching { IslandShizukuManager.setXmsfNetworkingEnabled(appContext, true) }
                        .onFailure { Log.e(TAG, "restoreIfNeeded failed", it) }
                        .getOrDefault(false)
                }
                if (restored) {
                    clearRestorePending(appContext)
                    Log.d(TAG, "XMSF networking restored (idempotent)")
                } else {
                    markRestorePending(appContext)
                }
            }
        }
    }

    @JvmStatic
    fun isRestorePending(context: Context): Boolean = runCatching {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESTORE_PENDING, false)
    }.getOrDefault(false)

    private suspend fun postTimedCut(
        appContext: Context,
        postAction: () -> Unit,
        onComplete: (() -> Unit)?,
        onFailed: (() -> Unit)?,
    ) {
        val postGate = AtomicBoolean(false)
        val postOnce: () -> Unit = {
            if (postGate.compareAndSet(false, true)) {
                postAction()
            } else {
                Log.w(TAG, "本次窗口内已发过帖，忽略重复 post")
            }
        }
        var gen = -1L
        var posted = false
        var disabled = false
        try {
            mutex.withLock {
                val postedRef = withContext(NonCancellable) {
                    disabled = IslandShizukuManager.setXmsfNetworkingEnabled(appContext, false)
                    if (!disabled) {
                        delay(CUT_RETRY_DELAY_MS)
                        disabled = IslandShizukuManager.setXmsfNetworkingEnabled(appContext, false)
                    }
                    if (disabled) {
                        cutActive = true
                        markRestorePending(appContext)
                    } else {
                        Log.w(TAG, "XMSF 离线窗口建立失败，改为直发")
                    }
                    postActionOnMainSync(postOnce, onComplete, onFailed)
                }
                posted = postedRef
                if (disabled && posted) gen = ++restoreGeneration
            }
            if (disabled && !posted) {
                restoreNow(appContext)
            } else if (disabled && gen > 0) {
                val holdMs = effectiveHoldMs(appContext)
                delay(holdMs)
                mutex.withLock {
                    if (gen != restoreGeneration) return@withLock
                    cutActive = false
                    val restored = withContext(NonCancellable) {
                        runCatching { IslandShizukuManager.setXmsfNetworkingEnabled(appContext, true) }
                            .onFailure { Log.e(TAG, "restore XMSF failed", it) }
                            .getOrDefault(false)
                    }
                    if (restored) clearRestorePending(appContext) else markRestorePending(appContext)
                }
            }
        } catch (cancelled: CancellationException) {
            if (disabled) {
                withContext(NonCancellable) { restoreNow(appContext) }
            }
            throw cancelled
        } catch (t: Throwable) {
            Log.e(TAG, "timed-cut failed, fallback post", t)
            if (disabled) restoreNow(appContext)
            runPostOnMain(postOnce, onComplete, onFailed, "fallback")
        }
    }

    private suspend fun restoreNow(appContext: Context) {
        restoreGeneration++
        val restored = runCatching { IslandShizukuManager.setXmsfNetworkingEnabled(appContext, true) }
            .onFailure { Log.e(TAG, "restoreNow failed", it) }
            .getOrDefault(false)
        cutActive = false
        if (restored) clearRestorePending(appContext) else markRestorePending(appContext)
    }

    private fun markRestorePending(context: Context) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_RESTORE_PENDING, true).apply()
        }
    }

    private fun clearRestorePending(context: Context) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_RESTORE_PENDING, false).apply()
        }
    }

    private fun postActionOnMainSync(
        postAction: () -> Unit,
        onComplete: (() -> Unit)?,
        onFailed: (() -> Unit)?,
    ): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try {
                postAction()
                onComplete?.invoke()
                true
            } catch (e: Throwable) {
                Log.e(TAG, "postAction failed on main", e)
                onFailed?.invoke()
                false
            }
        }
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val abandoned = AtomicBoolean(false)
        mainHandler.post {
            if (abandoned.get()) {
                latch.countDown()
                return@post
            }
            try {
                postAction()
                ok.set(true)
                onComplete?.invoke()
            } catch (e: Throwable) {
                Log.e(TAG, "postAction failed", e)
                onFailed?.invoke()
            } finally {
                latch.countDown()
            }
        }
        val finished = latch.await(8, TimeUnit.SECONDS)
        if (!finished) {
            abandoned.set(true)
            invokeOnMain(onFailed)
            return false
        }
        return ok.get()
    }

    private fun runPostOnMain(
        postAction: () -> Unit,
        onComplete: (() -> Unit)?,
        onFailed: (() -> Unit)?,
        reason: String,
    ) {
        mainHandler.post {
            try {
                postAction()
                onComplete?.invoke()
            } catch (e: Throwable) {
                Log.e(TAG, "post failed ($reason)", e)
                onFailed?.invoke()
            }
        }
    }

    private fun invokeOnMain(action: (() -> Unit)?) {
        if (action == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }
}
