plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hizvoice.filemanger"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hizvoice.filemanger"
        minSdk = 30
        targetSdk = 35
        // V1.0.6: NextLib FFmpeg native decoders ship per-ABI;
        // arm64-v8a only keeps the APK small (camellia is arm64).
        ndk {
            abiFilters += "arm64-v8a"
        }
        versionCode = 73
        versionName = "1.5.48"
    }

    // V1.3.0 fixed signing key (Hizvoice: uninstall before every
    // update because each CI runner minted a fresh debug key).
    // CI decodes the repo-secret keystore and exports
    // FILES_KEYSTORE_PATH / FILES_KEYSTORE_PASSWORD; debug AND
    // release sign with the SAME fixed key, so updates install
    // over. Local builds without the env keep the debug key.
    // Cert SHA-256: 609d1bb27866abc737fb14de53a3724dd3ed1541591bd420e519d799811c49ec
    signingConfigs {
        create("fixed") {
            val ksPath = System.getenv("FILES_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("FILES_KEYSTORE_PASSWORD")
                keyAlias = "files"
                keyPassword = System.getenv("FILES_KEYSTORE_PASSWORD")
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        debug {
            if (!System.getenv("FILES_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("fixed")
            }
        }
        release {
            // R8 full mode (AGP 8+ default): shrink + obfuscate code and
            // resources. Same versionCode/versionName as debug — this is
            // the same V1.0.3, just a much smaller artifact (debug is
            // 67.7 MB; target ~15-25 MB) for WhatsApp delivery and for
            // runtime install inside the emulator watchdog window.
            isMinifyEnabled = true
            isShrinkResources = true
            // Fixed key when CI provides it (installs over debug and
            // over previous releases); debug key only for local builds.
            signingConfig = if (
                !System.getenv("FILES_KEYSTORE_PATH").isNullOrBlank()
            ) {
                signingConfigs.getByName("fixed")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    // V1.5.22 PTY native (cpp/pty.c) for CMD terminal.
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }
    ndkVersion = "26.3.11579264"

    packaging {
        // V1.5.20 LibVLC slim packaging: compress native libs in
        // the APK (legacy extraction at install) instead of
        // storing libvlc.so uncompressed — 67.8MB -> ~35MB.
        jniLibs {
            useLegacyPackaging = true
            // V1.5.48 custom LibVLC: stripped libvlc.so +
            // libvlcjni.so from source in jniLibs; exclude
            // stock AAR copies. Java classes stay from AAR,
            // libc++_shared stays stock.
            pickFirsts += setOf(
                "lib/arm64-v8a/libvlc.so",
                "lib/arm64-v8a/libvlcjni.so"
            )
        }
        // V1.5.48 DEX compression: dex was stored raw
        // (12.89 MB); legacy packaging deflates it in the
        // APK (~5.5 MB), installer extracts at install.
        dex {
            useLegacyPackaging = true
        }
        resources {
            // BouncyCastle (smbj/sshj) ships signed multi-release
            // jars; duplicate META-INF entries break packaging.
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                // V1.5.48: BouncyCastle Picnic post-quantum
                // tables (1.16 MB) — nothing in Files uses
                // Picnic; BC is SSH/SMB certs only.
                "org/bouncycastle/pqc/**"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.navigation:navigation-compose:2.8.0")

    // Material 3 Expressive — main UI style for Files.
    // BOM 2024.09.00 pulls material3 1.3.0, which carries the Expressive
    // shape / motion APIs used in ui/theme/Theme.kt. Do NOT add an XML
    // theme: all theming is in Kotlin (see Theme.kt).
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation-layout")

    // Coil 3 — permissive (Apache-2.0) image loading for thumbnails. V1.
    implementation("io.coil-kt.coil3:coil-compose:3.0.2")

    // Media3 (Apache-2.0) — V1.0 in-app video/audio player.
    // media3-session (V1.0.2) moves playback into a MediaSessionService
    // so audio keeps playing in the background with notification controls.
    implementation("androidx.media3:media3-exoplayer:1.8.0")
        implementation("androidx.media3:media3-session:1.8.0")
    // V1.0.6 AVI playback: Media3's AviExtractor (present since
    // 1.4.1, fixes accumulated to 1.8.0) demuxes AVI, but codec
    // support is device MediaCodec only. NextLib (anilbeesetti/
    // nextlib, GPL-3.0) adds FFmpeg software decoders (H.264/HEVC/
    // VP8/VP9 video; AC3/EAC3/DTS/TrueHD/FLAC/Opus/Vorbis/MP3/
    // AAC audio) as extension renderers. Version scheme tracks
    // Media3: 1.8.0-0.9.0 pairs with media3 1.8.0. libVLC was
    // rejected: its AAR is ~88 MB vs NextLib ~10 MB (all ABIs).
    // V1.5.7: AC3/EAC3/DTS/TrueHD are FORCED to FFmpeg in
    // media/FilesRenderersFactory (platform claims them, then
    // fails); no new dependency, no APK size change from this.
    implementation("org.videolan.android:libvlc-all:3.6.5")
    implementation("com.frostwire:jlibtorrent-android:2.1.3.5") // V1.5.27 torrent/magnet, arm64 slice via abiFilters, own R8 rules // V1.5.20 LibVLC engine, arm64 slice only via abiFilters

    // V1.0.4 payload.bin extraction: pure-Java XZ + bzip2 decoders
    // (REPLACE_XZ / REPLACE_BZ operations). Both are plain Java with
    // no reflection; R8 shrinks commons-compress to the bzip2 path.
    implementation("org.tukaani:xz:1.10")
    // 1.23.0 (V1.4.3): SevenZOutputFile password constructor
    // (AES-256 encrypted 7z creation) landed in 1.23; 1.21 could
    // only read encrypted 7z. 1.23+ drags commons-io/lang3/codec
    // in as compile deps (all Apache-2.0, R8 shrinks them).
    implementation("org.apache.commons:commons-compress:1.23.0")
    // V1.4.3 RAR extraction: junrar is UnRAR-licensed, NOT GPL —
    // free to distribute as a binary, extraction only, may not be
    // used to re-create the RAR compression algorithm. 8.x reads
    // RAR4 + RAR5 (incl. multi-volume .partN.rar); 8.1.2 carries
    // the path-traversal / RarVM fixes. Pulls slf4j-api (MIT).
    implementation("com.github.junrar:junrar:8.1.2")

    // V1.2.0 Network stage: SMB (smbj) + SFTP (sshj), both
    // Apache-2.0 (hierynomus). Amaze (GPL-3.0, behavior reference
    // only) ships the same pair on Android with bcprov-jdk18on;
    // versions pinned so BouncyCastle aligns (1.80). WebDAV is an
    // own client over HttpURLConnection — no extra dependency.
    // R8: both libraries use reflection/ServiceLoader — wholesale
    // keeps + CI mapping gate (see proguard-rules.pro).
    implementation("com.hierynomus:smbj:0.14.0")
    implementation("com.hierynomus:sshj:0.40.0")
    // QR code for the WiFi-share address (Apache-2.0).
    implementation("com.google.zxing:core:3.5.3")

    // V1.3.0 Heavy stage: apksig (AOSP, Apache-2.0) re-signs edited
    // APKs v1+v2; biometric unlocks the vault. DEX/dev-format
    // parsers are own code (dexlib2 evaluated, not needed).
    // R8: apksig reflection keeps + CI mapping gate.
    implementation("com.android.tools.build:apksig:8.7.3")
    implementation("androidx.biometric:biometric:1.1.0")
    // Self-signed cert generation for the APK editor key (also
    // pulled transitively by sshj/smbj; explicit for compile).
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

