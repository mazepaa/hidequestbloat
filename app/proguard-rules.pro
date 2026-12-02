# The Xposed API is provided by LSPosed/Vector at runtime and is not packaged into the APK.
# Keep the API names intact if a future build ever bundles them, and silence the missing-class
# warnings for the compileOnly stub.
-keep class de.robv.android.xposed.** { *; }
-dontwarn de.robv.android.xposed.**
