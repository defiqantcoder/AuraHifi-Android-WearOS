# VibePlay Android ProGuard / R8 rules

# Native Rust JNI bridges
-keep class com.vibeplay.core.audio.NativeUac2Bridge { *; }
-keep class com.vibeplay.core.audio.NativeSpatialBridge { *; }

# kotlinx.serialization (@Serializable models, Companion.serializer(), $$serializer)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.vibeplay.core.model.**$$serializer { *; }
-keep,includedescriptorclasses class com.vibeplay.core.sync.**$$serializer { *; }
-keep,includedescriptorclasses class com.vibeplay.core.audio.Uac2TelemetrySnapshot$$serializer { *; }
-keep,includedescriptorclasses class com.vibeplay.app.**$$serializer { *; }

-keepclassmembers class com.vibeplay.core.model.** {
    *** Companion;
}
-keepclassmembers class com.vibeplay.core.sync.** {
    *** Companion;
}
-keepclassmembers class com.vibeplay.core.audio.Uac2TelemetrySnapshot {
    *** Companion;
}
-keepclasseswithmembers class com.vibeplay.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.vibeplay.core.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.vibeplay.core.audio.Uac2TelemetrySnapshot {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep @kotlinx.serialization.Serializable class ** { *; }
-keepclassmembers enum com.vibeplay.** { *; }

# Room database generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**
