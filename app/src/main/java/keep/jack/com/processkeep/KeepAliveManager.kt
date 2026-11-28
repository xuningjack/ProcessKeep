package keep.jack.com.processkeep

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import keep.jack.com.processkeep.scheduler.KeepAliveJobService
import keep.jack.com.processkeep.service.BaseKeepAliveService
import keep.jack.com.processkeep.storage.KeepAlivePreferences

/**
 * 保活系统统一门面：协调 L1 前台服务、L2 双进程互保与 L3 JobScheduler 补偿策略。
 */
object KeepAliveManager {

    private const val TAG = "KeepAliveManager"

    enum class StartOutcome {
        STARTED_IMMEDIATELY,
        DEFERRED_TO_JOB,
    }

    fun startKeepAlive(context: Context): StartOutcome {
        val appContext = context.applicationContext
        KeepAlivePreferences.setKeepAliveEnabled(appContext, true)
        KeepAliveJobService.schedulePeriodicGuard(appContext)
        return ensureServicesRunning(appContext)
    }

    fun ensureServicesRunning(context: Context): StartOutcome {
        val appContext = context.applicationContext
        val localStarted = startServiceSafely(appContext, LocalService::class.java)
        val remoteStarted = startServiceSafely(appContext, RemoteService::class.java)
        return if (localStarted && remoteStarted) {
            StartOutcome.STARTED_IMMEDIATELY
        } else {
            KeepAliveJobService.scheduleRecoveryJob(appContext)
            StartOutcome.DEFERRED_TO_JOB
        }
    }

    fun revivePeerService(context: Context, peerClass: Class<out Service>) {
        val appContext = context.applicationContext
        if (!startServiceSafely(appContext, peerClass)) {
            KeepAliveJobService.scheduleRecoveryJob(appContext)
        }
    }

    /**
     * 跨进程无死锁优雅停止：
     * 1. 通过跨进程实时可见的文件标记关闭开关并取消全部 Job；
     * 2. 向本包内动态注册的运行中双进程广播 ACTION_STOP_KEEP_ALIVE，打破 BIND_AUTO_CREATE 互锁；
     * 3. 调用 stopService() 兜底回收。
     */
    fun stopKeepAlive(context: Context) {
        val appContext = context.applicationContext
        KeepAlivePreferences.setKeepAliveEnabled(appContext, false)
        KeepAliveJobService.cancelAll(appContext)

        val stopBroadcast = Intent(BaseKeepAliveService.ACTION_STOP_KEEP_ALIVE).apply {
            setPackage(appContext.packageName)
        }
        appContext.sendBroadcast(stopBroadcast)

        appContext.stopService(Intent(appContext, LocalService::class.java))
        appContext.stopService(Intent(appContext, RemoteService::class.java))
        Log.i(TAG, "已发送跨进程优雅停止指令并清理调度任务")
    }

    private fun startServiceSafely(context: Context, serviceClass: Class<out Service>): Boolean {
        val intent = Intent(context, serviceClass)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
            true
        } catch (error: IllegalStateException) {
            // 覆盖 Android 8+ 后台启动限制及 Android 12+ ForegroundServiceStartNotAllowedException
            Log.w(TAG, "启动 ${serviceClass.simpleName} 被系统后台策略拦截，交由 Job 兜底: ${error.message}")
            false
        } catch (error: SecurityException) {
            Log.w(TAG, "启动 ${serviceClass.simpleName} 缺少权限或受策略限制: ${error.message}")
            false
        }
    }
}
