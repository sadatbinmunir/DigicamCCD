# SilverCCD serialized domain and export models
-keep class com.silverccd.camera.domain.model.** { *; }
-keep class com.silverccd.camera.data.export.RecipeQrPayload { *; }
-keep class com.silverccd.camera.data.export.RecipeQrPayload$** { *; }
-keep @kotlinx.serialization.Serializable class com.silverccd.camera.data.export.** { *; }
-keep @kotlinx.serialization.Serializable class com.silverccd.camera.domain.model.** { *; }

# Keep Companion objects, serializer() methods, and $$serializer classes
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.AnnotationsKt

-keep,includedescriptorclasses class com.silverccd.camera.data.export.**$$serializer { *; }
-keep,includedescriptorclasses class com.silverccd.camera.domain.model.**$$serializer { *; }
-keepclassmembers class com.silverccd.camera.data.export.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.silverccd.camera.domain.model.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.silverccd.camera.data.export.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.silverccd.camera.domain.model.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# Preserve enum lookups used by kotlinx.serialization
-keepclassmembers enum com.silverccd.camera.domain.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# General kotlinx.serialization R8 keep rules
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    public static ** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

-dontwarn com.google.mlkit.**
