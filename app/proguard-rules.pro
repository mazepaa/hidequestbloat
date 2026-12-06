# The Xposed API is provided by LSPosed/Vector at runtime and is not packaged into the APK.
# Keep the API names intact if a future build ever bundles them, and silence the missing-class
# warnings for the compileOnly stub.
-keep class de.robv.android.xposed.** { *; }
-dontwarn de.robv.android.xposed.**

# Xposed and LSPosed load these by name through reflection.
-keep class dev.hidequestbloat.HideQuestBloat { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
-keep class * implements de.robv.android.xposed.IXposedHookZygoteInit { *; }
-keepclassmembers class de.robv.android.xposed.** { *; }
-keep class de.robv.android.xposed.** { *; }

# The native bridge is resolved by symbol name.
-keepclasseswithmembernames class * { native <methods>; }

# Activity entry point.
-keep class dev.hidequestbloat.SettingsActivity { *; }
