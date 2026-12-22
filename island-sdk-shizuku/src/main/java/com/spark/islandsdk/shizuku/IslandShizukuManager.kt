package com.spark.islandsdk.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import rikka.sui.Sui
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.random.Random

/** Shizuku 授权流程结果。 */
enum class ShizukuAuthResult {
    /** 已授权可用 */
    Granted,
    /** 用户拒绝了本次授权弹窗 */
    Denied,
    /** 此前拒绝且不再询问，需在 Shizuku 管理器中手动重新授权 */
    NeedManualInManager,
    /** 已安装 Shizuku 管理器，但后台服务尚未启动 */
    ServiceNotRunning,
    /** 未检测到 Shizuku/Sui Binder（未安装或未激活） */
    BinderUnavailable,
    /** 等待用户授权超时 */
    TimedOut,
}

/**
 * IslandSDK Shizuku 管理器（对齐实况通知 `ShizukuManager`）。
 *
 * 负责：
 * - HiddenApiBypass 豁免与 Sui / Shizuku Binder 生命周期监听；
 * - 异步等待 Binder 与请求 Shizuku 授权；
 * - 三级降级切换小米 XMSF 网络状态（Binder 防火墙 → Shizuku UserService → Shizuku Shell）。
 */
object IslandShizukuManager {

    private const val TAG = "IslandShizukuManager"
    private const val XMSF_PACKAGE = "com.xiaomi.xmsf"
    private const val SHIZUKU_PKG_OFFICIAL = "moe.shizuku.privileged.api"
    private const val MAX_RETRIES = 2
    private const val RETRY_DELAY_MS = 200L
    private const val BINDER_WAIT_MS = 4_000L
    private const val PERMISSION_WAIT_MS = 20_000L

    private val listenersRegistered = AtomicBoolean(false)
    private val hiddenApiExempted = AtomicBoolean(false)
    private val deniedOnce = AtomicBoolean(false)
    private val hookedServiceCache = ConcurrentHashMap<String, Any>()

    @Volatile
    private var appPackageName: String? = null

    @Volatile
    private var binderFirewallUnsupported: Boolean = false

    @Volatile
    var onServiceDisconnectedCallback: (() -> Unit)? = null

    /**
     * 初始化 HiddenApiBypass、记录宿主包名并注册 Shizuku Binder 监听。
     * 幂等，可在 Application.onCreate 或 Activity.onCreate 中调用。
     */
    @JvmStatic
    fun init(context: Context) {
        val appContext = context.applicationContext
        appPackageName = appContext.packageName
        ensureHiddenApiExempt()
        ensureBinderListeners()
        runCatching { Sui.init(appContext.packageName) }
    }

    private fun ensureHiddenApiExempt() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hiddenApiExempted.compareAndSet(false, true)) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
                .onFailure { Log.w(TAG, "HiddenApiBypass failed: ${it.message}") }
        }
    }

    fun ensureBinderListeners() {
        if (!listenersRegistered.compareAndSet(false, true)) return
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                Log.d(TAG, "Shizuku binder received")
                hookedServiceCache.clear()
                binderFirewallUnsupported = false
            }
            Shizuku.addBinderDeadListener {
                Log.w(TAG, "Shizuku binder dead")
                hookedServiceCache.clear()
                notifyDisconnected()
            }
        }.onFailure {
            listenersRegistered.set(false)
            Log.w(TAG, "register Shizuku binder listeners failed: ${it.message}")
        }
    }

    suspend fun awaitBinder(context: Context? = null, timeoutMs: Long = BINDER_WAIT_MS): Boolean {
        if (context != null) init(context) else ensureBinderListeners()
        val pkg = context?.applicationContext?.packageName ?: appPackageName
        if (!pkg.isNullOrBlank()) {
            runCatching { Sui.init(pkg) }
        }
        if (safePingBinder()) return true
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val cleaned = AtomicBoolean(false)
                var listenerRef: Shizuku.OnBinderReceivedListener? = null
                fun cleanupListener() {
                    if (cleaned.compareAndSet(false, true)) {
                        listenerRef?.let { runCatching { Shizuku.removeBinderReceivedListener(it) } }
                    }
                }
                fun finish(value: Boolean) {
                    if (cont.isActive) {
                        cleanupListener()
                        cont.resume(value)
                    }
                }
                val listener = Shizuku.OnBinderReceivedListener { finish(true) }
                listenerRef = listener
                try {
                    Shizuku.addBinderReceivedListenerSticky(listener)
                } catch (t: Throwable) {
                    Log.w(TAG, "addBinderReceivedListenerSticky: ${t.message}")
                    finish(false)
                    return@suspendCancellableCoroutine
                }
                if (safePingBinder()) {
                    finish(true)
                }
                cont.invokeOnCancellation { cleanupListener() }
            }
        } == true && safePingBinder()
    }

    /** 请求 / 确认 Shizuku 授权（先等待 Binder 就绪，避免部分机型无响应）。 */
    suspend fun requestAuthorization(context: Context): ShizukuAuthResult {
        init(context)
        if (!awaitBinder(context)) {
            return if (isManagerInstalled(context)) {
                ShizukuAuthResult.ServiceNotRunning
            } else {
                ShizukuAuthResult.BinderUnavailable
            }
        }
        return try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                return ShizukuAuthResult.Granted
            }
            val shouldShowRationale = runCatching {
                Shizuku.shouldShowRequestPermissionRationale()
            }.getOrDefault(false)
            if (!shouldShowRationale && deniedOnce.get()) {
                return ShizukuAuthResult.NeedManualInManager
            }

            withTimeout(PERMISSION_WAIT_MS) {
                callbackFlow {
                    val requestCode = Random.nextInt(1, Int.MAX_VALUE)
                    val listener = Shizuku.OnRequestPermissionResultListener { code, grantResult ->
                        if (code != requestCode) return@OnRequestPermissionResultListener
                        val ok = grantResult == PackageManager.PERMISSION_GRANTED
                        deniedOnce.set(!ok)
                        trySend(if (ok) ShizukuAuthResult.Granted else ShizukuAuthResult.Denied)
                    }
                    Shizuku.addRequestPermissionResultListener(listener)
                    try {
                        Shizuku.requestPermission(requestCode)
                    } catch (t: Throwable) {
                        Log.e(TAG, "requestPermission failed: ${t.message}", t)
                        trySend(ShizukuAuthResult.BinderUnavailable)
                    }
                    awaitClose { Shizuku.removeRequestPermissionResultListener(listener) }
                }.catch { emit(ShizukuAuthResult.Denied) }.first()
            }
        } catch (_: TimeoutCancellationException) {
            Log.w(TAG, "authorization timed out")
            ShizukuAuthResult.TimedOut
        } catch (e: Throwable) {
            Log.e(TAG, "authorization check failed: ${e.message}", e)
            ShizukuAuthResult.BinderUnavailable
        }
    }

    @JvmStatic
    @JvmOverloads
    fun isShizukuRunning(context: Context? = null): Boolean {
        return try {
            val pkg = context?.applicationContext?.packageName ?: appPackageName
            if (!pkg.isNullOrBlank()) {
                runCatching { Sui.init(pkg) }
            }
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    @JvmOverloads
    fun hasPermission(context: Context? = null): Boolean {
        return try {
            if (context != null) init(context) else ensureBinderListeners()
            isShizukuRunning(context) &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun isManagerInstalled(context: Context): Boolean {
        return runCatching {
            listOf(SHIZUKU_PKG_OFFICIAL, "moe.shizuku.manager", "com.mesugaki.shizuku").any { pkg ->
                runCatching { context.packageManager.getPackageInfo(pkg, 0) != null }.getOrDefault(false)
            }
        }.getOrDefault(false)
    }

    /** 打开 Shizuku / Shizuku Next 管理器（优先直达授权管理页）。 */
    @JvmStatic
    fun openShizukuManager(context: Context): Boolean {
        val pm = context.packageManager
        val managerPackages = listOf(
            SHIZUKU_PKG_OFFICIAL,
            "moe.shizuku.manager",
            "com.mesugaki.shizuku",
        )
        val managerActivities = listOf(
            "moe.shizuku.manager.authorization.AuthorizationManagementActivity",
            "moe.shizuku.manager.MainActivity",
        )
        val candidates = buildList<Intent?> {
            for (pkg in managerPackages) {
                for (cls in managerActivities) {
                    add(
                        Intent(Intent.ACTION_MAIN).apply {
                            setClassName(pkg, cls)
                            addCategory(Intent.CATEGORY_LAUNCHER)
                        },
                    )
                }
                add(pm.getLaunchIntentForPackage(pkg))
            }
        }
        for (intent in candidates) {
            if (intent == null) continue
            if (pm.resolveActivity(intent, 0) == null && intent.component != null &&
                pm.resolveActivity(Intent(intent).setComponent(intent.component), 0) == null
            ) {
                continue
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    internal suspend fun setXmsfNetworkingEnabled(context: Context, enabled: Boolean): Boolean {
        val appContext = context.applicationContext
        init(appContext)
        try {
            if (!awaitBinder(appContext, 3_000L) ||
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                notifyDisconnected()
                return false
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Shizuku check error: ${e.message}", e)
            notifyDisconnected()
            return false
        }

        val uid = try {
            appContext.packageManager.getPackageUid(XMSF_PACKAGE, 0)
        } catch (_: Exception) {
            Log.w(TAG, "XMSF package not found")
            return false
        }

        // 1) 本地 Hook Binder 防火墙
        if (!binderFirewallUnsupported) {
            for (attempt in 0 until MAX_RETRIES) {
                try {
                    FirewallCompat.setPackageNetworkingEnabled(uid, enabled) { name, stub, label ->
                        getHookedService(name, stub, label)
                    }
                    Log.d(TAG, "FirewallCompat XMSF networking=$enabled")
                    return true
                } catch (t: Throwable) {
                    Log.w(TAG, "FirewallCompat failed attempt=${attempt + 1}: ${t.message}")
                    if (t.message?.contains("No compatible firewall") == true) {
                        binderFirewallUnsupported = true
                    }
                }
                if (attempt + 1 < MAX_RETRIES) delay(RETRY_DELAY_MS)
            }
        }

        // 2) Shizuku UserService
        for (attempt in 0 until MAX_RETRIES) {
            try {
                val service = ShizukuServiceConnection.getPrivilegedService(appContext)
                if (service.setPackageNetworkingEnabled(uid, enabled)) {
                    Log.d(TAG, "PrivilegedService XMSF networking=$enabled")
                    return true
                }
                Log.w(TAG, "PrivilegedService returned false attempt=${attempt + 1}")
            } catch (e: Exception) {
                Log.w(TAG, "PrivilegedService failed attempt=${attempt + 1}: ${e.message}")
            }
            if (attempt + 1 < MAX_RETRIES) delay(RETRY_DELAY_MS)
        }

        // 3) Shizuku Shell iptables
        if (XmsfShellNetworkCut.setUidNetworkingEnabled(uid, enabled)) {
            Log.i(TAG, "Shell iptables XMSF networking=$enabled")
            return true
        }

        Log.e(TAG, "XMSF networking=$enabled failed on all backends (binder + UserService + shell)")
        binderFirewallUnsupported = false
        return false
    }

    private fun safePingBinder(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun notifyDisconnected() {
        runCatching { onServiceDisconnectedCallback?.invoke() }
    }

    private fun getHookedService(serviceName: String, stubClassName: String, label: String): Any {
        hookedServiceCache[serviceName]?.let { return it }
        return synchronized(this) {
            hookedServiceCache[serviceName]?.let { return@synchronized it }
            val originalBinder = SystemServiceHelper.getSystemService(serviceName)
                ?: throw IllegalStateException("$serviceName binder null")
            val stubClass = Class.forName(stubClassName)
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val originalService = asInterface.invoke(null, originalBinder)
                ?: throw RuntimeException("$label original asInterface null")
            val asBinder = originalService.javaClass.getMethod("asBinder")
            val serviceBinder = asBinder.invoke(originalService) as? IBinder
                ?: throw RuntimeException("$label asBinder null")
            val wrapped = ShizukuBinderWrapper(serviceBinder)
            val service = asInterface.invoke(null, wrapped)
                ?: throw RuntimeException("$label wrapped asInterface null")
            hookedServiceCache[serviceName] = service
            service
        }
    }
}
