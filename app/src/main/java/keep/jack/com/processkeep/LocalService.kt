package keep.jack.com.processkeep

import android.app.Service
import keep.jack.com.processkeep.notification.KeepAliveNotificationHelper
import keep.jack.com.processkeep.service.BaseKeepAliveService

/**
 * 运行在主进程的本地守护服务，负责与独立进程 RemoteService 双向绑定互保。
 */
class LocalService : BaseKeepAliveService() {
    override val serviceLabel: String = "LocalService"
    override val notificationId: Int = KeepAliveNotificationHelper.NOTIFICATION_ID_LOCAL
    override val peerServiceClass: Class<out Service> = RemoteService::class.java
}
