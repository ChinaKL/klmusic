# KLMusic 发布版混淆 / 裁剪规则
# 目标：尽量压体积，但不裁掉运行时靠反射/序列化用到的东西。

# 保留行号，崩溃栈可读（体积影响很小）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留注解与泛型签名（Compose / 协程 / 反射需要）
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# 本应用入口与 Compose 组件
-keep class com.klmusic.app.MainActivity { *; }
-keep class com.klmusic.app.player.PlaybackService { *; }
-keep class com.klmusic.app.player.MediaButtonReceiver { *; }

# Kotlin 协程 / 元数据
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings { *; }
-dontwarn kotlinx.coroutines.**

# JSON / OkHttp / Kotlin 反射常见反射点
-keepclassmembers class org.json.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# Media3 / ExoPlayer（播放器靠反射实例化部分组件）
-dontwarn androidx.media3.**

# COUI：组件库内部有 Compose 反射与 Compose 运行时查找
-keep class com.itos.coui.** { *; }
-dontwarn com.itos.coui.**

# 数据模型（JSON 反序列化按字段名）
-keep class com.klmusic.app.data.** { *; }

# 关闭压缩后仍有问题的第三方告警噪音
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
