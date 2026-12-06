# OkHttp / kotlinx.serialization / Room 的保留规则（release 目前未开启混淆，仅作占位）
-keepattributes Signature
-keepattributes *Annotation*

# kotlinx.serialization
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class cn.tychina.ownerplans.**$$serializer { *; }
-keepclassmembers class cn.tychina.ownerplans.** {
    *** Companion;
}

# OkHttp（含 okhttp-sse）
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
