package com.spark.islandsdk.demo

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.spark.islandsdk.IslandAction
import com.spark.islandsdk.IslandChannel
import com.spark.islandsdk.IslandRequest
import com.spark.islandsdk.IslandScene
import com.spark.islandsdk.IslandSdk
import com.spark.islandsdk.direct.HyperCapability
import com.spark.islandsdk.shizuku.IslandShizukuManager
import com.spark.islandsdk.shizuku.ShizukuAuthResult
import com.spark.islandsdk.shizuku.SuperIslandShizukuDelegate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SuperIslandShizukuDelegate.install(applicationContext)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colorScheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                }
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colorScheme) {
                IslandDemoScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun IslandDemoScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logs by DemoEventBus.logs.collectAsState()

    var caps by remember { mutableStateOf(IslandSdk.probeCapabilities(context)) }
    var shizukuEnabled by remember { mutableStateOf(SuperIslandShizukuDelegate.isInstalled()) }
    var shizukuRunning by remember { mutableStateOf(IslandShizukuManager.isShizukuRunning(context)) }
    var shizukuGranted by remember { mutableStateOf(IslandShizukuManager.hasPermission(context)) }
    var selectedChannel by remember { mutableStateOf(IslandChannel.AUTO) }
    var selectedScene by remember { mutableStateOf(IslandScene.PROGRESS) }
    var sessionId by remember { mutableStateOf("demo_order_01") }
    var title by remember { mutableStateOf("外卖配送中") }
    var body by remember { mutableStateOf("骑手距您 320 米，预计 3 分钟送达") }
    var shortText by remember { mutableStateOf("距您320米") }
    var enableProgress by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(62f) }
    var progressJob by remember { mutableStateOf<Job?>(null) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        caps = IslandSdk.probeCapabilities(context)
                        shizukuEnabled = SuperIslandShizukuDelegate.isInstalled()
                        shizukuRunning = IslandShizukuManager.isShizukuRunning(context)
                        shizukuGranted = IslandShizukuManager.hasPermission(context)
        DemoEventBus.append("权限", if (granted) "已授予通知权限" else "通知权限被拒绝", ok = granted)
    }

    fun buildRequest(overrideProgress: Int? = null): IslandRequest {
        val tapIntent = PendingIntent.getActivity(
            context,
            101,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val completeIntent = PendingIntent.getBroadcast(
            context,
            102,
            Intent(context, DemoActionReceiver::class.java).apply {
                action = DemoActionReceiver.ACTION_COMPLETE
                putExtra(DemoActionReceiver.EXTRA_SESSION_ID, sessionId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissIntent = PendingIntent.getBroadcast(
            context,
            103,
            Intent(context, DemoActionReceiver::class.java).apply {
                action = DemoActionReceiver.ACTION_DISMISSED
                putExtra(DemoActionReceiver.EXTRA_SESSION_ID, sessionId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val effectiveProgress = overrideProgress ?: if (enableProgress) progress.roundToInt() else null
        return IslandRequest(
            sessionId = sessionId.ifBlank { "demo_order_01" },
            title = title.ifBlank { "IslandSDK 测试" },
            body = body,
            shortText = shortText,
            scene = selectedScene,
            channel = selectedChannel,
            progress = effectiveProgress,
            progressMax = 100,
            smallIconRes = R.drawable.ic_island_demo,
            accentColor = 0xFF2563EB.toInt(),
            contentIntent = tapIntent,
            dismissIntent = dismissIntent,
            actions = listOf(IslandAction(label = "完成并撤回", pendingIntent = completeIntent)),
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("IslandSDK Demo", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "com.spark.islandsdk · v${IslandSdk.SDK_VERSION}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = {
                        caps = IslandSdk.probeCapabilities(context)
                        shizukuEnabled = SuperIslandShizukuDelegate.isInstalled()
                        shizukuRunning = IslandShizukuManager.isShizukuRunning(context)
                        shizukuGranted = IslandShizukuManager.hasPermission(context)
                        DemoEventBus.append("能力探测", "已刷新设备与通道状态，推荐通道=${caps.recommendedChannel}")
                    }) {
                        Text("刷新探测")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 设备能力探测卡
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("设备能力与两大部分通道", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${caps.manufacturer} (${caps.brand}) · Android API ${caps.apiLevel} · 推荐：${caps.recommendedChannel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider()
                    CapabilityRow(
                        title = "第一部分 · Android 16 Live Update（直发）",
                        detail = if (caps.liveUpdateSupported) {
                            if (caps.liveUpdatePermissionGranted) "已支持且已授权" else "已支持，待开启实况通知权限"
                        } else {
                            "当前 API ${caps.apiLevel} < 36（将优雅降级为持续通知）"
                        },
                        actionText = "权限设置",
                        onAction = { IslandSdk.liveUpdate.openPromotedNotificationSettings(context) },
                    )
                    CapabilityRow(
                        title = "第一部分 · 澎湃 OS 3+ 超级岛（直发）",
                        detail = if (caps.superIslandSupported) {
                            if (caps.superIslandPermissionGranted) "超级岛可用且已授权焦点通知" else "设备支持，待开启焦点通知权限"
                        } else {
                            "当前设备未检测到 HyperOS 3+ 超级岛"
                        },
                        actionText = "焦点权限",
                        onAction = { HyperCapability.openFocusPermissionSettings(context) },
                    )
                    CapabilityRow(
                        title = "超级岛 Shizuku 过审（island-sdk-shizuku）",
                        detail = when {
                            !shizukuEnabled -> "已关闭（当前使用直发委托）"
                            shizukuGranted -> "已授权就绪 · 保持窗口 ${SuperIslandShizukuDelegate.effectiveHoldMs(context)}ms"
                            shizukuRunning -> "Shizuku 已运行，点击右侧申请授权"
                            IslandShizukuManager.isManagerInstalled(context) -> "已安装 Shizuku，但服务未启动"
                            else -> "未检测到 Shizuku（未授权时自动降级直发）"
                        },
                        actionText = if (shizukuGranted) "恢复网络" else "Shizuku 授权",
                        onAction = {
                            if (shizukuGranted) {
                                SuperIslandShizukuDelegate.restoreIfNeeded(context)
                                DemoEventBus.append("Shizuku", "已触发 XMSF 兜底恢复")
                            } else {
                                scope.launch {
                                    val r = IslandShizukuManager.requestAuthorization(context)
                                    shizukuRunning = IslandShizukuManager.isShizukuRunning(context)
                                    shizukuGranted = IslandShizukuManager.hasPermission(context)
                                    DemoEventBus.append("Shizuku", "授权结果：$r", ok = r == ShizukuAuthResult.Granted)
                                    if (r == ShizukuAuthResult.ServiceNotRunning || r == ShizukuAuthResult.NeedManualInManager) {
                                        IslandShizukuManager.openShizukuManager(context)
                                    }
                                }
                            }
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "启用超级岛 Shizuku 过审委托",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = shizukuEnabled,
                            onCheckedChange = { checked ->
                                shizukuEnabled = checked
                                if (checked) {
                                    SuperIslandShizukuDelegate.install(context)
                                    DemoEventBus.append("Shizuku", "已挂载 SuperIslandShizukuDelegate")
                                } else {
                                    SuperIslandShizukuDelegate.uninstall()
                                    DemoEventBus.append("Shizuku", "已切换回直发委托 (DIRECT)")
                                }
                            },
                        )
                    }
                    CapabilityRow(
                        title = "第二部分 · 实况蓝岛（vivo 原子岛调用）",
                        detail = when {
                            !caps.blueIsland.installed -> "未安装实况蓝岛 (com.linecorp.linemanth)"
                            caps.blueIsland.isReady -> "已就绪 · 协议 v${caps.blueIsland.protocolVersion}"
                            else -> "已安装，请在实况蓝岛内开启通知/原子岛权限"
                        },
                        actionText = "打开蓝岛",
                        onAction = {
                            val opened = IslandSdk.blueIsland.openBlueIsland(context)
                            DemoEventBus.append("实况蓝岛", if (opened) "已打开实况蓝岛" else "未安装实况蓝岛", ok = opened)
                        },
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        FilledTonalButton(
                            onClick = { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("请求应用通知权限 (POST_NOTIFICATIONS)")
                        }
                    }
                }
            }

            // 2. 通道与场景配置卡
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("上岛参数配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                    Text("目标通道", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            IslandChannel.AUTO to "智能路由",
                            IslandChannel.LIVE_UPDATE to "Live Update 直发",
                            IslandChannel.SUPER_ISLAND to "超级岛直发",
                            IslandChannel.BLUE_ISLAND to "实况蓝岛 (vivo)",
                        ).forEach { (ch, label) ->
                            FilterChip(
                                selected = selectedChannel == ch,
                                onClick = { selectedChannel = ch },
                                label = { Text(label) },
                            )
                        }
                    }

                    Text("场景模板", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            IslandScene.PROGRESS to "进度",
                            IslandScene.MESSAGE to "消息",
                            IslandScene.NAVIGATION to "导航",
                            IslandScene.CUSTOM to "自定义",
                        ).forEach { (sc, label) ->
                            FilterChip(
                                selected = selectedScene == sc,
                                onClick = { selectedScene = sc },
                                label = { Text(label) },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = sessionId,
                        onValueChange = { sessionId = it },
                        label = { Text("会话 ID (sessionId)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("标题 (title)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("正文 (body)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = shortText,
                        onValueChange = { shortText = it },
                        label = { Text("胶囊短文案 (shortText，最多 12 字)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("携带进度条 (${progress.roundToInt()}%)")
                        Switch(checked = enableProgress, onCheckedChange = { enableProgress = it })
                    }
                    if (enableProgress) {
                        Slider(
                            value = progress,
                            onValueChange = { progress = it },
                            valueRange = 0f..100f,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                val res = IslandSdk.show(context, buildRequest())
                                DemoEventBus.append(
                                    tag = res.channelUsed?.name ?: selectedChannel.name,
                                    message = "[${res.status}] ${res.message}" + (res.errorCode?.let { " ($it)" } ?: ""),
                                    ok = res.ok,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("发送 / 更新上岛")
                        }
                        FilledTonalButton(
                            onClick = {
                                progressJob?.cancel()
                                enableProgress = true
                                progressJob = scope.launch {
                                    for (p in 0..100 step 20) {
                                        progress = p.toFloat()
                                        val res = IslandSdk.show(context, buildRequest(overrideProgress = p))
                                        DemoEventBus.append(
                                            tag = "进度演示",
                                            message = "$p% -> [${res.channelUsed}/${res.status}] ${res.message}",
                                            ok = res.ok,
                                        )
                                        if (!res.ok) break
                                        delay(700L)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("自动进度演示")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                progressJob?.cancel()
                                val res = IslandSdk.dismiss(context, sessionId.ifBlank { "demo_order_01" }, selectedChannel)
                                DemoEventBus.append(
                                    tag = "撤回",
                                    message = "[${res.channelUsed}/${res.status}] ${res.message}",
                                    ok = res.ok,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("撤回当前岛")
                        }
                        OutlinedButton(
                            onClick = {
                                progressJob?.cancel()
                                val results = IslandSdk.dismissAll(context)
                                DemoEventBus.append("全部撤回", "已执行 ${results.size} 个通道撤回")
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("全部撤回")
                        }
                    }
                }
            }

            // 3. 实时调用日志卡
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("调用日志", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { DemoEventBus.clear() }) {
                            Text("清空")
                        }
                    }
                    if (logs.isEmpty()) {
                        Text(
                            "暂无日志，点击上方「发送 / 更新上岛」开始测试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        logs.forEach { item ->
                            Text(
                                text = "${item.time} [${item.tag}] ${item.message}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = if (item.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CapabilityRow(
    title: String,
    detail: String,
    actionText: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onAction) {
            Text(actionText)
        }
    }
}
