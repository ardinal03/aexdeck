# Keep kotlinx.serialization generated serializers and protocol DTOs
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ucp.client.**$$serializer { *; }
-keep class com.ucp.client.data.protocol.UcpProtocol$** { *; }
-keep class com.ucp.client.presentation.navigation.** { *; }
-keepclassmembers class com.ucp.client.** {
    *** Companion;
}
-keepclasseswithmembers class com.ucp.client.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp (used by Coil ImageLoader)
-dontwarn okhttp3.**
-dontwarn okio.**

# BouncyCastle Ed25519
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.crypto.params.Ed25519** { *; }
-keep class org.bouncycastle.crypto.signers.Ed25519** { *; }

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
