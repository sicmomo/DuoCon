# Keep Shizuku / AIDL classes used through reflection and bound interfaces.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.server.** { *; }

# Only the components the system instantiates by name must keep their names; every other class of
# this app is referenced statically and can be shrunk/renamed/repackaged by R8.
-keep class com.duo.gestures.MainActivity { *; }
-keep class com.duo.gestures.GestureService { *; }
-keep class com.duo.gestures.DuoNotificationListener { *; }

# Compaction: shorter names + one package compress better inside the (uncompressed) classes.dex.
-repackageclasses 'o'
-allowaccessmodification
-overloadaggressively
