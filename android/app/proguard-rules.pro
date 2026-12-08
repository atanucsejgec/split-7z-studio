# Compose and AndroidX ship their own consumer R8 rules, so little is needed here.

# Keep the app entry points (also kept via the manifest, listed for clarity).
-keep class com.crontel.split7zstudio.MainActivity { *; }

# The native engine is executed by path (lib7zz.so), not referenced by R8, so it
# is never stripped — resource shrinking only touches res/, not jniLibs.

# Quieten notes about optional, absent classes pulled in transitively.
-dontwarn org.slf4j.**
