# Preserve line numbers and file names for readable crash traces
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep native JNI entry points across all bundled libraries
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# LiteRT-LM & LiteRT NPU runtime (JNI callbacks, reflection, model configs)
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.**

# Sherpa-ONNX neural TTS JNI wrapper
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Room entities, DAOs, and generated database classes
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }

# Keep AndroidX / Compose / Coroutines compatibility
-dontwarn org.apache.commons.compress.**
-dontwarn java.lang.management.**
