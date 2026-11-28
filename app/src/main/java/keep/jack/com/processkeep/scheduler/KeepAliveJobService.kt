package keep.jack.com.processkeep.scheduler

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import keep.jack.com.processkeep.KeepAliveManager
import keep.jack.com.processkeep.storage.KeepAlivePreferences

/**
 * L3 系统级 JobScheduler 调度层：
 * - 应对 Android 10+ 按 UID 进程组连坐清理（双进程同时被回收时由系统重新唤醒）；
 * - 遵守 Android 7.0+ 最小 15 分钟周期约束；
 * - 适配 Android 16 (API 36) 并发 Job 配额：毫秒级同步完成自检后立即释放配额，不长期持有执行窗口。
 */
class KeepAliveJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val jobId = params?.jobId ?: -1
        Log.i(TAG, "onStartJob (jobId=$jobId)")
        if (KeepAlivePreferences.isKeepAliveEnabled(this)) {
            KeepAliveManager.ensureServicesRunning(this)
        } else {
            cancelAll(this)
        }
        // 任务在毫秒级同步完成，返回 false 立刻归还系统配额（兼容 Android 16 并发 Job 配额）
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        val stopReason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params?.stopReason?.toString() ?: "unknown"
        } else {
            "pre-API31"
        }
        Log.w(TAG, "onStopJob (jobId=${params?.jobId}, stopReason=$stopReason)")
        return KeepAlivePreferences.isKeepAliveEnabled(this)
    }

    companion object {
        private const val TAG = "KeepAliveJobService"
        private const val JOB_ID_PERIODIC = 2001
        private const val JOB_ID_RECOVERY = 2002
        private const val MIN_PERIODIC_INTERVAL_MS = 15 * 60 * 1000L
        private const val RECOVERY_MIN_LATENCY_MS = 3_000L
        private const val RECOVERY_DEADLINE_MS = 10_000L

        fun schedulePeriodicGuard(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            if (scheduler.getPendingJob(JOB_ID_PERIODIC) != null) return

            val jobInfo = JobInfo.Builder(
                JOB_ID_PERIODIC,
                ComponentName(context, KeepAliveJobService::class.java),
            )
                .setPeriodic(MIN_PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build()

            val result = scheduler.schedule(jobInfo)
            Log.i(TAG, "注册 15 分钟周期守护 Job 结果: ${result == JobScheduler.RESULT_SUCCESS}")
        }

        fun scheduleRecoveryJob(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val jobInfo = JobInfo.Builder(
                JOB_ID_RECOVERY,
                ComponentName(context, KeepAliveJobService::class.java),
            )
                .setMinimumLatency(RECOVERY_MIN_LATENCY_MS)
                .setOverrideDeadline(RECOVERY_DEADLINE_MS)
                .build()

            val result = scheduler.schedule(jobInfo)
            Log.i(TAG, "注册延迟补偿唤醒 Job 结果: ${result == JobScheduler.RESULT_SUCCESS}")
        }

        fun cancelAll(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            scheduler.cancel(JOB_ID_PERIODIC)
            scheduler.cancel(JOB_ID_RECOVERY)
            Log.i(TAG, "已取消所有保活 JobScheduler 任务")
        }
    }
}
