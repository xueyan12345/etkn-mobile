# kotlinx.serialization: keep generated serializers for @Serializable models.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class xyz.etkn.mobile.**$$serializer { *; }
-keepclassmembers class xyz.etkn.mobile.** { *** Companion; }
-keepclasseswithmembers class xyz.etkn.mobile.** { kotlinx.serialization.KSerializer serializer(...); }

# NextLib FFmpeg extension is loaded reflectively by Media3 / JNI.
-keep class io.github.anilbeesetti.nextlib.** { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# OkHttp optional platform classes
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Blu-ray ISO bridge (libetkn_bluray.so): JNI binds these names and signatures.
-keep class xyz.etkn.mobile.player.bluray.BlurayNative { native <methods>; }
-keep class xyz.etkn.mobile.player.bluray.BlurayNative$Track { <init>(...); }
-keepclassmembers class xyz.etkn.mobile.player.bluray.BlurayInput { byte[] read(long, int); }
# Native code calls ExtractorInput.read(byte[], int, int) on Media3's concrete input class.
-keepclassmembers class * implements androidx.media3.extractor.ExtractorInput { int read(byte[], int, int); }

# libmpv (mpv-android): native code calls back into MPVLib and its observers by name.
-keep class is.xyz.mpv.** { *; }
-keep class * implements is.xyz.mpv.MPVLib$EventObserver { *; }

# ---------------------------------------------------------------------------
# 2026-12-13 持久化枚举必须保留名字
#
# 根因：isMinifyEnabled = true，但之前没有任何 enum keep 规则。
# R8 会把枚举常量名混淆成 a/b/c，而 AppSettings.kt 的 enumOr<T>() 是用
# DataStore 里存的**枚举名字符串**去 enumValueOf<T>() 反查的。
#
# 名字一变，反查必然失败并静默回退默认值 ——
# 用户看到的就是「覆盖安装后跳过片头又变回『显示按钮』」。
#
# 同理 UpdateSource 存在 Release 缓存里，名字被混淆会导致更新源识别错乱。
# ---------------------------------------------------------------------------
-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep enum xyz.etkn.mobile.data.settings.* { <fields>; }
-keep enum xyz.etkn.mobile.data.update.UpdateSource { <fields>; }
