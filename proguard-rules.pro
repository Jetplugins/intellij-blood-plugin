# Blood Pro: obfuscate implementation code while preserving all packaged resources.
# Descriptor entry points, services and persisted-state graphs are generated from
# the composed JAR into build/generated/proguard/entry-points.pro.
-dontshrink
-dontoptimize
-keepdirectories
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses,SourceFile,LineNumberTable
# IntelliJ uses metadata to recognize Kotlin object services. ProGuard 7.10 can
# rewrite the Kotlin metadata emitted by this project's compiler.
-keep class kotlin.Metadata

-keepclassmembers enum * { *; }
-keepclassmembers class * {
    @kotlin.jvm.JvmField *;
    @kotlin.jvm.JvmStatic *;
}

# Generated PSI participates in the platform's parser/visitor APIs.
-keep class dev.jetplugins.blood.generated.** { *; }
# Gson reads the pinned release manifest through these field names.
-keep class dev.jetplugins.blood.runtime.BloodToolRelease { *; }

# Optional IDE and JDK integrations are not all on the compile classpath.
# First-party Blood warnings are deliberately not suppressed.
-dontwarn com.**,org.**,kotlin.**,kotlinx.**,java.**,javax.**,jdk.**,sun.**,io.ktor.**
-dontnote
-keep class dev.jetplugins.blood.DeclarationInspection { *; }
-keep class dev.jetplugins.blood.SimplifyInspection { *; }
-keep class dev.jetplugins.blood.ManifestInspection { *; }
-keep class dev.jetplugins.blood.UnusedBindingInspection { *; }

# Several inherited grammar layers have private methods with the same JVM
# descriptor as final methods on their parent. Preserve their distinct names.
-keepclassmembers class dev.jetplugins.blood.engine.parser.** { <methods>; }
