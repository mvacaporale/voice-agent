# Add project specific ProGuard rules here.

# Keep Gson model classes
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.voiceagent.TokenRequest { *; }
-keep class com.voiceagent.TokenResponse { *; }
-keep class com.voiceagent.ConversationTextRequest { *; }
-keep class com.voiceagent.ConversationResponse { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
