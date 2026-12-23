# ProGuard rules for SmartScanReader
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations

# Keep kotlinx.serialization DTOs & AI/cloud/translation/update/backup/scanner/ocr models
-keep class com.smartscan.reader.data.remote.** { *; }
-keep class com.smartscan.reader.domain.ai.** { *; }
-keep class com.smartscan.reader.domain.cloud.** { *; }
-keep class com.smartscan.reader.domain.translate.** { *; }
-keep class com.smartscan.reader.domain.update.** { *; }
-keep class com.smartscan.reader.domain.backup.** { *; }
-keep class com.smartscan.reader.domain.scanner.** { *; }
-keep class com.smartscan.reader.domain.ocr.** { *; }

# Keep Room entities & generated classes
-keep class com.smartscan.reader.data.local.entity.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# Keep ML Kit classes used via reflection / Play Services
-dontwarn com.google.mlkit.**
-keep class com.google.mlkit.** { *; }
