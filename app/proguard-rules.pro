# SeB Player release keep rules (R8).
# jlibtorrent: JNI/SWIG native bindings must keep their names.
-keep class com.frostwire.jlibtorrent.** { *; }
-keep class org.libtorrent4j.** { *; }
# Media3 ships consumer rules, but keep session/player entry points safe.
-keep class androidx.media3.** { *; }
# Kotlin metadata / Compose runtime basics.
-keepattributes Signature, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }

-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
# Please add these rules to your existing keep rules in order to suppress warnings.
# This is generated automatically by the Android Gradle plugin.
-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient
-dontwarn org.w3c.dom.bootstrap.DOMImplementationRegistry
-keep class io.github.anilbeesetti.** { *; }
-dontwarn io.github.anilbeesetti.**
# SMBJ (network shares) references desktop-only JGSS + slf4j binder
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.StaticLoggerBinder
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
# Chromecast options provider is instantiated by class name
-keep class com.ksra.sebplayer.SebCastOptionsProvider { *; }
# Please add these rules to your existing keep rules in order to suppress warnings.
# This is generated automatically by the Android Gradle plugin.
-dontwarn javax.el.BeanELResolver
-dontwarn javax.el.ELContext
-dontwarn javax.el.ELResolver
-dontwarn javax.el.ExpressionFactory
-dontwarn javax.el.FunctionMapper
-dontwarn javax.el.ValueExpression
-dontwarn javax.el.VariableMapper# Cast / MediaRouter / GMS: instantiated reflectively, R8 must keep.
-keep class com.google.android.gms.cast.** { *; }
-keep class com.google.android.gms.internal.cast.** { *; }
-keep class androidx.mediarouter.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn org.bouncycastle.**
