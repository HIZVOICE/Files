package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** V1.5.43/V1.5.44 gates: Dev Kitchen + bundled tools. */
class V1543KitchenTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun read(path: String): String {
        val roots = listOf(
            File("app/src/main/java/com/hizvoice/filemanger"),
            File("src/main/java/com/hizvoice/filemanger")
        )
        val base = roots.firstOrNull { it.isDirectory }
            ?: fail("source root not found").let { roots[0] }
        return File(base, path).readText()
    }

    @Test
    fun devTilesKitchenInFtpOut() {
        val tools = read("ui/tools/ToolsScreen.kt")
        assertTrue(tools.contains("ToolTile(\"Kitchen\""))
        assertTrue(tools.contains("onOpenSystem(\"kitchen\")"))
        assertFalse(tools.contains("ToolTile(\"FTP / WiFi share\""))
        // FTP/WiFi feature code stays reachable via Network.
        val network = read("ui/network/NetworkScreen.kt")
        assertTrue(network.contains("WiFi share"))
        assertTrue(network.contains("FTP share"))
        val app = read("ui/FilesApp.kt")
        assertTrue(app.contains("\"kitchen\" ->"))
        assertTrue(app.contains("KitchenScreen"))
    }

    @Test
    fun versionGates() {
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .first { it.isFile }.readText()
        assertTrue(gradle.contains("versionCode = 72"))
        assertTrue(gradle.contains("versionName = \"1.5.47\""))
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("Files 1.5.47"))
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("ColdWindScholar"))
    }

    @Test
    fun dtboBuildAndParseRoundTrip() {
        val a = File(tmp.root, "a.dtb").apply { writeBytes(ByteArray(1000) { 1 }) }
        val b = File(tmp.root, "b.dtb").apply { writeBytes(ByteArray(500) { 2 }) }
        val dtbo = File(tmp.root, "dtbo.img")
        Kitchen.buildDtbo(listOf(a, b), dtbo)
        assertEquals(ImgKind.DTBO, detectKind(dtbo))
        val (_, parts) = dtboInfo(dtbo)
        assertEquals(2, parts.size)
        assertEquals(1000L, parts[0].size)
        assertEquals(500L, parts[1].size)
    }

    @Test
    fun kitchenUnpackRepackDtbo() {
        val a = File(tmp.root, "x.dtb").apply { writeBytes(ByteArray(777) { 9 }) }
        val dtbo = File(tmp.root, "dtbo.img")
        Kitchen.buildDtbo(listOf(a), dtbo)
        val project = File(tmp.root, "dtbo-kitchen")
        val summary = Kitchen.unpack(dtbo, project)
        assertTrue(summary.contains("DTBO unpacked"))
        assertTrue(File(project, "parts/dtbo_0.dtb").isFile)
        assertEquals("dtbo", Kitchen.readProject(project).kind)
        val out = File(tmp.root, "dtbo-repacked.img")
        Kitchen.repack(project, out)
        assertEquals(ImgKind.DTBO, detectKind(out))
        assertEquals(1, dtboInfo(out).second.size)
    }

    @Test
    fun fsConfigAndContextsGeneratedAndPreserved() {
        val project = File(tmp.root, "system-kitchen").apply { mkdirs() }
        val tree = File(project, "tree").apply { mkdirs() }
        File(tree, "bin").mkdirs()
        File(tree, "bin/tool").writeText("x")
        File(tree, "build.prop").writeText("ro.x=1")
        Kitchen.writeFsConfigAndContexts(project, tree)
        val fs = File(project, "fs_config.txt").readText()
        val ctx = File(project, "file_contexts.txt").readText()
        assertTrue(fs.contains("/bin/tool 0 0 0755"))
        assertTrue(fs.contains("/build.prop 0 0 0644"))
        assertTrue(ctx.contains("u:object_r:system_file:s0"))
        // V1.5.47: hand-fixed entries survive; missing
        // entries for tree files are appended (scan at
        // repack), never silently overwriting hand edits.
        File(project, "fs_config.txt").writeText("custom\n")
        Kitchen.writeFsConfigAndContexts(project, tree)
        val merged = File(project, "fs_config.txt").readText()
        assertTrue(merged.startsWith("custom\n"))
        assertTrue(merged.contains("/bin/tool 0 0 0755"))
    }

    @Test
    fun missingNativeToolFailsByName() {
        KitchenNative.nativeDir = tmp.root.absolutePath
        assertFalse(KitchenNative.available("mkfs.erofs"))
        try {
            KitchenNative.runChecked("mkfs.erofs", listOf("--help"))
            fail("expected honest missing-tool failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("mkfs.erofs is not bundled"))
        } finally {
            KitchenNative.nativeDir = null
        }
    }

    @Test
    fun v1544ThreeBinariesWiredEverySurface() {
        // Tool map carries all three with their lib names.
        assertEquals("libextracterofs.so", KitchenNative.TOOLS["extract.erofs"])
        assertEquals("liblpmake.so", KitchenNative.TOOLS["lpmake"])
        assertEquals("liblpunpack.so", KitchenNative.TOOLS["lpunpack"])
        val kitchen = read("heavy/Kitchen.kt")
        // extract.erofs actually extracts (-x), super unpack
        // runs lpunpack, super repack runs lpmake.
        assertTrue(kitchen.contains("\"-x\""))
        assertTrue(kitchen.contains("KitchenNative.run(\n                        \"lpunpack\"") ||
            kitchen.contains("\"lpunpack\""))
        assertTrue(kitchen.contains("runChecked(\"lpmake\""))
        // No surface still claims these three are not bundled.
        val screen = read("ui/heavy/KitchenScreen.kt")
        assertFalse(screen.contains("extract.erofs bundled; super"))
        assertFalse(screen.contains("lpmake bundled; boot"))
        assertTrue(screen.contains("lpunpack/lpmake"))
    }

    @Test
    fun payloadRepackHonestNotWired() {
        val project = File(tmp.root, "payload-kitchen").apply { mkdirs() }
        File(project, "kitchen.txt").writeText("kind=payload\nsource=payload.bin\n")
        try {
            Kitchen.repack(project, File(tmp.root, "out.img"))
            fail("expected not-wired failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not wired"))
        }
    }
}
