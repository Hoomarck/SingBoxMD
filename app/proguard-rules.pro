# SingboxMD release shrinking rules (R8 full mode compatible).

# libbox gomobile bindings and callbacks are invoked from Go via JNI/reflection.
-keep class go.** { *; }
-keep class io.nekohasekai.** { *; }

# Project implementations of libbox/gomobile callback interfaces must keep
# their class and method names for JNI/interface dispatch.
-keep class io.github.hoomarck.singboxmd.bg.** { *; }
-keep class io.github.hoomarck.singboxmd.ipc.NativeLibboxCommandBridge { *; }
-keep class io.github.hoomarck.singboxmd.ipc.NativeLibboxCommandBridge$* { *; }
-keep class io.github.hoomarck.singboxmd.ipc.LibboxClient { *; }
-keep class io.github.hoomarck.singboxmd.ipc.LibboxClient$* { *; }

# kotlinx.serialization generated serializers and companion serializer() lookups.
-keepattributes *Annotation*,InnerClasses,Signature,Exceptions
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.hoomarck.singboxmd.**$$serializer { *; }
-keepclassmembers class io.github.hoomarck.singboxmd.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.hoomarck.singboxmd.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

# Enum names/values/valueOf back saved-state keys, presets and mode parsers.
-keep enum io.github.hoomarck.singboxmd.** { *; }
-keepclassmembers enum io.github.hoomarck.singboxmd.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ViewModelProvider reflectively instantiates AndroidViewModel(Application).
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}
