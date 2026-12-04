# Tessera R8 rules.

# Room: generated *_Impl classes are created reflectively.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# AppWidgetHost: our host view subclass is instantiated by the host.
-keep class app.tessera.launcher.widgets.TesseraWidgetHostView { *; }
-keep class * extends android.appwidget.AppWidgetHostView { *; }

# Optional local overlay (extra report targets), loaded by name; absent in public builds.
-keep class app.tessera.launcher.local.LocalOverlay { public <init>(); }

# StatusBarManager.expandNotificationsPanel is called via reflection.
-dontwarn android.app.StatusBarManager

# kotlinx.serialization (used by import / features).
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.tessera.**$$serializer { *; }

# Enums stored by name in Room / DataStore.
-keepclassmembers enum app.tessera.** { *; }
