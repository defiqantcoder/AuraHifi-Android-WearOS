# VibePlay Wear OS ProGuard / R8 rules

# kotlinx.serialization (@Serializable Wear Data Layer payloads & models)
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
-keep,includedescriptorclasses class com.vibeplay.wear.**$$serializer { *; }

-keepclassmembers class com.vibeplay.core.model.** {
    *** Companion;
}
-keepclassmembers class com.vibeplay.core.sync.** {
    *** Companion;
}
-keepclasseswithmembers class com.vibeplay.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.vibeplay.core.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep @kotlinx.serialization.Serializable class ** { *; }
-keepclassmembers enum com.vibeplay.** { *; }
