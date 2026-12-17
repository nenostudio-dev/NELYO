# Keep runtime-reflected classes from the bundled yt-dlp / Jackson / Kotlin stack.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions, EnclosingMethod
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keep class kotlin.** { *; }
-keep class org.json.** { *; }
-keep class com.ultimatedownloader.app.MainActivity { *; }
-dontwarn kotlin.**
-dontwarn com.fasterxml.jackson.**

# commons-compress creates its ZIP extra-field parsers through reflection
# (ExtraFieldUtils.register -> Class.newInstance()). Without their public
# no-arg constructors the runtime fails while reading the downloaded
# Python/FFmpeg archives, so keep this library completely.
-keep class org.apache.commons.compress.** { *; }
-keep class org.apache.commons.io.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
