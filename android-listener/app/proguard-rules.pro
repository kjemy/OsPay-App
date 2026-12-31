# Room database entities & DAOs
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class * { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase { <init>(); }

# AndroidX Security-Crypto / Keystore
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# MLKit QR Barcode Scanning
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# Strip verbose/debug logging calls in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
