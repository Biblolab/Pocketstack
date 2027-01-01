# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class com.biblolab.pocketstack.** {
    *** Companion;
}
-keepclasseswithmembers class com.biblolab.pocketstack.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.biblolab.pocketstack.**$$serializer { *; }

# SnakeYAML (reflection based YAML parsing for compose.yaml)
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn org.yaml.snakeyaml.**

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
