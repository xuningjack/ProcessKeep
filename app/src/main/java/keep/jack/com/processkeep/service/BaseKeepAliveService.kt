package keep.jack.com.processkeep.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import keep.jack.com.processkeep.KeepAliveManager
import keep.jack.com.processkeep.ProcessService
import keep.jack.com.processkeep.notification.KeepAliveNotificationHelper
import keep.jack.com.processkeep.scheduler.KeepAliveJobService
import keep.jack.com.processkeep.storage.KeepAlivePreferences
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 双进程 AIDL 互相守护服务抽象基类。
 * 统一实现：
 * - 前台服务提权及失败兜底；
 * - Binder DeathRecipient + ServiceConnection 双重死亡监听与防抖恢复；
 * - 跨进程动态广播优雅停机，彻底消除 BIND_AUTO_CREATE 互锁与 ServiceConnectionLeaked；
 * - Android 14/15+ onTimeout 安全退场。
 */
abstract class BaseKeepAliveService : Service() {

    protected abstract val serviceLabel: String
    protected abstract val notificationId: Int
    protected abstract val peerServiceClass: Class<out Service>

    private val mainHandler = Handler(Looper.getMainLooper())
    private val startTimestamp: Long = System.currentTimeMillis()
    private val isPeerBound = AtomicBoolean(false)
    private val isRecoveringPeer = AtomicBoolean(false)
    private val isStopReceiverRegistered = AtomicBoolean(false)

    @Volatile
    private var isStopping: Boolean = false

    @Volatile
    private var peerBinder: IBinder? = null

    private val resetRecoveringRunnable = Runnable {
        isRecoveringPeer.set(false)
    }

    private val localBinder = object : ProcessService.Stub() {
        override fun getServiceName(): String = serviceLabel

        override fun getProcessId(): Int = Process.myPid()

        override fun getStartTimestamp(): Long = startTimestamp
    }

    private val stopCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_STOP_KEEP_ALIVE) {
                performGracefulShutdown("ACTION_STOP_KEEP_ALIVE 广播")
            }
        }
    }

    private val deathRecipient = IBinder.DeathRecipient {
        // DeathRecipient 回调位于 Binder 线程池，统一切换至主线程避免连接状态竞态
        mainHandler.post { onPeerDied("IBinder.DeathRecipient") }
    }

    private val peerConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) return
            peerBinder = service
            runCatching { service.linkToDeath(deathRecipient, 0) }
            mainHandler.removeCallbacks(resetRecoveringRunnable)
            isRecoveringPeer.set(false)
            val peerProxy = ProcessService.Stub.asInterface(service)
            val peerDesc = runCatching {
                "${peerProxy.serviceName}(PID=${peerProxy.processId})"
            }.getOrDefault(peerServiceClass.simpleName)
            Log.i(serviceLabel, "已连接对端守护进程: $peerDesc (本进程 PID=${Process.myPid()})")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // 不在此处提前清零 isPeerBound，由 unbindPeerSafely 统一释放系统连接记录，防止泄漏
            clearDeathRecipient()
            onPeerDied("ServiceConnection.onServiceDisconnected")
        }

        override fun onBindingDied(name: ComponentName?) {
            clearDeathRecipient()
            onPeerDied("ServiceConnection.onBindingDied")
        }
    }

    override fun onBind(intent: Intent?): IBinder = localBinder

    override fun onCreate() {
        super.onCreate()
        Log.i(serviceLabel, "onCreate (PID=${Process.myPid()})")
        registerStopReceiverSafely()
        ensureForegroundOrFallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_KEEP_ALIVE || !KeepAlivePreferences.isKeepAliveEnabled(this)) {
            performGracefulShutdown("onStartCommand 停止条件")
            return START_NOT_STICKY
        }

        isStopping = false
        if (!ensureForegroundOrFallback()) {
            return START_NOT_STICKY
        }
        bindPeerIfNeeded()
        return START_STICKY
    }

    /**
     * 在 API 26+ 若前台化提权失败，记录告警并交由 JobScheduler 延迟补偿后主动停止，
     * 避免系统在超时后抛出 ForegroundServiceDidNotStartInTimeException。
     */
    private fun ensureForegroundOrFallback(): Boolean {
        val promoted = KeepAliveNotificationHelper.promoteToForeground(this, notificationId, serviceLabel)
        if (!promoted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Log.w(serviceLabel, "前台服务提权失败，转交 JobScheduler 补偿后安全退出")
            if (KeepAlivePreferences.isKeepAliveEnabled(this)) {
                KeepAliveJobService.scheduleRecoveryJob(this)
            }
            isStopping = true
            unbindPeerSafely()
            stopSelf()
            return false
        }
        return true
    }

    private fun performGracefulShutdown(reason: String) {
        if (isStopping) return
        Log.i(serviceLabel, "执行优雅下线 ($reason)，解除双进程互锁并退出")
        isStopping = true
        mainHandler.removeCallbacks(resetRecoveringRunnable)
        isRecoveringPeer.set(false)
        unbindPeerSafely()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun bindPeerIfNeeded(): Boolean {
        if (isStopping || !KeepAlivePreferences.isKeepAliveEnabled(this)) return false
        if (!isPeerBound.compareAndSet(false, true)) return true

        val peerIntent = Intent(this, peerServiceClass)
        val bound = runCatching {
            bindService(peerIntent, peerConnection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        }.onFailure { error ->
            Log.w(serviceLabel, "绑定对端服务失败: ${error.message}")
        }.getOrDefault(false)

        if (!bound) {
            isPeerBound.set(false)
        }
        return bound
    }

    private fun onPeerDied(trigger: String) {
        if (isStopping || !KeepAlivePreferences.isKeepAliveEnabled(this)) {
            Log.i(serviceLabel, "忽略对端断开($trigger)：保活已处于主动关闭状态，清理残余连接")
            unbindPeerSafely()
            return
        }
        if (!isRecoveringPeer.compareAndSet(false, true)) {
            return
        }

        Log.w(serviceLabel, "检测到对端服务异常退出 [$trigger]，立即尝试拉起 ${peerServiceClass.simpleName}")
        unbindPeerSafely()
        KeepAliveManager.revivePeerService(this, peerServiceClass)
        val bound = bindPeerIfNeeded()
        if (!bound) {
            isRecoveringPeer.set(false)
        } else {
            // 留待 onServiceConnected 复位，并设超时保护防抖窗口避免死锁
            mainHandler.removeCallbacks(resetRecoveringRunnable)
            mainHandler.postDelayed(resetRecoveringRunnable, RECOVERY_DEBOUNCE_TIMEOUT_MS)
        }
    }

    private fun clearDeathRecipient() {
        val binder = peerBinder
        peerBinder = null
        if (binder != null) {
            runCatching { binder.unlinkToDeath(deathRecipient, 0) }
        }
    }

    private fun unbindPeerSafely() {
        clearDeathRecipient()
        if (isPeerBound.compareAndSet(true, false)) {
            runCatching { unbindService(peerConnection) }
        }
    }

    private fun registerStopReceiverSafely() {
        if (!isStopReceiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter(ACTION_STOP_KEEP_ALIVE)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                stopCommandReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            isStopReceiverRegistered.set(false)
        }
    }

    private fun unregisterStopReceiverSafely() {
        if (isStopReceiverRegistered.compareAndSet(true, false)) {
            runCatching { unregisterReceiver(stopCommandReceiver) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onTimeout(startId: Int) {
        handleForegroundTimeout(startId, fgsType = null)
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout(startId, fgsType = fgsType)
    }

    private fun handleForegroundTimeout(startId: Int, fgsType: Int?) {
        Log.w(serviceLabel, "收到系统前台服务超时回调 (startId=$startId, fgsType=$fgsType)，安排 Job 补偿并安全停止")
        if (KeepAlivePreferences.isKeepAliveEnabled(this)) {
            KeepAliveJobService.scheduleRecoveryJob(this)
        }
        isStopping = true
        mainHandler.removeCallbacks(resetRecoveringRunnable)
        unbindPeerSafely()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        Log.i(serviceLabel, "onDestroy (isStopping=$isStopping, PID=${Process.myPid()})")
        mainHandler.removeCallbacksAndMessages(null)
        unregisterStopReceiverSafely()
        unbindPeerSafely()
        if (!isStopping && KeepAlivePreferences.isKeepAliveEnabled(this)) {
            KeepAliveJobService.scheduleRecoveryJob(this)
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP_KEEP_ALIVE = "keep.jack.com.processkeep.ACTION_STOP_KEEP_ALIVE"
        private const val RECOVERY_DEBOUNCE_TIMEOUT_MS = 2_000L
    }
}
