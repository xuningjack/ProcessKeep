package keep.jack.com.processkeep.storage

import android.content.Context
import java.io.File

/**
 * 基于设备保护存储（Device Protected Storage）文件标记的跨进程开关存储：
 * - 通过 Linux 文件系统标记文件 (keep_alive_disabled.flag) 替代 SharedPreferences，
 *   彻底避免多进程（主进程与 :remote）内存缓存不同步问题；
 * - 使用 createDeviceProtectedStorageContext()，保证 Android 7.0+ Direct Boot 解锁前也可安全读取。
 */
object KeepAlivePreferences {

    private const val DISABLED_FLAG_FILE = "keep_alive_disabled.flag"

    private fun disabledFlagFile(context: Context): File {
        val storageContext = context.applicationContext.createDeviceProtectedStorageContext()
        return File(storageContext.filesDir, DISABLED_FLAG_FILE)
    }

    /** 默认开启；标记文件不存在即表示保活已启用 */
    fun isKeepAliveEnabled(context: Context): Boolean = !disabledFlagFile(context).exists()

    fun setKeepAliveEnabled(context: Context, enabled: Boolean) {
        val flag = disabledFlagFile(context)
        if (enabled) {
            if (flag.exists()) {
                flag.delete()
            }
        } else {
            if (!flag.exists()) {
                runCatching { flag.createNewFile() }
            }
        }
    }
}
