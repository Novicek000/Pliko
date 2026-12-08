-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- Network, archive and server libraries ----
# These load algorithms / handlers by class name, so keep them whole.
-keep class com.jcraft.jsch.** { *; }
-keep class com.hierynomus.** { *; }
-keep class com.rapid7.client.dcerpc.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class org.apache.ftpserver.** { *; }
-keep class org.apache.mina.** { *; }
-keep class org.apache.commons.net.** { *; }
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class net.lingala.zip4j.** { *; }
-keep class com.github.junrar.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class app.pliko.shizuku.** { *; }

# Optional dependencies of the libraries above that are not on Android.
-dontwarn com.sun.**
-dontwarn javax.**
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.**
-dontwarn org.bouncycastle.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.**
-dontwarn org.objectweb.asm.**
-dontwarn org.osgi.**
-dontwarn io.airlift.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn org.apache.commons.lang3.**
-dontwarn org.springframework.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn kotlin.jvm.internal.**
-dontwarn okhttp3.internal.platform.**
-dontwarn sun.**
-dontwarn jdk.**
-dontwarn org.ietf.**
-dontwarn org.apache.mina.**
-dontwarn org.apache.ftpserver.**
-dontwarn com.jcraft.jsch.**
-dontwarn com.hierynomus.**
-dontwarn org.apache.commons.compress.**
-dontwarn java.beans.**
-dontwarn java.awt.**
# Optional JDK-only integrations of the libraries above are never used on Android.
-ignorewarnings

# pdfbox-android (PDF → Word): fonts and filters are looked up by name.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
