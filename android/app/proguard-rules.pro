-keep class libv2ray.** { *; }
-keep class go.** { *; }
-dontwarn go.**
-dontwarn libv2ray.**
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, RuntimeVisibleAnnotations, AnnotationDefault
-keep,includedescriptorclasses class com.solanvpn.app.**$$serializer { *; }
-keepclassmembers class com.solanvpn.app.** { *** Companion; }
-keepclasseswithmembers class com.solanvpn.app.** { kotlinx.serialization.KSerializer serializer(...); }
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**

-keep class androidx.work.** { *; }
-keep interface androidx.work.** { *; }
-keep class androidx.work.Worker { *; }
-keep class androidx.work.CoroutineWorker { *; }
-keep class androidx.work.ListenableWorker { *; }
-keep class androidx.work.WorkManagerInitializer { *; }
-keep class androidx.work.Configuration$Provider { *; }
-keep class * implements androidx.work.Configuration$Provider { *; }
-keep class * extends androidx.work.Worker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-dontwarn androidx.work.**

-keep class androidx.startup.** { *; }
-keep interface androidx.startup.** { *; }
-keep class androidx.startup.InitializationProvider { *; }
-keep class * extends androidx.startup.Initializer { *; }
-keep class androidx.startup.R$string { *; }
-keep class androidx.startup.R { *; }
-dontwarn androidx.startup.**

-keep class com.solanvpn.app.SolanApp { *; }
-keep class com.solanvpn.app.MainActivity { *; }
-keep class com.solanvpn.app.vpn.SolanVpnService { *; }
-keep class com.solanvpn.app.vpn.SolanPushService { *; }
-keep class com.solanvpn.app.vpn.PingOverlayService { *; }
-keep class com.solanvpn.app.vpn.BootReconnectReceiver { *; }
-keep class com.solanvpn.app.vpn.AnnouncementWorker { *; }
-keep class com.solanvpn.app.widget.SolanVpnWidgetProvider { *; }
-keep class com.solanvpn.app.widget.SolanVpnWidgetActionReceiver { *; }
-keep class com.solanvpn.app.widget.SolanVpnTileService { *; }
-keep class * extends android.app.Application { <init>(); }
-keep class * extends android.app.Activity { <init>(); }
-keep class * extends android.app.Service { <init>(); }
-keep class * extends android.net.VpnService { <init>(); }
-keep class * extends android.service.quicksettings.TileService { <init>(); }
-keep class * extends android.content.BroadcastReceiver { <init>(); }
-keep class * extends android.appwidget.AppWidgetProvider { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

-keep class com.solanvpn.app.data.** { *; }
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**
-keep class retrofit2.** { *; }
-dontwarn retrofit2.**
-keep class org.json.** { *; }
