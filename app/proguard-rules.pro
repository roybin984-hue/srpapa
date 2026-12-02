# R8 / ProGuard hardening & obfuscation for SR TermHost APK
-repackageclasses 'sr'
-allowaccessmodification
-optimizationpasses 3
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable

# Strip debug logs in release APK
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}

# Preserve Firestore @Keep models & annotations
-keep class com.example.data.model.** { *; }
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.firestore.DocumentId <fields>;
    @com.google.firebase.firestore.ServerTimestamp <fields>;
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Credential Manager & Google Identity
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Manifest components & AndroidX startup/core factory
-keep public class com.example.MainActivity { *; }
-keep public class com.example.service.HostForegroundService { *; }
-keep class androidx.core.app.CoreComponentFactory { *; }
-keep class com.google.firebase.components.ComponentDiscoveryService { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }
