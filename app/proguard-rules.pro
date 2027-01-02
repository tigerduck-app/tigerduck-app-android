# Add project specific ProGuard rules here.
-keep class org.ntust.app.tigerduck.network.model.** { *; }
-keep class org.ntust.app.tigerduck.data.model.** { *; }
# Course moved from data.model to :shared in v1.4.0. Without this keep,
# R8 renames Course's fields and Gson can't repopulate them from cache
# files written by v1.3.x — every reference field deserializes as null
# and WearScheduleBridge$CourseDto.<init> NPEs from TigerDuckApp.onCreate
# on the first open after upgrade.
-keep class org.ntust.app.tigerduck.shared.** { *; }
-keep class org.ntust.app.tigerduck.data.cache.DataCache$* { *; }
# Information-system portal snapshot, Gson-persisted to filesDir/portal. Lives
# outside the kept model packages, so without this R8 could rename its fields
# between releases and every snapshot on disk would stop matching after upgrade.
-keep class org.ntust.app.tigerduck.data.cache.PortalLinksSnapshot { *; }
# Wire DTO Gson-serializes to the watch. Unannotated fields, so R8 must
# not rename them — otherwise the phone sends obfuscated JSON keys the
# watch-side CourseWire can't recognize.
-keep class org.ntust.app.tigerduck.wear.WearScheduleBridge$* { *; }

# Glance addresses a widget provider by its *canonical class name* across
# upgrades: GlanceAppWidgetManager persists a receiver -> provider name map in
# its own DataStore, getGlanceIds(provider) resolves through the reverse of it,
# and the map is never pruned — it is only rebuilt when missing outright. So a
# provider name that gets reused for a different class in a later build resolves
# to whichever receiver held it in the previous one, and a layout can be pushed
# into another widget's appWidgetId. That is the same shape as the v1.4.0 Gson
# incident above: a name that outlives the build that wrote it must not be
# obfuscated.
#
# The manifest pins the receivers. It does NOT pin the GlanceAppWidget
# subclasses — checked against seeds.txt, no rule seeds them — yet R8 leaves
# their names alone today anyway, for reasons no rule in the merged
# configuration accounts for. That is luck, not a guarantee, so pin them.
# Cheap: -keepnames still allows shrinking and member obfuscation.
-keepnames class * extends androidx.glance.appwidget.GlanceAppWidget
-keepnames class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver

# Gson — TypeToken<List<Course>>() {} anonymous subclasses lose their generic
# signature under R8 full mode (default since AGP 8.x), which makes
# fromJson(json, type) deserialize each element as LinkedTreeMap. The cast
# back to the expected element type is unchecked at runtime, and the bug
# only surfaces when downstream code touches a property — e.g. cached
# courses fail to load on reopen because cached.associateBy { it.courseNo }
# throws ClassCastException, which the coroutine scope swallows.
-keepattributes Signature
-keepattributes *Annotation*

-keep class * extends com.google.gson.TypeAdapter { *; }
-keep class * extends com.google.gson.TypeAdapterFactory { *; }
-keep class * extends com.google.gson.JsonSerializer { *; }
-keep class * extends com.google.gson.JsonDeserializer { *; }

-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

-keep,allowobfuscation,allowshrinking,allowoptimization class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking,allowoptimization class * extends com.google.gson.reflect.TypeToken

# School Mail — Angus Mail finds its protocol providers through
# META-INF/javamail.providers and its StreamProvider through ServiceLoader,
# both by class name, so none of these may be renamed or stripped.
-keep class org.eclipse.angus.mail.** { *; }
-keep class org.eclipse.angus.activation.** { *; }
-keep class jakarta.mail.** { *; }
-keep class jakarta.activation.** { *; }
-dontwarn java.awt.**
-dontwarn java.beans.**
-dontwarn javax.security.sasl.**
-dontwarn javax.naming.**
# OAuth2 SASL client path (unused — the server is AUTH LOGIN only) and
# angus-activation's optional GraalVM native-image integration, neither
# reachable on Android. R8-generated via missing_rules.txt.
-dontwarn javax.security.auth.callback.NameCallback
-dontwarn org.graalvm.nativeimage.hosted.Feature$BeforeAnalysisAccess
-dontwarn org.graalvm.nativeimage.hosted.Feature$IsInConfigurationAccess
-dontwarn org.graalvm.nativeimage.hosted.Feature
-dontwarn org.graalvm.nativeimage.hosted.RuntimeReflection

# The file viewer's archives: Commons Compress reads Zstandard through the
# zstd-jni native library, which the app doesn't ship; Archives marks a
# Zstandard entry as unsupported before anything reaches that class.
# R8-generated via missing_rules.txt.
-dontwarn com.github.luben.zstd.ZstdInputStream

# Release builds drop Log.v, Log.d and Log.i. Logcat is open to adb and to
# every bug report, and those lines print course numbers, ids and server
# replies. Log.w and Log.e stay, so they name an exception by its class and
# never print its message. Without "return 0", R8 keeps a call whose result
# the compiled Kotlin still reads, such as the last line of an if-else branch.
-assumenosideeffects class android.util.Log {
    public static int v(...) return 0;
    public static int d(...) return 0;
    public static int i(...) return 0;
}

# Those warnings and errors name a failure by its exception's class
# (logSummary()), and F-Droid keeps no mapping.txt that would decode an
# obfuscated one such as "v44"; the release workflow keeps the Play build's
# on the GitHub Release, which no logcat reader has at hand. -keepnames
# still lets R8 drop unused exceptions and rename their members.
-keepnames class * extends java.lang.Throwable

# libVLC's native code finds its classes, fields and methods by name, and the
# library ships no rules of its own.
-keep class org.videolan.libvlc.** { *; }

# libarchive's native code finds its classes, fields and methods by name too, every one of them as
# it loads, and its library's own rules are empty.
-keep class me.zhanghai.android.libarchive.** { *; }
