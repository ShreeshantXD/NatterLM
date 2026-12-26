# The source is public, so keep names and get readable crash reports.
-dontobfuscate

# Optional JPEG 2000 decoder that PdfBox references but this app does not ship.
-dontwarn com.gemalto.jp2.**

# PdfBox creates these by reflection when it opens a protected PDF.
-keepclassmembers class * extends com.tom_roush.pdfbox.pdmodel.encryption.SecurityHandler {
    <init>(...);
}

# LiteRT-LM calls these from native code.
-keep class com.google.ai.edge.litertlm.* { *; }

# The mail library finds its parts by the names in its own text files.
-keep class com.sun.mail.** { *; }
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-keep class com.sun.activation.** { *; }
-dontwarn java.awt.**
-dontwarn java.beans.Beans
-dontwarn javax.security.**
-dontwarn javax.activation.**
