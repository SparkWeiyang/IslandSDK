# IslandSDK（实况通知 SDK）

开源、轻量、模块化的 Android 实况通知上岛 SDK，包含完整交互式 Demo App（`com.spark.islandsdk`）。

> **版本说明（v2.1.0）**：
> - 自 v2.0.0 起，**实况通知本体（`com.spark.noticeflow`）不再作为 SDK 宿主对外提供绑定服务**；新的 **IslandSDK** 采用「应用直发优先 + 实况蓝岛 vivo 原子岛公开调用」两段式架构。
> - **v2.1.0** 完整引入原版 `:focus-api` 模块，小米澎湃 OS 3+ 超级岛引擎（`SuperIslandEngine`）全面对齐 `FocusNotification.createV3` 协议（含持久化自增 `sequence`、`reopen`、防闪烁节流、`HyperIslandChannels` 渠道管理、`HyperIslandIcons` 图标缓存），并开放 `SuperIslandPostDelegate` 扩展钩子以便宿主侧按需挂载 Shizuku 校验/放行逻辑。

## 架构总览（两大部分）

| 部分 | 通道 | 适用系统 / 机型 | 是否需要安装宿主 App | 说明 |
| --- | --- | --- | --- | --- |
| **第一部分：应用直接自己上岛** | `IslandChannel.LIVE_UPDATE` | Android 16+（API 36+）原生 / ColorOS / One UI 等 | **不需要** | 使用 `POST_PROMOTED_NOTIFICATIONS`、`Notification.ProgressStyle`、`android.title.capsule` 直发实况通知；Android 16 以下自动降级为标准持续通知 |
| **第一部分：应用直接自己上岛** | `IslandChannel.SUPER_ISLAND` | 小米 / Redmi / POCO 澎湃 OS 3+（HyperOS 3+） | **不需要** | 内置 `:focus-api`（`FocusNotification.createV3`）完整 V3 焦点协议（大岛/小岛双态、`chatInfo`、`multiProgressInfo`、`textButton`），支持 `SuperIslandPostDelegate` 挂载自定义发布前/校验后钩子 |
| **第二部分：实况蓝岛代理上岛** | `IslandChannel.BLUE_ISLAND` | vivo / iQOO OriginOS 原子岛 | 需要安装公开版「**实况蓝岛**」（`com.linecorp.linemanth`） | 通过公开 `ContentProvider` (`content://com.linecorp.linemanth.island.provider`) 调用实况蓝岛在 vivo OriginOS 原子岛展示、更新与撤回 |

使用 `IslandChannel.AUTO`（默认）时，`IslandRouter` 按当前设备能力自动路由：**澎湃 OS 3+（已授权焦点通知）→ 超级岛**，**vivo/iQOO（实况蓝岛已就绪）→ 实况蓝岛**，**其余设备 → Android 16+ Live Update（低版本优雅降级）**。

## 快速开始

### 1. 引入模块

将本仓库中的 `:focus-api` 与 `:island-sdk` 模块作为子模块引入，或执行 `./gradlew :focus-api:publishToMavenLocal :island-sdk:publishToMavenLocal` 发布到本地 Maven 后添加依赖：

```kotlin
dependencies {
    implementation("com.spark.islandsdk:island-sdk:2.1.0")
}
```

### 2. 三行代码上岛（智能路由）

```kotlin
val result = IslandSdk.show(
    context,
    IslandRequest(
        sessionId = "order_01",
        title = "外卖配送中",
        body = "骑手距您 320 米，预计 3 分钟送达",
        shortText = "距您320米",
        scene = IslandScene.PROGRESS,
        progress = 68,
    ),
)
```

### 3. 指定通道调用

```kotlin
// 第一部分：强制使用 Android 16+ 标准 Live Update 直发
IslandSdk.show(context, request.copy(channel = IslandChannel.LIVE_UPDATE))

// 第一部分：强制使用小米澎湃 OS 3+ 超级岛直发（Focus V3）
IslandSdk.show(context, request.copy(channel = IslandChannel.SUPER_ISLAND))

// 第二部分：强制通过「实况蓝岛」在 vivo OriginOS 原子岛展示
IslandSdk.show(context, request.copy(channel = IslandChannel.BLUE_ISLAND))

// 撤回指定会话
IslandSdk.dismiss(context, sessionId = "order_01")
```

### 4. 小米超级岛扩展钩子（`SuperIslandPostDelegate`）

若宿主 App 需要在超级岛发送前执行自定义准备逻辑，或在发送后 1.2 秒收到系统存活校验回调，可在 `Application.onCreate()` 注册 `SuperIslandEngine.postDelegate`：

```kotlin
SuperIslandEngine.postDelegate = object : SuperIslandPostDelegate {
    override fun onBeforePost(context: Context, request: IslandRequest, isFirstShow: Boolean) {
        // 发送前自定义处理（例如按需初始化本地 Shizuku 流程）
    }

    override fun onPostVerified(context: Context, request: IslandRequest, alive: Boolean) {
        // 约 1.2s 后系统存活状态回调：alive == true 表示焦点通知仍在线
    }
}
```

### 5. 设备能力与权限探测

```kotlin
val caps = IslandSdk.probeCapabilities(context)
// caps.liveUpdateSupported / caps.liveUpdatePermissionGranted
// caps.superIslandSupported / caps.superIslandPermissionGranted
// caps.blueIsland.installed / caps.blueIsland.isReady
// caps.recommendedChannel
```

## Demo App（`com.spark.islandsdk`）

仓库内 `:demo` 模块提供完整的 Jetpack Compose Material 3 测试应用（包名 `com.spark.islandsdk`），支持：
- 一键探测本机 Live Update / 澎湃超级岛 / 实况蓝岛能力与权限，并直达对应系统设置页
- 切换 `AUTO` / `LIVE_UPDATE` / `SUPER_ISLAND` / `BLUE_ISLAND` 通道与场景模板
- 实时编辑标题、正文、胶囊短文案、进度条，支持「自动进度演示」与岛内交互按键回调
- 实时查看每次 SDK 调用的状态码与结果日志

## 构建与测试

```bash
# 运行 SDK 单元测试
./gradlew :island-sdk:testDebugUnitTest

# 构建 Demo APK (com.spark.islandsdk)
./gradlew :demo:assembleDebug
```

## 在线文档

- 官网接入指南：[https://skcts.top/doc/](https://skcts.top/doc/)
- Markdown 文档：[https://skcts.top/doc/SDK_GUIDE.md](https://skcts.top/doc/SDK_GUIDE.md)

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
