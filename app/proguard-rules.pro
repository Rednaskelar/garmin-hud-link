# AGP9 full-mode class merging broke androidx.startup's InitializationProvider
# (IllegalAccessError: merged kotlin internal class inaccessible) — crash before
# any app code ran. Pin the startup entry points so R8 keeps the manifest-
# instantiated provider and its initializer chain intact. Verified on-device
# (Android 12) before this rule file shipped.
-keep class androidx.startup.** { *; }
