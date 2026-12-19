# ===== Minexa R8 规则 =====
# 包名已由 com.mcserver.manager 迁移为 com.mineserve.mobile

# ---------- JNI 原生桥接 ----------
# 精确保留 JNI 入口类与所有 native 方法，不再对整棵 runtime/service/server 包使用通配符 { *; }，
# 允许 R8 安全裁剪无用代码、内联并压缩 DEX 符号表。
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.mineserve.mobile.runtime.PtyNative { *; }
-keep class com.easytier.jni.EasyTierJNI { *; }

# ---------- Manifest 组件与 WorkManager Worker ----------
-keep public class com.mineserve.mobile.McApplication { *; }
-keep public class com.mineserve.mobile.MainActivity { *; }
-keep public class com.mineserve.mobile.BootReceiver { *; }
-keep public class com.mineserve.mobile.service.McForegroundService { *; }
-keep public class com.mineserve.mobile.service.ScheduleAlarmReceiver { *; }
-keep public class com.mineserve.mobile.service.AutomationAlarmReceiver { *; }
-keep public class com.mineserve.mobile.server.tunnel.easytier.EasyTierVpnService { *; }
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
# MTDataFilesProvider（https://github.com/L-JINBIN/MTDataFilesProvider）完整保留，防止 Release R8 裁剪或改名导致更新后失效
-keep public class bin.mt.file.content.** { *; }
-keepclassmembers class bin.mt.file.content.** { *; }

# ---------- AI Agent 动态 DEX 宿主契约与运行库边界 ----------
# 1) 必须原样保留公共接口与数据模型，防止 R8 改名导致联网下载的 ai-agent-runtime.dex 反射/调用失败。
-keep class com.mineserve.ai.api.** { *; }
-keepclassmembers class com.mineserve.ai.api.** { *; }
# 2) 动态下载的 ai-agent-runtime.dex 以 parent-first 委托宿主 APK 加载 Kotlin 标准库、协程与 JSON 解析类，
#    必须保留对应公开签名，防止 R8 裁剪或混淆导致真机 ART 报 NoClassDefFoundError / Failed resolution。
-keep class kotlin.Metadata { *; }
-keep class kotlin.Pair { *; }
-keep class kotlin.Triple { *; }
-keep class kotlin.TuplesKt { *; }
-keep class kotlin.Unit { *; }
-keep class kotlin.Result { *; }
-keep class kotlin.Result$* { *; }
-keep class kotlin.ResultKt { *; }
-keep class kotlin.NoWhenBranchMatchedException { *; }
-keep class kotlin.collections.** { *; }
-keep class kotlin.comparisons.** { *; }
-keep class kotlin.coroutines.** { *; }
-keep class kotlin.enums.** { *; }
-keep class kotlin.io.** { *; }
-keep class kotlin.jvm.** { *; }
-keep class kotlin.ranges.** { *; }
-keep class kotlin.sequences.** { *; }
-keep class kotlin.text.** { *; }
-keep class kotlinx.coroutines.AwaitKt { *; }
-keep class kotlinx.coroutines.BuildersKt { *; }
-keep class kotlinx.coroutines.BuildersKt__* { *; }
-keep class kotlinx.coroutines.CoroutineDispatcher { *; }
-keep class kotlinx.coroutines.CoroutineScope { *; }
-keep class kotlinx.coroutines.CoroutineScopeKt { *; }
-keep class kotlinx.coroutines.CoroutineStart { *; }
-keep class kotlinx.coroutines.Deferred { *; }
-keep class kotlinx.coroutines.DelayKt { *; }
-keep class kotlinx.coroutines.Dispatchers { *; }
-keep class kotlinx.coroutines.DisposableHandle { *; }
-keep class kotlinx.coroutines.Job { *; }
-keep class kotlinx.coroutines.Job$* { *; }
-keep class kotlinx.coroutines.JobKt { *; }
-keep class kotlinx.coroutines.JobKt__* { *; }
-keep class kotlinx.coroutines.CancellationException { *; }
-keep class kotlinx.coroutines.TimeoutKt { *; }
-keep class kotlinx.coroutines.TimeoutCancellationException { *; }
-keep class kotlinx.coroutines.channels.** { *; }
-keep class kotlinx.serialization.json.** { *; }
-keep class kotlinx.serialization.StringFormat { *; }
-keep class kotlinx.serialization.KSerializer { *; }
-keep class kotlinx.serialization.SerializationStrategy { *; }
-keep class kotlinx.serialization.DeserializationStrategy { *; }

# ---------- kotlinx.serialization ----------
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt

# 仅保留带 @Serializable 注解的类及其生成的 Companion / $$serializer，
# 避免为全部非序列化类强行保留 Companion。
-keep,includedescriptorclasses class com.mineserve.mobile.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.mineserve.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.mineserve.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable enum com.mineserve.mobile.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# kotlinx.serialization 内部
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---------- Compose ----------
# 【勿恢复】绝对不要加 `-keep class androidx.compose.** { *; }`，
# Compose 各 AAR 自带 consumer-rules.pro，无需额外包级保留。

# ---------- Coroutines ----------
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory {
    <init>(...);
}

# ---------- FTP 服务（Apache FTPServer / Mina） ----------
# 精确保留 MINA SimpleIoProcessorPool 与 FTPServer 编解码/命令反射构造目标，
# 让 R8 裁剪未使用的 Spring/Serial/APR/Proxy/JMX/SSL 子模块。
-keep class org.apache.mina.transport.socket.nio.NioProcessor {
    <init>(...);
}
-keep class org.apache.ftpserver.listener.nio.FtpResponseEncoder { *; }
-keep class org.apache.ftpserver.listener.nio.FtpServerProtocolCodecFactory { *; }
-keep class * implements org.apache.ftpserver.command.Command {
    <init>(...);
}
-keep class * implements org.apache.mina.filter.codec.ProtocolEncoder {
    <init>(...);
}
-keep class * implements org.apache.mina.filter.codec.ProtocolDecoder {
    <init>(...);
}
-dontwarn org.apache.mina.**
-dontwarn org.slf4j.**
# ftpserver-core 的可选 Spring 集成类在 Android 上无 Spring 依赖，忽略缺失告警
-dontwarn org.springframework.**
-dontwarn org.conscrypt.**
