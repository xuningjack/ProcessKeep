package keep.jack.com.processkeep

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import keep.jack.com.processkeep.compat.KeepAliveCompatibility
import keep.jack.com.processkeep.storage.KeepAlivePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * L5 交互式诊断与保活控制台：
 * - 适配 Android 15/16/17 强制 Edge-to-Edge；
 * - 适配 Android 13+ POST_NOTIFICATIONS 动态权限；
 * - 通过只读绑定 (flags = 0) 并在 IO 调度器查询 AIDL / ExitInfo，杜绝主线程 IPC 卡顿；
 * - 正确处理 onBindingDied，确保对端进程被杀复活后监控连接可自动恢复。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var rootView: View
    private lateinit var tvSystemInfo: TextView
    private lateinit var tvStrategies: TextView
    private lateinit var tvLocalStatus: TextView
    private lateinit var tvRemoteStatus: TextView
    private lateinit var tvPermissionStatus: TextView
    private lateinit var tvExitInfo: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnBattery: Button
    private lateinit var btnNotification: Button

    @Volatile
    private var localProxy: ProcessService? = null

    @Volatile
    private var remoteProxy: ProcessService? = null

    private var isLocalObserverBound = false
    private var isRemoteObserverBound = false
    private var lastExitInfoRefreshMs = 0L
    private var cachedExitSummary: String = ""

    private data class LiveUiSnapshot(
        val localStatus: String,
        val remoteStatus: String,
        val keepAliveEnabled: Boolean,
        val notificationGranted: Boolean,
        val ignoringBattery: Boolean,
        val exitSummary: String,
    )

    private val localObserverConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            localProxy = ProcessService.Stub.asInterface(service)
            triggerImmediateRefresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            localProxy = null
            triggerImmediateRefresh()
        }

        override fun onBindingDied(name: ComponentName?) {
            unbindLocalObserver()
            triggerImmediateRefresh()
        }
    }

    private val remoteObserverConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remoteProxy = ProcessService.Stub.asInterface(service)
            triggerImmediateRefresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteProxy = null
            triggerImmediateRefresh()
        }

        override fun onBindingDied(name: ComponentName?) {
            unbindRemoteObserver()
            triggerImmediateRefresh()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        triggerImmediateRefresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupEdgeToEdgeInsets()
        renderStaticEnvironmentInfo()
        setupActions()

        if (KeepAlivePreferences.isKeepAliveEnabled(this)) {
            requestNotificationPermissionIfNeeded()
            KeepAliveManager.startKeepAlive(this)
        }

        startStatusPollingLoop()
    }

    override fun onStart() {
        super.onStart()
        bindObserversIfEnabled()
        triggerImmediateRefresh(forceExitRefresh = true)
    }

    override fun onStop() {
        unbindObservers()
        super.onStop()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.root)
        tvSystemInfo = findViewById(R.id.tvSystemInfo)
        tvStrategies = findViewById(R.id.tvStrategies)
        tvLocalStatus = findViewById(R.id.tvLocalStatus)
        tvRemoteStatus = findViewById(R.id.tvRemoteStatus)
        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)
        tvExitInfo = findViewById(R.id.tvExitInfo)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnBattery = findViewById(R.id.btnBattery)
        btnNotification = findViewById(R.id.btnNotification)
    }

    private fun setupEdgeToEdgeInsets() {
        val baseLeft = rootView.paddingLeft
        val baseTop = rootView.paddingTop
        val baseRight = rootView.paddingRight
        val baseBottom = rootView.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom,
            )
            insets
        }
    }

    private fun renderStaticEnvironmentInfo() {
        val profile = KeepAliveCompatibility.resolveProfile(Build.VERSION.SDK_INT)
        tvSystemInfo.text = buildString {
            appendLine("设备型号：${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("系统版本：${profile.androidReleaseName} (Android ${Build.VERSION.RELEASE} / API ${profile.sdkInt})")
            append("目标基线：minSdk 24 · targetSdk 36 (前向兼容 API 37)")
        }
        tvStrategies.text = profile.activeStrategies.joinToString(separator = "\n") { "• $it" }
    }

    private fun setupActions() {
        btnStart.setOnClickListener {
            requestNotificationPermissionIfNeeded()
            val outcome = KeepAliveManager.startKeepAlive(this)
            bindObserversIfEnabled()
            val toastRes = when (outcome) {
                KeepAliveManager.StartOutcome.STARTED_IMMEDIATELY -> R.string.toast_start_ok
                KeepAliveManager.StartOutcome.DEFERRED_TO_JOB -> R.string.toast_start_deferred
            }
            Toast.makeText(this, toastRes, Toast.LENGTH_SHORT).show()
            triggerImmediateRefresh(forceExitRefresh = true)
        }

        btnStop.setOnClickListener {
            unbindObservers()
            KeepAliveManager.stopKeepAlive(this)
            Toast.makeText(this, R.string.toast_stopped, Toast.LENGTH_SHORT).show()
            triggerImmediateRefresh(forceExitRefresh = true)
        }

        btnBattery.setOnClickListener {
            openActivitySafely(KeepAliveCompatibility.buildBatteryOptimizationIntent(this))
        }

        btnNotification.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !KeepAliveCompatibility.isNotificationPermissionGranted(this)
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openActivitySafely(KeepAliveCompatibility.buildNotificationSettingsIntent(this))
            }
        }
    }

    private fun startStatusPollingLoop() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    if (KeepAlivePreferences.isKeepAliveEnabled(this@MainActivity)) {
                        bindObserversIfEnabled()
                    }
                    refreshStatusAsync(forceExitRefresh = false)
                    delay(STATUS_REFRESH_INTERVAL_MS)
                }
            }
        }
    }

    private fun triggerImmediateRefresh(forceExitRefresh: Boolean = false) {
        lifecycleScope.launch {
            refreshStatusAsync(forceExitRefresh)
        }
    }

    private suspend fun refreshStatusAsync(forceExitRefresh: Boolean) {
        val localLabel = getString(R.string.label_local)
        val remoteLabel = getString(R.string.label_remote)
        val snapshot = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val exitSummary = if (forceExitRefresh || cachedExitSummary.isEmpty() ||
                now - lastExitInfoRefreshMs >= EXIT_INFO_REFRESH_INTERVAL_MS
            ) {
                lastExitInfoRefreshMs = now
                KeepAliveCompatibility.queryLatestExitSummary(applicationContext).also {
                    cachedExitSummary = it
                }
            } else {
                cachedExitSummary
            }

            LiveUiSnapshot(
                localStatus = formatServiceStatus(localLabel, localProxy),
                remoteStatus = formatServiceStatus(remoteLabel, remoteProxy),
                keepAliveEnabled = KeepAlivePreferences.isKeepAliveEnabled(applicationContext),
                notificationGranted = KeepAliveCompatibility.isNotificationPermissionGranted(applicationContext),
                ignoringBattery = KeepAliveCompatibility.isIgnoringBatteryOptimizations(applicationContext),
                exitSummary = exitSummary,
            )
        }
        applySnapshot(snapshot)
    }

    private fun applySnapshot(snapshot: LiveUiSnapshot) {
        tvLocalStatus.text = snapshot.localStatus
        tvRemoteStatus.text = snapshot.remoteStatus
        tvPermissionStatus.text = buildString {
            appendLine(getString(R.string.perm_enabled, yesNo(snapshot.keepAliveEnabled)))
            appendLine(getString(R.string.perm_notification, yesNo(snapshot.notificationGranted)))
            append(getString(R.string.perm_battery, yesNo(snapshot.ignoringBattery)))
        }
        tvExitInfo.text = snapshot.exitSummary
    }

    /**
     * 使用 flags = 0 进行只读观察绑定：仅在目标服务已运行时建立连接，不干扰服务启停与死亡恢复测试。
     */
    private fun bindObserversIfEnabled() {
        if (!KeepAlivePreferences.isKeepAliveEnabled(this)) return
        if (!isLocalObserverBound) {
            isLocalObserverBound = runCatching {
                bindService(Intent(this, LocalService::class.java), localObserverConnection, 0)
            }.getOrDefault(false)
        }
        if (!isRemoteObserverBound) {
            isRemoteObserverBound = runCatching {
                bindService(Intent(this, RemoteService::class.java), remoteObserverConnection, 0)
            }.getOrDefault(false)
        }
    }

    private fun unbindLocalObserver() {
        if (isLocalObserverBound) {
            runCatching { unbindService(localObserverConnection) }
            isLocalObserverBound = false
        }
        localProxy = null
    }

    private fun unbindRemoteObserver() {
        if (isRemoteObserverBound) {
            runCatching { unbindService(remoteObserverConnection) }
            isRemoteObserverBound = false
        }
        remoteProxy = null
    }

    private fun unbindObservers() {
        unbindLocalObserver()
        unbindRemoteObserver()
    }

    private fun formatServiceStatus(label: String, proxy: ProcessService?): String {
        val statusText = if (proxy != null && proxy.asBinder().isBinderAlive) {
            runCatching {
                val pid = proxy.processId
                val uptimeSeconds = ((System.currentTimeMillis() - proxy.startTimestamp) / 1000L).coerceAtLeast(0L)
                getString(R.string.status_running, pid, uptimeSeconds)
            }.getOrElse {
                getString(R.string.status_stopped)
            }
        } else {
            getString(R.string.status_stopped)
        }
        return "$label：$statusText"
    }

    private fun yesNo(value: Boolean): String = getString(if (value) R.string.yes else R.string.no)

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !KeepAliveCompatibility.isNotificationPermissionGranted(this)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openActivitySafely(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, R.string.toast_cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val STATUS_REFRESH_INTERVAL_MS = 1_000L
        private const val EXIT_INFO_REFRESH_INTERVAL_MS = 5_000L
    }
}
