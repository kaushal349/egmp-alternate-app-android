# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.bluewink.android.**$$serializer { *; }
-keepclassmembers class com.bluewink.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.bluewink.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Tink / AndroidX Security Crypto compile-time annotations
-keepclassmembers enum com.bluewink.android.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontwarn com.google.errorprone.annotations.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# osmdroid (OpenStreetMap offline tile cache)
-dontwarn org.osmdroid.**
-keep class org.osmdroid.** { *; }
