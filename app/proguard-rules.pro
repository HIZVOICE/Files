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

# commons-compress (V1.0.6/V1.0.7 archive crash, phone-proven twice):
# ZipFile.<init> triggers ExtraFieldUtils.<clinit>, which registers
# every extra-field class reflectively and checks each is concrete.
# R8 full-mode optimization turned AsiExtraField non-concrete in
# V1.0.5 (k4.a) and X5455_ExtendedTimestamp in V1.0.6
# (org.apache.commons.compress.archivers.zip.t — it does not match
# the round-1 *ExtraField keep pattern, and siblings X000A_NTFS,
# X7875_NewUnix etc. were renamed too), so opening ANY zip in the
# release build crashed while unobfuscated unit tests passed.
# Round 2 stops whack-a-mole: keep the whole library. Size cost is
# small (library is ~1 MB) and the CI mapping gate now fails if
# ANY org.apache.commons.compress class is renamed.
-keep class org.apache.commons.compress.** { *; }
# junrar (V1.4.3 RAR): same wholesale-keep lesson; slf4j is
# dontwarn-ed below (no provider shipped, NOP logger).
-keep class com.github.junrar.** { *; }
-keep class org.tukaani.xz.** { *; }
# Optional commons-compress codecs we do not ship: keeping the
# library wholesale makes R8 demand their classes; dontwarn is the
# documented route (commons-compress optional dependencies).
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.lz4.**
-dontwarn net.jpountz.**
-dontwarn com.github.jponge.**
-dontwarn org.xerial.snappy.**
-dontwarn org.tukaani.xz.**
-dontwarn org.objectweb.asm.**

# smbj + sshj (V1.2.0 SMB/SFTP): both use reflection and
# ServiceLoader-style discovery (sshj crypto/key providers, smbj
# message factories, BouncyCastle JCE providers). Same lesson as
# commons-compress: keep wholesale, gate in CI mapping check.
# Size cost accepted; correctness in release is the priority.
-keep class com.hierynomus.** { *; }
-keep class net.schmizz.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class net.engio.mbassador.** { *; }
# Optional sshj/smbj integrations we do not ship.
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.**
-dontwarn com.sun.**
-dontwarn org.slf4j.**
-dontwarn javax.el.**
-dontwarn javax.naming.**

# apksig (V1.3.0 APK re-sign): reflection over JCA providers and
# signing-block parsers; keep wholesale, gate in CI mapping check.
-keep class com.android.apksig.** { *; }
-dontwarn com.android.apksig.**

# NextLib FFmpeg decoders (V1.5.7): the AAR's consumer rules keep
# native method names, but the decoder/renderer classes were
# still renamed in the V1.5.6 mapping (FfmpegAudioRenderer -> b).
# JNI registration and native callbacks look classes up by name,
# so keep the whole library wholesale — same lesson as
# commons-compress/smbj above — and gate it in CI's mapping check.
-keep class org.videolan.** { *; }
-dontwarn org.videolan.**

# V1.5.22 JNI PTY
-keep class com.hizvoice.filemanger.ui.terminal.PtyNative { *; }
