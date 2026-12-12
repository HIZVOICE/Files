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
