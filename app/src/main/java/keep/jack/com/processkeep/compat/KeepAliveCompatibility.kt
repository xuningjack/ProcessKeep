package keep.jack.com.processkeep.compat

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 描述指定 Android API 级别下激活的系统限制与对应兼容策略。
 */
data class CompatStrategyProfile(
    val sdkInt: Int,
    val androidReleaseName: String,
    val requiresForegroundServiceStart: Boolean,
    val requiresNotificationChannel: Boolean,
    val hasUidCgroupProcessKill: Boolean,
    val supportsExitReasonDiagnostics: Boolean,
    val hasBackgroundFgsStartRestriction: Boolean,
    val requiresRuntimeNotificationPermission: Boolean,
    val requiresExplicitFgsSpecialUseType: Boolean,
    val hasBootFgsAndTimeoutHardening: Boolean,
    val hasConcurrentJobQuotaEnforcement: Boolean,
    val hasStrictWiuAndMemoryLimiter: Boolean,
    val activeStrategies: List<String>,
)

/**
 * 覆盖 Android 7.0 (API 24) 至 Android 17 (API 37+) 的全版本兼容策略引擎与系统能力封装。
 */
object KeepAliveCompatibility {

    private const val API_OREO = 26
    private const val API_Q = 29
    private const val API_R = 30
    private const val API_S = 31
    private const val API_TIRAMISU = 33
    private const val API_UPSIDE_DOWN_CAKE = 34
    private const val API_VANILLA_ICE_CREAM = 35
    private const val API_BAKLAVA = 36
    private const val API_CINNAMON_BUN = 37

    /**
     * 纯函数：根据 API 级别解析当前设备所处的兼容矩阵，方便 UI 展示与全版本单元测试。
     */
    fun resolveProfile(sdkInt: Int = Build.VERSION.SDK_INT): CompatStrategyProfile {
        val requiresFgsStart = sdkInt >= API_OREO
        val requiresChannel = sdkInt >= API_OREO
        val hasUidCgroupKill = sdkInt >= API_Q
        val supportsExitInfo = sdkInt >= API_R
        val hasBgFgsRestriction = sdkInt >= API_S
        val requiresPostNotifPerm = sdkInt >= API_TIRAMISU
        val requiresSpecialUseType = sdkInt >= API_UPSIDE_DOWN_CAKE
        val hasBootAndTimeout = sdkInt >= API_VANILLA_ICE_CREAM
        val hasJobQuota = sdkInt >= API_BAKLAVA
        val hasWiuAndMemLimiter = sdkInt >= API_CINNAMON_BUN

        val strategies = buildList {
            add("L2 双进程 AIDL + IBinder.DeathRecipient 双向守护 (API 24+)")
            add("L3 JobScheduler 15 分钟周期持久化自检与 Direct Boot 兼容 (API 24+)")
            if (requiresFgsStart) {
                add("L1 startForegroundService + IMPORTANCE_LOW 常驻通知渠道 (Android 8.0+ / API 26+)")
            } else {
                add("L1 startService + startForeground 提权常驻 (Android 7.x / API 24-25)")
            }
            if (hasUidCgroupKill) {
                add("防 UID cgroup 进程组连坐回收：JobScheduler 独立进程外复活兜底 (Android 10+ / API 29+)")
            }
            if (supportsExitInfo) {
                add("ApplicationExitInfo 系统历史进程退出原因诊断 (Android 11+ / API 30+)")
            }
            if (hasBgFgsRestriction) {
                add("后台启动 FGS 异常拦截降级 + PendingIntent.FLAG_IMMUTABLE + 电池白名单豁免 (Android 12+ / API 31+)")
            }
            if (requiresPostNotifPerm) {
                add("POST_NOTIFICATIONS 动态权限引导与 FGS 任务管理器可见性适配 (Android 13+ / API 33+)")
            }
            if (requiresSpecialUseType) {
                add("强制 FOREGROUND_SERVICE_TYPE_SPECIAL_USE + 子类型属性声明 (Android 14+ / API 34+)")
            }
            if (hasBootAndTimeout) {
                add("BOOT_COMPLETED 启动降级 + onTimeout(id, type) 优雅退出 + Edge-to-Edge 适配 (Android 15+ / API 35+)")
            }
            if (hasJobQuota) {
                add("配额友好型毫秒级 JobScheduler 执行，适配并发运行配额约束 (Android 16+ / API 36+)")
            }
            if (hasWiuAndMemLimiter) {
                add("无后台音频/无后台弹窗(BAL) + 零泄漏轻内存架构，适配 WIU 与 MemoryLimiter (Android 17+ / API 37+)")
            }
        }

        return CompatStrategyProfile(
            sdkInt = sdkInt,
            androidReleaseName = releaseNameForApi(sdkInt),
            requiresForegroundServiceStart = requiresFgsStart,
            requiresNotificationChannel = requiresChannel,
            hasUidCgroupProcessKill = hasUidCgroupKill,
            supportsExitReasonDiagnostics = supportsExitInfo,
            hasBackgroundFgsStartRestriction = hasBgFgsRestriction,
            requiresRuntimeNotificationPermission = requiresPostNotifPerm,
            requiresExplicitFgsSpecialUseType = requiresSpecialUseType,
            hasBootFgsAndTimeoutHardening = hasBootAndTimeout,
            hasConcurrentJobQuotaEnforcement = hasJobQuota,
            hasStrictWiuAndMemoryLimiter = hasWiuAndMemLimiter,
            activeStrategies = strategies,
        )
    }

    fun releaseNameForApi(sdkInt: Int): String = when (sdkInt) {
        24 -> "Android 7.0 (Nougat)"
        25 -> "Android 7.1 (Nougat)"
        26 -> "Android 8.0 (Oreo)"
        27 -> "Android 8.1 (Oreo)"
        28 -> "Android 9 (Pie)"
        29 -> "Android 10 (Quince Tart)"
        30 -> "Android 11 (Red Velvet Cake)"
        31 -> "Android 12 (Snow Cone)"
        32 -> "Android 12L (Snow Cone)"
        33 -> "Android 13 (Tiramisu)"
        34 -> "Android 14 (Upside Down Cake)"
        35 -> "Android 15 (Vanilla Ice Cream)"
        36 -> "Android 16 (Baklava)"
        37 -> "Android 17 (Cinnamon Bun)"
        else -> if (sdkInt > 37) "Android API $sdkInt (Future)" else "Android API $sdkInt"
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * 构造引导用户将本应用加入 Doze 电池优化白名单的 Intent。
     * 在原生 Android 12-17 中，用户主动授予“无限制”权限后，系统会豁免后台启动前台服务限制。
     */
    @SuppressLint("BatteryLife")
    fun buildBatteryOptimizationIntent(context: Context): Intent {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return if (directIntent.resolveActivity(context.packageManager) != null) {
            directIntent
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    fun buildNotificationSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    /**
     * 在 Android 11 (API 30)+ 读取系统记录的最近历史进程退出原因（含 Android 17 MemoryLimiter 识别）。
     */
    fun queryLatestExitSummary(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return "当前系统为 API ${Build.VERSION.SDK_INT}，ApplicationExitInfo 历史退出诊断需 Android 11 (API 30) 及以上。"
        }
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return "无法获取 ActivityManager 服务。"
        val reasons = runCatching {
            activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 3)
        }.getOrElse { error ->
            return "读取历史退出记录失败：${error.message}"
        }
        if (reasons.isEmpty()) {
            return "暂无系统记录的历史进程退出事件。"
        }
        val formatter = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
        return reasons.joinToString(separator = "\n") { info ->
            val time = formatter.format(Date(info.timestamp))
            val reasonLabel = formatExitReason(info.reason, info.description)
            val pssMb = info.pss / 1024L
            "[$time] ${info.processName} (PID ${info.pid}) · $reasonLabel · PSS ${pssMb}MB"
        }
    }

    private fun formatExitReason(reason: Int, description: String?): String {
        val base = when (reason) {
            ApplicationExitInfo.REASON_EXIT_SELF -> "主动退出 (EXIT_SELF)"
            ApplicationExitInfo.REASON_SIGNALED -> "信号终止 (SIGNALED)"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "低内存查杀 (LMK)"
            ApplicationExitInfo.REASON_CRASH -> "应用崩溃 (CRASH)"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native 崩溃 (CRASH_NATIVE)"
            ApplicationExitInfo.REASON_ANR -> "无响应 (ANR)"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "用户主动关闭 (USER_REQUESTED)"
            ApplicationExitInfo.REASON_USER_STOPPED -> "用户停止 (USER_STOPPED)"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源超限 (EXCESSIVE_RESOURCE)"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变更 (PERMISSION_CHANGE)"
            ApplicationExitInfo.REASON_OTHER -> {
                if (description?.contains("MemoryLimiter", ignoreCase = true) == true) {
                    "内存硬上限查杀 (Android 17 MemoryLimiter)"
                } else {
                    "系统其他原因 (OTHER)"
                }
            }
            else -> "原因码($reason)"
        }
        return if (description.isNullOrBlank()) base else "$base - $description"
    }
}
