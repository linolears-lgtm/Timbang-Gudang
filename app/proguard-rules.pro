# Disable heavy R8 optimization passes to keep release bundling fast (shrinking & obfuscation stay active)
-dontoptimize

# Keep Firestore models and @Keep annotated classes
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class com.example.data.model.** { *; }
-keepclassmembers class com.example.data.remote.** { *; }
-keepclassmembers class com.example.data.local.** { *; }

# Firebase App Check & reCAPTCHA Enterprise (required for R8 optimized/release builds)
-keep class com.google.firebase.appcheck.** { *; }
-keepclassmembers class com.google.firebase.appcheck.** { *; }
-keep class com.google.android.recaptcha.** { *; }
-keep class com.google.android.gms.recaptchabase.** { *; }
-keep class com.google.android.gms.internal.recaptcha.** { *; }
-keep class com.google.android.gms.internal.recaptchabase.** { *; }
-dontwarn com.google.firebase.appcheck.**
-dontwarn com.google.android.recaptcha.**

# ML Kit On-Device Text Recognition
-keep class com.google.mlkit.vision.text.** { *; }
-dontwarn com.google.mlkit.**

# Moshi & Retrofit
-keepclassmembers class * {
    @com.squareup.moshi.FromJson <methods>;
    @com.squareup.moshi.ToJson <methods>;
}
-keep class com.squareup.moshi.** { *; }
-keep class retrofit2.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
