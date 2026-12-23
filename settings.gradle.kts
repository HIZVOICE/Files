pluginManagement {
    repositories {
        google()
        // V1.5.16: Google-hosted Maven Central mirror first —
        // repo.maven.apache.org 429-rate-limited GitHub runners
        // twice during the publish run; mirror serves the same
        // artifacts, mavenCentral stays as fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // V1.5.16: Google-hosted Maven Central mirror first —
        // repo.maven.apache.org 429-rate-limited GitHub runners
        // twice during the publish run; mirror serves the same
        // artifacts, mavenCentral stays as fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
        // V1.5.27 torrent engine (jlibtorrent Android AAR)
        maven { url = uri("https://dl.frostwire.com/maven") }
    }
}
rootProject.name = "Files"
include(":app")
