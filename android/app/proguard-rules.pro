# Keep JNI native bridge methods and callbacks invoked from libyue_core.so
-keep class vn.tp.yue.nativecore.YueNative {
    *;
}
-keep class vn.tp.yue.nativecore.** {
    native <methods>;
}

# Keep AndroidManifest components
-keep public class vn.tp.yue.YueApp
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.ContentProvider

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
