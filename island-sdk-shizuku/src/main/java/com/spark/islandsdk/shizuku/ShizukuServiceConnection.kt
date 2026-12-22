package com.spark.islandsdk.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

/**
 * 绑定 IslandSDK Shizuku UserService（[PrivilegedServiceImpl]）。
 * 使用宿主应用运行时的 `context.packageName` 构造 ComponentName，支持任意接入方应用。
 */
internal object ShizukuServiceConnection {
    private const val TAG = "IslandShizukuConn"
    private const val PING_INTERVAL_MS = 5000L
    private const val BIND_TIMEOUT_MS = 10000L

    private val serviceMutex = Mutex()
    private var cachedService: IIslandPrivilegedService? = null
    private var lastPingAttempt = 0L

    private val logCallback = object : IIslandLogCallback.Stub() {
        override fun log(level: Int, tag: String?, message: String?) {
            val safeTag = tag ?: "IslandPrivService"
            val safeMsg = message ?: ""
            when (level) {
                2 -> Log.w(safeTag, safeMsg)
                3 -> Log.e(safeTag, safeMsg)
                else -> Log.d(safeTag, safeMsg)
            }
        }
    }

    suspend fun getPrivilegedService(context: Context): IIslandPrivilegedService {
        val appContext = context.applicationContext
        serviceMutex.withLock {
            cachedService?.let { cached ->
                val now = System.currentTimeMillis()
                if (now - lastPingAttempt > PING_INTERVAL_MS) {
                    try {
                        if (cached.asBinder().pingBinder()) {
                            lastPingAttempt = now
                            return cached
                        }
                    } catch (_: Throwable) {
                    }
                    lastPingAttempt = now
                    cachedService = null
                } else {
                    return cached
                }
            }
            return establishServiceConnection(appContext).also {
                lastPingAttempt = System.currentTimeMillis()
            }
        }
    }

    private suspend fun establishServiceConnection(appContext: Context): IIslandPrivilegedService {
        val isDebuggable = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return withTimeoutOrNull(BIND_TIMEOUT_MS.milliseconds) {
            suspendCancellableCoroutine { continuation ->
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        if (service == null) {
                            continuation.resumeWithException(Exception("空 binder"))
                            return
                        }
                        val privileged = IIslandPrivilegedService.Stub.asInterface(service)
                        runCatching { privileged.setLogCallback(logCallback) }
                        cachedService = privileged
                        continuation.resume(privileged)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        cachedService = null
                    }
                }
                val args = Shizuku.UserServiceArgs(
                    ComponentName(appContext.packageName, PrivilegedServiceImpl::class.java.name),
                )
                    .daemon(true)
                    .processNameSuffix("islandsdk_privileged")
                    .debuggable(isDebuggable)
                    .version(1)
                try {
                    Shizuku.bindUserService(args, connection)
                } catch (e: Throwable) {
                    continuation.resumeWithException(e)
                }
                continuation.invokeOnCancellation {
                    runCatching { Shizuku.unbindUserService(args, connection, true) }
                }
            }
        } ?: throw Exception("Service 绑定超时 ${BIND_TIMEOUT_MS}ms")
    }
}
