// ProcessService.aidl
package keep.jack.com.processkeep;

// 两个保活 Service 互相暴露的跨进程接口
interface ProcessService {
    /** 服务名称，用于识别对端 */
    String getServiceName();

    /** 服务所在进程的真实 PID，用于验证双进程确实相互独立 */
    int getProcessId();

    /** 服务实例创建时间（毫秒时间戳），用于展示存活时长 */
    long getStartTimestamp();
}
