# ProGuard rules for SmartScanReader
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations

# Keep kotlinx.serialization DTOs & translation models
-keep class com.smartscan.reader.data.remote.** { *; }
-keep class com.smartscan.reader.domain.translate.** { *; }

# Keep Room entities & generated classes
-keep class com.smartscan.reader.data.local.entity.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# Keep ML Kit classes used via reflection / Play Services
-dontwarn com.google.mlkit.**
-keep class com.google.mlkit.** { *; }
