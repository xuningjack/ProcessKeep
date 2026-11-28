# ProcessKeep

**ProcessKeep** 是一个面向现代原生 Android 生态（**Android 7.0 / API 24 ~ Android 17 / API 37**）的多层协同进程保活架构示例项目。

本项目已从早期的 Java + Support Library + API 23 实现，全面重构升级为 **Kotlin 2.2 + AGP 9.0.1 + Gradle 9.1.0 Kotlin DSL + AndroidX**，在保留经典的**双进程 AIDL 互相守护**核心思想的基础上，结合 Android 8.0 ~ Android 17 历代 AOSP 后台限制演进，构建了合规、零崩溃、零泄漏的**五层协同原生保活架构**。

---

## 一、2026 全球 Android 系统市场占有率与 SDK 基线选型

根据 2026 年末全球活跃 Android 设备平台版本分布统计：

| Android 版本 | 代号 | API Level | 活跃设备占比 | 累计覆盖率 | 本项目兼容状态 |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **Android 17** | Cinnamon Bun | **37** | ~0.9% – 1.0% | ~0.9% | ✅ 前向完全兼容（WIU / BAL / MemoryLimiter） |
| **Android 16** | Baklava | **36** | **25.4%** | ~26.3% | ✅ `compileSdk` / `targetSdk` 主力对齐 |
| **Android 15** | Vanilla Ice Cream | **35** | 14.7% | 41.0% | ✅ 完整适配（`onTimeout` / 开机降级 / Edge-to-Edge） |
| **Android 14** | Upside Down Cake | **34** | 15.3% | 56.3% | ✅ 完整适配（`specialUse` FGS 类型与子属性） |
| **Android 13** | Tiramisu | **33** | 11.8% | 68.1% | ✅ 完整适配（`POST_NOTIFICATIONS` 运行时权限） |
| **Android 12 / 12L** | Snow Cone | **31 / 32** | 9.6% | 77.7% | ✅ 完整适配（后台 FGS 异常拦截 + 不可变 PendingIntent） |
| **Android 11** | Red Velvet Cake | **30** | 10.5% | 88.2% | ✅ 完整适配（`ApplicationExitInfo` 退出诊断） |
| **Android 10** | Quince Tart | **29** | 5.7% | 93.9% | ✅ 完整适配（应对 UID cgroup 进程组连坐清理） |
| **Android 9** | Pie | **28** | 3.1% | 97.0% | ✅ 完整适配（`FOREGROUND_SERVICE` 权限） |
| **Android 8.0 / 8.1** | Oreo | **26 / 27** | 2.0% | 99.0% | ✅ 完整适配（`startForegroundService` + 通知渠道） |
| **Android 7.0 / 7.1** | Nougat | **24 / 25** | 0.4% | **99.4%** | ✅ `minSdk` 基线（Direct Boot + JobScheduler 周期约束） |
| **Android 6.0 及以下** | Marshmallow- | **≤ 23** | ~0.5% | 100% | 已淘汰（低于现代 AndroidX 与生态最低基线） |

### 架构选型结论
- **`minSdk = 24`（Android 7.0）**：覆盖全球 **99.4%+** 的活跃原生 Android 设备，摆脱 4.x/5.x 历史包袱，可统一使用现代 `JobScheduler` 与 `DeviceProtectedStorage`。
- **`compileSdk = 36` / `targetSdk = 36`（Android 16）**：对齐市场占有率第一（25.4%）的 Android 16 与 Google Play 目标 API 规范，并在代码层面对 **Android 17 (API 37)** 的后台音频 WIU 约束、BAL 限制及 `MemoryLimiter` 硬内存限制保持完全前向兼容。

---

## 二、五层协同原生保活架构设计

单纯的“两个普通后台 Service 互相 `bindService`”在 Android 8.0+ 会直接因后台启动限制崩溃，在 Android 10+ 也会因系统按 UID 清理整个 cgroup 进程组而同时阵亡。本项目采用**五层协同架构**解决全生命周期的存活与可观测性问题：

```mermaid
flowchart TD
    UI["L5 交互式诊断控制台\nMainActivity (Edge-to-Edge / 只读绑定观察 / 权限向导 / ExitInfo)"]

    MGR["KeepAliveManager (统一调度门面)\n状态持久化 (DeviceProtectedStorage) + 异常拦截降级"]

    subgraph L1L2["L1 前台提权层 + L2 双进程 AIDL 互相守护层"]
        LOCAL["LocalService (主进程)\nFGS specialUse · 通知 ID 1001"]
        REMOTE["RemoteService (:remote 独立进程)\nFGS specialUse · 通知 ID 1002"]
        LOCAL <-->|"AIDL ProcessService\nBIND_AUTO_CREATE | BIND_IMPORTANT\nIBinder.DeathRecipient + ServiceConnection"| REMOTE
    end

    JOB["L3 系统级调度复活层\nKeepAliveJobService (JobScheduler)\n15 分钟持久化周期自检 + 断连延迟补偿"]
    BOOT["L4 系统广播唤醒与豁免层\nBootCompletedReceiver (Direct Boot / 开机 / 升级)\n+ 电池优化白名单官方豁免"]

    UI --> MGR
    UI -.->|"只读观察 (flags = 0)"| LOCAL
    UI -.->|"只读观察 (flags = 0)"| REMOTE
    MGR --> LOCAL
    MGR --> REMOTE
    MGR --> JOB
    BOOT --> JOB
    BOOT --> MGR
    LOCAL -.->|"后台受限 / onTimeout / onDestroy 兜底"| JOB
    REMOTE -.->|"后台受限 / onTimeout / onDestroy 兜底"| JOB
```

### 双进程故障自愈与受限降级时序

```mermaid
sequenceDiagram
    participant L as LocalService (主进程)
    participant R as RemoteService (:remote)
    participant M as KeepAliveManager
    participant J as KeepAliveJobService

    L->>R: bindService(BIND_AUTO_CREATE | BIND_IMPORTANT)
    R-->>L: onServiceConnected + linkToDeath(DeathRecipient)
    Note over R: 进程异常崩溃 / LMK 回收 / adb kill
    R--xL: 内核触发 IBinder.DeathRecipient.binderDied()
    L->>L: 切换主线程 + 防抖检查 (!isStopping && enabled)
    L->>M: revivePeerService(RemoteService)
    alt 前台/白名单允许启动 FGS (或 API < 31)
        M->>R: startForegroundService / startService
        L->>R: 重新 bindService 建立互保
    else API 31+ 后台启动 FGS 受限 (ForegroundServiceStartNotAllowedException)
        M->>J: scheduleRecoveryJob (3~10s 补偿唤醒)
        L->>R: 继续通过 bindService(BIND_AUTO_CREATE | BIND_IMPORTANT) 同应用拉起
    end
```

### 核心目录与模块职责

```text
app/src/main/
├── aidl/keep/jack/com/processkeep/
│   └── ProcessService.aidl                 # 跨进程契约：服务名、真实 PID、启动时间戳
├── AndroidManifest.xml                     # 全版本权限、specialUse 类型与子属性、双进程与广播声明
└── java/keep/jack/com/processkeep/
    ├── MainActivity.kt                     # L5 控制台：Edge-to-Edge、权限引导、只读 PID 监控、ExitInfo 诊断
    ├── KeepAliveManager.kt                 # 统一门面：安全启动、异常降级、优雅停止防重拉
    ├── LocalService.kt                     # L2 主进程守护服务
    ├── RemoteService.kt                    # L2 独立私有进程 (:remote) 守护服务
    ├── service/BaseKeepAliveService.kt     # 抽象基类：FGS 提权、DeathRecipient、防重入绑定、onTimeout 兜底
    ├── notification/KeepAliveNotificationHelper.kt # L1 通知渠道、Group 折叠、FLAG_IMMUTABLE、specialUse 启动
    ├── scheduler/KeepAliveJobService.kt    # L3 JobScheduler 15 分钟周期自检与毫秒级配额友好执行
    ├── receiver/BootCompletedReceiver.kt   # L4 开机 / Direct Boot / 覆盖升级自启恢复
    ├── compat/KeepAliveCompatibility.kt    # API 24~37 兼容策略引擎、权限检查与 ApplicationExitInfo 诊断
    └── storage/KeepAlivePreferences.kt     # DeviceProtectedStorage 持久化开关（兼容 Direct Boot）
```

---

## 三、Android 全版本（API 24 ~ API 37）兼容性深度解析

| 系统版本 | API | AOSP 原生核心限制 / 变更 | 本项目代码级兼容实现 |
| :--- | :---: | :--- | :--- |
| **Android 7.0 – 7.1** | 24 – 25 | 1. 引入 Direct Boot，解锁前不可读取凭据加密存储；<br>2. `JobScheduler` 周期任务强制最小间隔 **15 分钟**。 | 1. `KeepAlivePreferences` 统一使用 `createDeviceProtectedStorageContext()`；<br>2. `KeepAliveJobService` 严格采用 `15 * 60 * 1000L` 周期，配合 `directBootAware="true"`。 |
| **Android 8.0 – 8.1** | 26 – 27 | 1. 后台禁止直接调用 `startService()`（抛 `IllegalStateException`）；<br>2. 必须通过 `startForegroundService()` 启动并在 5 秒内调用 `startForeground()`；<br>3. 所有通知必须归属 `NotificationChannel`。 | 1. `KeepAliveManager` 在 API 26+ 统一走 `ContextCompat.startForegroundService()`；<br>2. `BaseKeepAliveService.onCreate()` 立即调用 `promoteToForeground()`；<br>3. `KeepAliveNotificationHelper` 创建 `IMPORTANCE_LOW` 无声无震动渠道，并使用通知分组 `GROUP_KEY` 折叠双进程独立通知（ID `1001` / `1002`）。 |
| **Android 9** | 28 | 新增 `FOREGROUND_SERVICE` 普通权限，缺失则 `SecurityException`。 | `AndroidManifest.xml` 显式声明 `FOREGROUND_SERVICE` 权限。 |
| **Android 10** | 29 | 1. 强化按 UID 的 **cgroup 进程组连坐清理**（双进程可能被同时回收）；<br>2. 禁止后台随意拉起 Activity（BAL）。 | 1. 引入进程外系统级 `KeepAliveJobService`（`setPersisted(true)`）周期性巡检复活；<br>2. 彻底摒弃“1 像素 Activity”等违规后台弹窗黑科技。 |
| **Android 11** | 30 | 新增 `ActivityManager.getHistoricalProcessExitReasons()`。 | `KeepAliveCompatibility.queryLatestExitSummary()` 展示真实进程退出原因（LMK、崩溃、用户关闭等）与 PSS 内存。 |
| **Android 12 / 12L** | 31 – 32 | 1. 含 `intent-filter` 的组件必须显式声明 `android:exported`；<br>2. 禁止无豁免从后台启动 FGS（抛 `ForegroundServiceStartNotAllowedException`）；<br>3. `PendingIntent` 必须显式指定 `FLAG_IMMUTABLE` 或 `FLAG_MUTABLE`；<br>4. 引入 `JobParameters.stopReason` 与 Phantom Process Killer。 | 1. 所有组件均显式声明 `android:exported`；<br>2. `KeepAliveManager` 捕获后台启动异常并自动降级为 `KeepAliveJobService` 补偿 + 同应用 `bindService(..., BIND_AUTO_CREATE \| BIND_IMPORTANT)`；<br>3. 通知 `PendingIntent` 统一使用 `FLAG_UPDATE_CURRENT \| FLAG_IMMUTABLE`；<br>4. 提供一键申请**忽略电池优化（Doze 白名单）**入口，获取 AOSP 官方后台启动 FGS 豁免权。 |
| **Android 13** | 33 | 1. 新增运行时通知权限 `POST_NOTIFICATIONS`；<br>2. 新增 FGS 任务管理器，用户可直接查看并停止前台服务。 | `MainActivity` 使用 `ActivityResultContracts.RequestPermission` 动态申请通知权限，并在被用户停止时尊重系统状态。 |
| **Android 14** | 34 | 强制所有前台服务声明 `android:foregroundServiceType` 及对应细粒度权限，否则抛 `MissingForegroundServiceTypeException` / `SecurityException`；新增 `onTimeout(startId)`。 | 1. Manifest 声明 `FOREGROUND_SERVICE_SPECIAL_USE`、`android:foregroundServiceType="specialUse"` 与 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 属性；<br>2. 代码通过 `ServiceCompat.startForeground(..., ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` 启动；<br>3. 重写 `onTimeout(startId)` 优雅退出并挂起 Job 补偿。 |
| **Android 15** | 35 | 1. `dataSync` / `mediaProcessing` 强制 **24 小时内最多运行 6 小时**，超时不停止会抛 `RemoteServiceException`；<br>2. `BOOT_COMPLETED` 收紧部分类型 FGS 直接启动；<br>3. `targetSdk >= 35` 默认强制全屏 **Edge-to-Edge**。 | 1. 选用无 6 小时硬超时的 `specialUse` 类型，并同时重写 API 35 新增的 `onTimeout(startId, fgsType)`；<br>2. `BootCompletedReceiver` 先注册持久化 `JobScheduler` 再安全试启 FGS；<br>3. `MainActivity` 启用 `enableEdgeToEdge()` 并监听 `WindowInsetsCompat.Type.systemBars()` 动态留白。 |
| **Android 16** | 36 | 与前台服务并发运行的 `JobScheduler` / `WorkManager` 任务同样受标准运行时长配额约束。 | `KeepAliveJobService.onStartJob()` 将自检控制在毫秒级同步完成并立即返回 `false` 归还系统配额，绝不长驻消耗配额。 |
| **Android 17** | 37 | 1. 后台音频交互强制要求 WIU（While-In-Use）能力且禁止 `SHORT_SERVICE`；<br>2. 进一步收紧 BAL 后台弹窗；<br>3. 引入严格 RAM 硬上限 **`MemoryLimiter`**（超限无预警强杀）。 | 1. 完全不依赖“后台无声音乐”与后台弹窗黑科技；<br>2. 严格管理 `unlinkToDeath`、`unbindService` 与结构化协程生命周期（`repeatOnLifecycle`），维持极低内存占用；<br>3. 在 `ApplicationExitInfo` 诊断中专项识别 `MemoryLimiter` 查杀事件。 |

---

## 四、AOSP 原生保活边界与合规说明

为了确保工程实践的真实性与透明度，以下明确原生 Android 系统上的行为边界：

1. **单进程崩溃 / LMK 回收 / `adb shell kill <pid>`**：双进程 `IBinder.DeathRecipient` + `ServiceConnection` 在毫秒级感知并立即拉起对端，实现高可靠自愈。
2. **双进程因系统内存紧张被按 UID 组同时回收**：`KeepAliveJobService` 作为系统级 `JobScheduler` 持久化任务会在系统调度窗口自动重新拉起应用。
3. **后台启动 FGS 的官方豁免钥匙**：在原生 Android 12 ~ 17 上，点击界面中的**「申请电池优化豁免」**将应用设为“无限制（Unrestricted）”后，系统会官方豁免该应用在后台（含开机与对端异常退出时）启动前台服务的限制。
4. **用户主动“强行停止（Force Stop）”**：在原生 AOSP 安全模型下，用户在系统设置中点击 Force Stop 会将应用置于 `STOPPED` 状态并清除所有 Service、Job 与静态广播，直至用户再次手动打开应用——这是 Android 系统的最高用户控制权，任何合规应用均不应且无法绕过。

---

## 五、编译构建、单元测试与真机/模拟器实测

### 1. 环境要求
- **JDK**：17 或 21
- **Gradle**：9.1.0（已通过 Wrapper 内置）
- **Android Gradle Plugin**：9.0.1（Built-in Kotlin 2.2.10）
- **Android SDK**：Platform API 36 (`compileSdk 36`)

### 2. 编译、单测与静态检查命令
```bash
# 编译 Debug 与 Release (含 R8 压缩) APK、运行全版本兼容单元测试与 Android Lint
./gradlew assembleDebug assembleRelease testDebugUnitTest lintDebug
```

### 3. `adb` 杀进程双进程自愈实测
安装并打开 App（点击界面「启动 / 刷新保活」，建议同时授予通知权限与电池优化豁免）后，在终端执行：

```bash
# 1. 查看双进程 PID（主进程 keep.jack.com.processkeep 与守护进程 :remote）
adb shell ps -A | grep keep.jack.com.processkeep

# 2. 强制杀掉 :remote 进程（将 <REMOTE_PID> 替换为上面查到的实际 PID）
adb shell kill -9 <REMOTE_PID>

# 3. 1 秒后再次查看进程列表，可见 :remote 已被 LocalService 自动复活并分配了全新 PID
adb shell ps -A | grep keep.jack.com.processkeep

# 4. 查看守护日志
adb logcat -s LocalService RemoteService KeepAliveManager KeepAliveJobService
```

### 历史运行效果示意
![Step 1](https://github.com/xuningjack/ProcessKeep/raw/master/app/images/1.jpg)  
![Step 2](https://github.com/xuningjack/ProcessKeep/raw/master/app/images/2.jpg)  
![Step 3](https://github.com/xuningjack/ProcessKeep/raw/master/app/images/3.jpg)
