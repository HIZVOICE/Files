# Files R8 keep rules — deliberately minimal.
#
# Cross-referenced 2026-12-12 (Hizvoice standing rule):
# - Media3 1.4.1 (exoplayer/ui/common/datasource/extractor AARs) ships
#   consumer proguard.txt rules covering its reflection constructors
#   (DefaultRenderersFactory, DefaultMediaSourceFactory, PlayerView, ...).
#   Verified by reading the published AARs from Google Maven.
# - Coil 3 (coil-kt/coil on GitHub + coil-kt.github.io FAQ): "You do not
#   need to add any custom rules for Coil if you use R8... The rules are
#   added automatically." coil-core bundles shrinker rules for its
#   ServiceLoader component discovery.
# - Jetpack Compose ships consumer rules; no Compose-specific keeps are
#   needed and blanket keeps (androidx.compose.**) defeat R8's Compose
#   optimizations (skydoves/compose-performance-skills, GitHub).
# - App code has no reflection, no JSON/serialization, no DI, no custom
#   Parcelable/Serializable, no resource-by-name lookups (grep-verified).
#   FTP server, payload.bin parser (hand-walked protobuf) and root shell
#   are plain Kotlin/sockets/Process — nothing for R8 to break.
# - Manifest components (MainActivity, FtpService, PlaybackService,
#   InstallResultReceiver, FileProvider) are kept by R8 automatically.
#
# The one app-specific risk: enums persisted BY NAME in SharedPreferences
# (ThemeMode, SortOrder, FileCategory counts cache — see data/Settings.kt).
# If R8 renamed enum constants, a release APK installed over the debug
# build would read stored names it no longer recognizes and silently reset
# theme/sort/counts. Keep app enum constant names stable.
-keepclassmembers enum com.hizvoice.filemanger.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# commons-compress (V1.0.6 archive crash fix, phone-proven):
# ZipFile.<init> triggers ExtraFieldUtils.<clinit>, which registers
# every *ExtraField class reflectively and checks each is concrete.
# R8 full-mode optimization turned AsiExtraField non-concrete
# (deobfuscated from the V1.0.5 mapping: k4.P=ZipFile,
# k4.g=ExtraFieldUtils, k4.a=AsiExtraField), so opening ANY zip in
# the release build crashed with "class k4.a is not a concrete
# class" while unobfuscated unit tests passed. Keep the archive
# entry points and extra-field registry intact; the CI mapping
# gate fails the build if these names are ever renamed again.
-keep class org.apache.commons.compress.archivers.zip.*ExtraField { *; }
-keep class org.apache.commons.compress.archivers.zip.ExtraFieldUtils { *; }
-keep class org.apache.commons.compress.archivers.zip.ZipFile { *; }
-keep class org.apache.commons.compress.archivers.sevenz.** { *; }
-keep class org.apache.commons.compress.archivers.tar.** { *; }
-keep class org.apache.commons.compress.compressors.gzip.** { *; }
-keep class org.apache.commons.compress.compressors.bzip2.** { *; }
-keep class org.apache.commons.compress.compressors.xz.** { *; }
# Optional commons-compress codecs we do not ship (zstd/brotli):
# keeping compressors.** wholesale made R8 demand their classes.
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-keep class org.tukaani.xz.** { *; }
