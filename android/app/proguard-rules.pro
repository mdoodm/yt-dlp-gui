# R8 rules for the release and minified builds (on top of proguard-android-optimize.txt).
# AndroidX, Compose and Media3 ship their own consumer rules; the app itself uses no reflection.

# Readable crash traces: keep line numbers, hide the original file names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# youtubedl-android ships no consumer rules. getInfo() maps yt-dlp's JSON onto
# com.yausername.youtubedl_android.mapper.* (VideoInfo, VideoFormat, ...) with Jackson reflection,
# and the updater reads GitHub's release JSON. The library is a few dozen classes, so keep all of it.
-keep class com.yausername.** { *; }

# Jackson databind reads annotations, generic signatures and inner-class info at runtime, and
# creates (de)serializers and annotation-named classes reflectively. Keep it whole rather than
# chase each reflective path.
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses
-keep class com.fasterxml.jackson.** { *; }

# commons-compress unpacks the bundled Python/ffmpeg zips at first start. Its zip extra-field
# parsers are registered and instantiated by class, so keep the zip package.
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# Desktop-JDK classes Android does not have. Jackson only touches them from its optional ext
# helpers (Java7SupportImpl, DOMSerializer), which it loads inside try/catch, so they are safe to miss.
-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient
-dontwarn org.w3c.dom.bootstrap.DOMImplementationRegistry
