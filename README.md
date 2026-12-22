# IslandSDK（实况通知 SDK）

开源、轻量、模块化的 Android 实况通知上岛 SDK，包含完整的三端上岛实现、小米超级岛 Shizuku 扩展模块与交互式 Demo App（`com.spark.islandsdk`）。

> **版本说明（v2.2.0）**：
> - 自 v2.0.0 起，**实况通知本体（`com.spark.noticeflow`）不再作为 SDK 宿主对外提供绑定服务**；新版 **IslandSDK** 采用「应用直发优先 + 实况蓝岛 vivo 原子岛公开调用」两段式架构。
> - **v2.1.0** 完整引入原版 `:focus-api` 模块，小米澎湃 OS 3+ 超级岛引擎（`SuperIslandEngine`）全面对齐 `FocusNotification.createV3` 协议，并开放 `SuperIslandPostDelegate` 扩展钩子。
> - **v2.2.0** 正式新增 **`:island-sdk-shizuku`** 模块，一行接入小米澎湃 OS 3+ 超级岛 Shizuku 过审流程（三级降级防火墙/UserService/Shell 断网窗口 + 自适应保持时长 + 兜底恢复），同时补齐全部库模块 `maven-publish`、JitPack 配置与 GitHub Release 正式产物（AAR / Maven Bundle / Demo APK）。

## 模块与架构总览

| 模块 | Maven 坐标 | 说明 |
| --- | --- | --- |
| `:focus-api` | `com.spark.islandsdk:focus-api:2.2.0` | 小米澎湃 Focus V3 焦点通知协议模型与构造器 |
| `:island-sdk` | `com.spark.islandsdk:island-sdk:2.2.0` | 核心 SDK（Android 16+ Live Update、澎湃超级岛引擎、vivo 实况蓝岛客户端、智能路由） |
| `:island-sdk-shizuku` | `com.spark.islandsdk:island-sdk-shizuku:2.2.0` | **可选扩展**：小米澎湃超级岛 Shizuku 过审委托（`SuperIslandShizukuDelegate` + `IslandShizukuManager`） |
| `:demo` | `com.spark.islandsdk` (APK) | 交互式演示应用，已集成全部三通道与 Shizuku 过审控制 |

| 部分 | 通道 | 适用系统 / 机型 | 是否需要宿主 App | 说明 |
| --- | --- | --- | --- | --- |
| **第一部分：应用直接上岛** | `IslandChannel.LIVE_UPDATE` | Android 16+（API 36+）原生 / ColorOS / One UI 等 | **不需要** | 使用 `POST_PROMOTED_NOTIFICATIONS`、`Notification.ProgressStyle`、`android.title.capsule` 直发实况通知；Android 16 以下自动降级为标准持续通知 |
| **第一部分：应用直接上岛** | `IslandChannel.SUPER_ISLAND` | 小米 / Redmi / POCO 澎湃 OS 3+（HyperOS 3+） | **不需要**（可选 Shizuku） | 内置 `:focus-api`（`FocusNotification.createV3`）完整 V3 焦点协议；搭配 `:island-sdk-shizuku` 可自动完成 Shizuku 离线鉴权窗口与存活校验 |
| **第二部分：实况蓝岛代理上岛** | `IslandChannel.BLUE_ISLAND` | vivo / iQOO OriginOS 原子岛 | 需要公开版「**实况蓝岛**」（`com.linecorp.linemanth`） | 通过公开 `ContentProvider` (`content://com.linecorp.linemanth.island.provider`) 调用实况蓝岛展示、更新与撤回 |

## 快速开始

### 1. 引入依赖

#### 方式 A：通过 JitPack 引入（推荐）

在 `settings.gradle.kts` 中加入 JitPack 仓库：

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

在模块 `build.gradle.kts` 中添加依赖：

```kotlin
dependencies {
    // 核心 SDK（已传递包含 focus-api）
    implementation("com.github.SparkWeiyang.IslandSDK:island-sdk:v2.2.0")

    // 可选：小米澎湃 OS 3+ 超级岛 Shizuku 过审模块
    implementation("com.github.SparkWeiyang.IslandSDK:island-sdk-shizuku:v2.2.0")
}
```

#### 方式 B：使用 GitHub Release 正式产物 / 本地 Maven

从 [GitHub Releases](https://github.com/SparkWeiyang/IslandSDK/releases) 下载：
- `IslandSDK-Demo-v2.2.0.apk`（可直接安装测试的 Demo 应用）
- `island-sdk-2.2.0.aar` / `island-sdk-shizuku-2.2.0.aar` / `focus-api-2.2.0.aar`
- `IslandSDK-maven-local-2.2.0.zip`（解压到 `~/.m2/repository` 后即可用 `mavenLocal()` 引入 `com.spark.islandsdk:island-sdk:2.2.0` 与 `com.spark.islandsdk:island-sdk-shizuku:2.2.0`）

或源码发布到本地 Maven：

```bash
./gradlew :focus-api:publishToMavenLocal :island-sdk:publishToMavenLocal :island-sdk-shizuku:publishToMavenLocal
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

### 3. 一行启用小米澎湃超级岛 Shizuku 过审（可选）

引入 `:island-sdk-shizuku` 后，在 `Application.onCreate()` 或主页面调用：

```kotlin
// 1. 挂载官方 Shizuku 过审委托（未授权时自动降级直发，不阻断上岛）
SuperIslandShizukuDelegate.install(applicationContext)

// 2. 在协程中引导用户授予 Shizuku 权限
val auth = IslandShizukuManager.requestAuthorization(context)
if (auth == ShizukuAuthResult.ServiceNotRunning || auth == ShizukuAuthResult.NeedManualInManager) {
    IslandShizukuManager.openShizukuManager(context)
}

// 3. 建议在应用回到前台时调用幂等兜底恢复
SuperIslandShizukuDelegate.restoreIfNeeded(applicationContext)
```

- 规则注释独立使用 `islandsdk_xmsf_cut`，与实况通知本体同时安装时互不干扰；
- 支持 `SuperIslandShizukuDelegate.setHoldDurationMs(context, 1500L)` 调整基准窗口时长（100ms–6000ms），并根据 `SuperIslandEngine` 的存活检测自动调节倍率；
- 若不引入 `:island-sdk-shizuku`，仍可通过 `SuperIslandEngine.postDelegate` 挂载自定义实现。

### 4. 指定通道与撤回

```kotlin
IslandSdk.show(context, request.copy(channel = IslandChannel.LIVE_UPDATE))
IslandSdk.show(context, request.copy(channel = IslandChannel.SUPER_ISLAND))
IslandSdk.show(context, request.copy(channel = IslandChannel.BLUE_ISLAND))

IslandSdk.dismiss(context, sessionId = "order_01")
IslandSdk.dismissAll(context)
```

## 文档与许可

- 在线接入指南：[https://skcts.top/doc/](https://skcts.top/doc/)
- 开源协议：[Apache-2.0](LICENSE)
