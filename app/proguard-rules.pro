# Keep source file and line numbers for readable crash/runtime logs.
-keepattributes SourceFile,LineNumberTable

# Enums persisted by name in DataStore, Room, and kotlinx.serialization.
-keepclassmembers enum app.inkcard.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# kotlinx.serialization models (Navigation 3 routes, TaskSpec, Settings profiles, EditParams).
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class app.inkcard.**$$serializer { *; }
-keepclassmembers class app.inkcard.** {
    *** Companion;
}
-keepclasseswithmembers class app.inkcard.** {
    kotlinx.serialization.KSerializer serializer(...);
}
