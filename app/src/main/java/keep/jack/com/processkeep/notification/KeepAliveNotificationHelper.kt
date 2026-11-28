package keep.jack.com.processkeep.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import keep.jack.com.processkeep.MainActivity
import keep.jack.com.processkeep.R

/**
 * 统一管理前台服务通知渠道（Android 8.0+）、PendingIntent 不可变性（Android 12+）
 * 以及 specialUse 前台服务类型（Android 14+）。
 */
object KeepAliveNotificationHelper {

    private const val TAG = "KeepAliveNotification"
    private const val CHANNEL_ID = "process_keep_guardian_channel"
    private const val GROUP_KEY = "keep.jack.com.processkeep.GUARDIAN_GROUP"

    const val NOTIFICATION_ID_LOCAL = 1001
    const val NOTIFICATION_ID_REMOTE = 1002

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildForegroundNotification(context: Context, serviceLabel: String): Notification {
        ensureChannel(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            serviceLabel.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_title))
            .setContentText(context.getString(R.string.notif_text, serviceLabel))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_KEY)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /**
     * 安全将 Service 提升为前台服务：
     * - API 34+ 显式传入 FOREGROUND_SERVICE_TYPE_SPECIAL_USE；
     * - API 24-33 传入 0，兼容旧版 startForeground 签名。
     */
    fun promoteToForeground(
        service: Service,
        notificationId: Int,
        serviceLabel: String,
    ): Boolean {
        val notification = buildForegroundNotification(service, serviceLabel)
        val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(service, notificationId, notification, foregroundServiceType)
            true
        }.onFailure { error ->
            Log.w(TAG, "[$serviceLabel] 提升前台服务受限: ${error.javaClass.simpleName}: ${error.message}")
        }.getOrDefault(false)
    }
}
