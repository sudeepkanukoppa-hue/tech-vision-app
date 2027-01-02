# Tech Vision v17.0 — R8 Obfuscation, Shrinking & Optimization Rules
-optimizationpasses 5
-dontusemixedcaseclassnames
-repackageclasses 'o'
-allowaccessmodification
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,InnerClasses,EnclosingMethod

# Keep all AndroidManifest entrypoints intact (preserves persistent permissions across updates!)
-keep public class com.sudeep.va.VaApp { *; }
-keep public class com.sudeep.va.Main { *; }
-keep public class com.sudeep.va.Assist { *; }
-keep public class com.sudeep.va.Quick { *; }
-keep public class com.sudeep.va.Upi { *; }
-keep public class com.sudeep.va.ForceUpdate { *; }
-keep public class com.sudeep.va.ProjectionActivity { *; }
-keep public class com.sudeep.va.VoiceMicActivity { *; }
-keep public class com.sudeep.va.ApkProvider { *; }
-keep public class com.sudeep.va.PackageReplacedReceiver { *; }
-keep public class com.sudeep.va.TimeAnnouncerReceiver { *; }

# Keep Android resource IDs referenced cleanly
-keepclassmembers class **.R$* {
    public static <fields>;
}

# Keep JavaScript interface / WebView callbacks safe if added
-keepattributes JavascriptInterface

# Suppress benign warnings from android.jar reflection / optional API levels
-dontwarn android.**
-dontwarn org.json.**
-dontwarn org.xmlpull.**

# Keep reflection-loaded Offline OCR engines (Tesseract4Android 4.9.0 & Google ML Kit)
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-dontwarn com.googlecode.tesseract.android.**
-dontwarn com.googlecode.leptonica.android.**
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Keep reflection-loaded Google Play In-App Update SDK (Play flavor)
-keep class com.google.android.play.core.** { *; }
-dontwarn com.google.android.play.core.**
