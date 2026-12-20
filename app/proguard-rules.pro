# AutoPilot v7 ProGuard / R8 Keep Rules

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Shizuku / Sui IPC & UserService
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep interface moe.shizuku.** { *; }
-keep class com.example.privilege.IShizukuProbeService { *; }
-keep class com.example.privilege.IShizukuProbeService$* { *; }
-keep class com.example.privilege.ShizukuProbeUserService { *; }
-keepclassmembers class com.example.privilege.ShizukuProbeUserService {
    public <init>(...);
    public *;
}

# Room Database
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keepclassmembers class * {
    @androidx.room.Dao *;
}

# AndroidX WebKit
-keep class androidx.webkit.** { *; }
-dontwarn org.chromium.support_lib_boundary.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn java.lang.invoke.**

# JavaScript Interfaces (if any)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
