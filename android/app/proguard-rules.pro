# Vajra: keep rules for code shrinking (R8). Shrink only: names stay as they are, so crash logs stay readable.
-dontobfuscate

# Vajra's own code (small; the accessibility service, activities, receivers and JSON handling must all stay).
-keep class com.vajra.agent.** { *; }

# On-phone AI runtime (Gemma via LiteRT-LM): called from native code through JNI.
-keep class com.google.ai.edge.** { *; }
-keepclasseswithmembernames class * { native <methods>; }

# On-device text recognition (ML Kit, bundled models) and the Play services classes it loads by name.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_** { *; }
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.**
-dontwarn org.tensorflow.**
-dontwarn javax.annotation.**
