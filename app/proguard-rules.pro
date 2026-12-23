# Adapt META-INF/xposed/java_init.list if entry class names ever change
-adaptresourcefilecontents META-INF/xposed/java_init.list

# Keep Xposed module entry point and libxposed API subclasses
-keep class com.hellovoid.padthemeunlock.xposed.HookEntry {
    public <init>();
    public void on*(...);
}
-keep public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
    public void on*(...);
}

# Keep libxposed service provider, helper, and AIDL binder interfaces
-keep class io.github.libxposed.service.** { *; }
-keep interface io.github.libxposed.service.** { *; }

-dontwarn io.github.libxposed.api.**
-dontwarn io.github.libxposed.annotation.**
