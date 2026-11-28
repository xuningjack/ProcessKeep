# AIDL 生成的接口、Stub、Proxy 会被 Binder 反射/跨进程使用，必须保留
-keep interface keep.jack.com.processkeep.ProcessService { *; }
-keep class keep.jack.com.processkeep.ProcessService$Stub { *; }
-keep class keep.jack.com.processkeep.ProcessService$Stub$Proxy { *; }
