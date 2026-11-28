package keep.jack.com.processkeep.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import keep.jack.com.processkeep.KeepAliveManager
import keep.jack.com.processkeep.scheduler.KeepAliveJobService
import keep.jack.com.processkeep.storage.KeepAlivePreferences

/**
 * L4 系统广播唤醒接收器：
 * 监听开机完成、Direct Boot 锁屏开机以及应用覆盖升级广播，安全恢复 Job 调度与守护服务。
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        Log.i(TAG, "收到系统唤醒广播: $action")
        if (!KeepAlivePreferences.isKeepAliveEnabled(context)) {
            Log.i(TAG, "保活开关已关闭，跳过开机自启")
            return
        }

        // 先注册系统级 Job 兜底，再尝试安全拉起前台服务（兼容 Android 15+ BOOT_COMPLETED FGS 限制）
        KeepAliveJobService.schedulePeriodicGuard(context)
        KeepAliveManager.ensureServicesRunning(context)
    }

    companion object {
        private const val TAG = "BootCompletedReceiver"
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
