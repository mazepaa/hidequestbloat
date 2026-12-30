# The Xposed API is provided by LSPosed/Vector at runtime and is not packaged into the APK.
# Keep the API names intact if a future build ever bundles them, and silence the missing-class
# warnings for the compileOnly stub.
-dontwarn de.robv.android.xposed.**

# Xposed and LSPosed load these by name through reflection.
-keep class dev.hidequestbloat.HideQuestBloat { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }

# The native bridge is resolved by symbol name.
-keepclasseswithmembernames class * { native <methods>; }

# Activity entry point.
-keep class dev.hidequestbloat.SettingsActivity { *; }

# Xposed feature classes are invoked from framework callbacks and native JNI symbols.
# Keep all module-owned class/method names stable in release builds.
-keep class dev.hidequestbloat.** { *; }
