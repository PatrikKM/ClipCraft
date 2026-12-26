# Keep kotlinx.serialization serializers and generic type signatures
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class com.clipcraft.editor.data.RecentExport {
    *** Companion;
}
-keep,includedescriptorclasses class com.clipcraft.editor.data.RecentExport$serializer { *; }
-keep,includedescriptorclasses class com.clipcraft.editor.data.RecentExport$$serializer { *; }
-keep,includedescriptorclasses class com.clipcraft.editor.domain.model.EditorMode { *; }

# Keep FFmpegKit native JNI callbacks
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**
-dontwarn com.arthenica.smartexception.**
