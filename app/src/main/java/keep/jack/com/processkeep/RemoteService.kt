package keep.jack.com.processkeep

import android.app.Service
import keep.jack.com.processkeep.notification.KeepAliveNotificationHelper
import keep.jack.com.processkeep.service.BaseKeepAliveService

/**
 * 运行在独立私有进程 (:remote) 的远程守护服务，负责在主进程异常退出时将其复活。
 */
class RemoteService : BaseKeepAliveService() {
    override val serviceLabel: String = "RemoteService"
    override val notificationId: Int = KeepAliveNotificationHelper.NOTIFICATION_ID_REMOTE
    override val peerServiceClass: Class<out Service> = LocalService::class.java
}
