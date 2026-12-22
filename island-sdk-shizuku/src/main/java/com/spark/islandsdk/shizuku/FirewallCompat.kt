package com.spark.islandsdk.shizuku

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 本地 Hook 防火墙 API（经 Shizuku Binder 包装后调用系统 connectivity / network_management）。
 * 对齐实况通知原版 `FirewallCompat`：
 * - 优先尝试 OEM_DENY chain 9/8/7 与 `replaceFirewallChain`；
 * - 兼容新旧 ROM 的 public / declared 防火墙方法；
 * - 失败时汇总本机可用 *Firewall* 方法，便于排查与适配。
 */
internal object FirewallCompat {

    private const val RULE_DEFAULT = 0
    private const val RULE_ALLOW = 1
    private const val RULE_DENY = 2

    /** HyperOS / MIUI 常见 OEM deny 链：优先 9，兼容 8/7 */
    private val OEM_DENY_CHAINS = intArrayOf(9, 8, 7)

    data class ServiceBackend(
        val serviceName: String,
        val stubClassName: String,
        val label: String,
    )

    val serviceBackends = listOf(
        ServiceBackend(
            serviceName = "connectivity",
            stubClassName = "android.net.IConnectivityManager\$Stub",
            label = "ConnectivityManager",
        ),
        ServiceBackend(
            serviceName = "network_management",
            stubClassName = "android.os.INetworkManagementService\$Stub",
            label = "NetworkManagementService",
        ),
    )

    fun setPackageNetworkingEnabled(
        uid: Int,
        enabled: Boolean,
        serviceFetcher: (serviceName: String, stubClassName: String, label: String) -> Any,
    ) {
        val failures = mutableListOf<String>()
        for (backend in serviceBackends) {
            try {
                val service = serviceFetcher(backend.serviceName, backend.stubClassName, backend.label)
                applyFirewallRule(service, uid, enabled)
                return
            } catch (t: Throwable) {
                val available = summarizeFirewallMethods(backend, serviceFetcher)
                failures += buildString {
                    append("${backend.label}: ${t.message}")
                    if (available.isNotBlank()) append(" | available=$available")
                }
            }
        }
        throw IllegalStateException(
            "No compatible firewall backend for uid=$uid. ${failures.joinToString(" || ")}",
        )
    }

    private fun applyFirewallRule(service: Any, uid: Int, enabled: Boolean) {
        val modernRule = if (enabled) RULE_DEFAULT else RULE_DENY
        val legacyRule = if (enabled) RULE_ALLOW else RULE_DENY
        val failures = mutableListOf<String>()

        for (chain in OEM_DENY_CHAINS) {
            if (!enabled) {
                runCatching {
                    callMethodResilient(service, listOf("setFirewallChainEnabled"), chain, true)
                }.onFailure { failures += "setFirewallChainEnabled($chain): ${it.message}" }
            }

            val modernAttempts = listOf(
                {
                    callMethodResilient(
                        service,
                        listOf("setUidFirewallRule", "setFirewallUidRule"),
                        chain,
                        uid,
                        modernRule,
                    )
                },
                {
                    callMethodResilient(
                        service,
                        listOf("setUidFirewallRules", "setFirewallUidRules"),
                        chain,
                        intArrayOf(uid),
                        intArrayOf(modernRule),
                    )
                },
                {
                    if (enabled) {
                        callMethodResilient(
                            service,
                            listOf("replaceFirewallChain"),
                            chain,
                            IntArray(0),
                        )
                    } else {
                        callMethodResilient(
                            service,
                            listOf("replaceFirewallChain"),
                            chain,
                            intArrayOf(uid),
                        )
                    }
                },
            )
            if (runAttempts(modernAttempts, failures)) return
        }

        if (!enabled) {
            runCatching {
                callMethodResilient(service, listOf("setFirewallEnabled"), true)
            }.onFailure { failures += "setFirewallEnabled: ${it.message}" }
        }

        val legacyAttempts = listOf(
            {
                callMethodResilient(
                    service,
                    listOf("setUidFirewallRule", "setFirewallUidRule"),
                    uid,
                    enabled,
                )
            },
            {
                callMethodResilient(
                    service,
                    listOf("setUidFirewallRule", "setFirewallUidRule"),
                    uid,
                    legacyRule,
                )
            },
            {
                callMethodResilient(
                    service,
                    listOf("setUidFirewallRules", "setFirewallUidRules"),
                    intArrayOf(uid),
                    intArrayOf(legacyRule),
                )
            },
        )
        if (runAttempts(legacyAttempts, failures)) return

        throw IllegalStateException(
            "No compatible firewall API on ${service.javaClass.name}. ${failures.joinToString(" || ")}",
        )
    }

    private fun runAttempts(attempts: List<() -> String>, failures: MutableList<String>): Boolean {
        for (attempt in attempts) {
            try {
                attempt.invoke()
                return true
            } catch (t: Throwable) {
                failures += t.message ?: t.javaClass.name
            }
        }
        return false
    }

    private fun callMethodResilient(target: Any, methodNames: List<String>, vararg args: Any): String {
        val methods = buildList {
            for (methodName in methodNames) {
                addAll(findMethods(target.javaClass, methodName, args.size))
            }
        }
        if (methods.isEmpty()) {
            throw NoSuchMethodException(
                "Could not find ${methodNames.joinToString()} with ${args.size} args on ${target.javaClass.name}",
            )
        }
        var lastError: Throwable? = null
        for (method in methods) {
            try {
                invokeMethod(target, method, args)
                return method.name
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: NoSuchMethodException(methodNames.joinToString())
    }

    private fun findMethods(clazz: Class<*>, methodName: String, paramCount: Int): List<Method> {
        val fromPublic = clazz.methods.filter { it.name == methodName && it.parameterCount == paramCount }
        val fromDeclared = runCatching {
            clazz.declaredMethods.filter { it.name == methodName && it.parameterCount == paramCount }
        }.getOrDefault(emptyList())
        return (fromPublic + fromDeclared).distinctBy {
            "${it.declaringClass.name}.${it.name}:${it.parameterTypes.joinToString()}"
        }
    }

    private fun invokeMethod(target: Any, method: Method, args: Array<out Any>) {
        method.isAccessible = true
        val adaptedArgs = Array(args.size) { index ->
            val arg = args[index]
            val expected = method.parameterTypes[index]
            when {
                expected == Int::class.javaPrimitiveType -> when (arg) {
                    is Int -> arg
                    is Boolean -> if (arg) 1 else 0
                    is Number -> arg.toInt()
                    else -> throw IllegalArgumentException("Unsupported arg $arg for int")
                }
                expected == Boolean::class.javaPrimitiveType -> when (arg) {
                    is Boolean -> arg
                    is Number -> arg.toInt() != 0
                    else -> throw IllegalArgumentException("Unsupported arg $arg for boolean")
                }
                expected == IntArray::class.java -> when (arg) {
                    is IntArray -> arg
                    is Array<*> -> IntArray(arg.size) { i -> (arg[i] as Number).toInt() }
                    else -> throw IllegalArgumentException("Unsupported arg $arg for int[]")
                }
                expected.isInstance(arg) -> arg
                else -> throw IllegalArgumentException("Arg $arg does not match ${expected.name}")
            }
        }
        try {
            method.invoke(target, *adaptedArgs)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    private fun summarizeFirewallMethods(
        backend: ServiceBackend,
        serviceFetcher: (serviceName: String, stubClassName: String, label: String) -> Any,
    ): String {
        return runCatching {
            val service = serviceFetcher(backend.serviceName, backend.stubClassName, backend.label)
            val clazz = service.javaClass
            val all = (clazz.methods.toList() + runCatching { clazz.declaredMethods.toList() }.getOrDefault(emptyList()))
                .filter { method ->
                    val n = method.name
                    n.contains("Firewall", ignoreCase = true) ||
                        n.contains("UidRule", ignoreCase = true) ||
                        n.contains("NetMap", ignoreCase = true) ||
                        n.equals("replaceFirewallChain", ignoreCase = true)
                }
                .distinctBy { "${it.name}:${it.parameterTypes.joinToString { p -> p.simpleName }}" }
                .sortedWith(compareBy({ it.name }, { it.parameterCount }))
            all.joinToString("; ") { method ->
                val params = method.parameterTypes.joinToString(",") { it.simpleName }
                "${method.name}($params)"
            }
        }.getOrElse { "" }
    }
}
