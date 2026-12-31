package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** V1.5.45 gates: e2fsdroid + avbtool + vbmeta patch. */
class V1545AvbKitchenTest {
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
    fun versionGates() {
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .first { it.isFile }.readText()
        assertTrue(gradle.contains("versionCode = 71"))
        assertTrue(gradle.contains("versionName = \"1.5.46\""))
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("Files 1.5.46"))
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("e2fsdroid"))
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("avbtool"))
    }

    @Test
    fun addHashFooterSignsAndVerifies() {
        val img = File(tmp.root, "boot.img")
        img.writeBytes(ByteArray(100_000) { (it % 251).toByte() })
        val signed = File(tmp.root, "boot-signed.img")
        val partSize = 1024L * 1024
        val footer = AvbTool.addHashFooter(
            img, signed, "boot", partSize,
            salt = ByteArray(32) { it.toByte() }
        )
        assertEquals(partSize, signed.length())
        assertEquals(100_000L, footer.originalImageSize)
        // Footer is big-endian: original size bytes at 12..20.
        val foot = signed.readBytes().copyOfRange(
            signed.length().toInt() - 64, signed.length().toInt()
        )
        assertEquals("AVBf", String(foot, 0, 4, Charsets.US_ASCII))
        assertEquals(100_000L, AvbTool.beU64(foot, 12))
        val summary = AvbTool.verifyHashFooter(signed)
        assertTrue(summary.contains("partition boot"))
        assertTrue(summary.contains("signature valid"))
        // Idempotent: re-signing truncates old footer first.
        val resigned = File(tmp.root, "boot-resigned.img")
        AvbTool.addHashFooter(
            signed, resigned, "boot", partSize,
            salt = ByteArray(32) { 7 }
        )
        assertEquals(partSize, resigned.length())
        assertTrue(AvbTool.verifyHashFooter(resigned).contains("verified"))
        // Tampered data must fail verification.
        val tampered = File(tmp.root, "boot-tampered.img")
        signed.copyTo(tampered, overwrite = true)
        val bytes = tampered.readBytes()
        bytes[500] = (bytes[500] + 1).toByte()
        tampered.writeBytes(bytes)
        try {
            AvbTool.verifyHashFooter(tampered)
            fail("tampered image must not verify")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("mismatch"))
        }
    }

    @Test
    fun vbmetaPatchAndDisabledImage() {
        // Start from a signed vbmeta blob inside a boot footer,
        // extract it, then patch flags.
        val img = File(tmp.root, "boot.img")
        img.writeBytes(ByteArray(50_000) { 3 })
        val signed = File(tmp.root, "signed.img")
        val footer = AvbTool.addHashFooter(
            img, signed, "boot", 512L * 1024,
            salt = ByteArray(32) { 1 }
        )
        val vbmeta = File(tmp.root, "vbmeta.img")
        val blob = signed.readBytes().copyOfRange(
            footer.vbmetaOffset.toInt(),
            (footer.vbmetaOffset + footer.vbmetaSize).toInt()
        )
        vbmeta.writeBytes(blob)
        assertEquals(0L, AvbTool.vbmetaFlags(vbmeta))
        val patched = File(tmp.root, "vbmeta-patched.img")
        val (before, after) = AvbTool.patchVbmetaFlags(vbmeta, patched)
        assertEquals(0L, before)
        assertEquals(3L, after)
        assertEquals(3L, AvbTool.vbmetaFlags(patched))
        assertEquals(0x03, patched.readBytes()[0x7B].toInt() and 0xFF)
        // vbmetaInfo reads BE flags correctly now.
        val lines = vbmetaInfo(patched)
        assertTrue(lines.any {
            it.key == "Flags" && it.value.contains("3") &&
                it.value.contains("disabled")
        })
        assertTrue(lines.any {
            it.key == "Hash partition" && it.value.contains("boot")
        })
        // Blank disabled vbmeta: flags 3, padded to 4096.
        val disabled = File(tmp.root, "vbmeta_disabled.img")
        AvbTool.makeDisabledVbmeta(disabled)
        assertEquals(4096L, disabled.length())
        assertEquals(3L, AvbTool.vbmetaFlags(disabled))
        assertEquals(
            AvbTool.ALGO_NONE,
            AvbTool.parseHeader(disabled.readBytes()).algorithm
        )
        // Non-vbmeta input is refused, not patched blind.
        try {
            AvbTool.patchVbmetaFlags(img, File(tmp.root, "x.img"))
            fail("patching non-vbmeta must fail")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("AVB0"))
        }
    }

    @Test
    fun realContextsSavedAndMountDetected() {
        val project = File(tmp.root, "vendor-kitchen").apply { mkdirs() }
        val tree = File(project, "tree").apply { mkdirs() }
        File(tree, "etc/selinux").mkdirs()
        File(tree, "etc/selinux/vendor_file_contexts")
            .writeText("/vendor(/.*)? u:object_r:vendor_file:s0\n")
        val source = Kitchen.saveRealFileContexts(project, tree)
        assertEquals("etc/selinux/vendor_file_contexts", source)
        assertTrue(
            File(project, "file_contexts.txt").readText()
                .contains("vendor_file")
        )
        assertEquals(
            "/vendor",
            Kitchen.mountPointOf(File(tmp.root, "vendor.img"), tree)
        )
        assertEquals(
            "/system",
            Kitchen.mountPointOf(File(tmp.root, "system_a.img"), tree)
        )
        // System-as-root tree mounts at /.
        val sarTree = File(tmp.root, "sar/tree").apply { mkdirs() }
        File(sarTree, "system").mkdirs()
        File(sarTree, "system/build.prop").writeText("ro.x=1")
        assertEquals(
            "/",
            Kitchen.mountPointOf(File(tmp.root, "system.img"), sarTree)
        )
        assertEquals("boot", Kitchen.partitionNameOf(File("boot_a.img")))
        assertEquals("init_boot", Kitchen.partitionNameOf(File("init_boot.img")))
    }

    @Test
    fun mountPrefixedConfigTransform() {
        val fs = Kitchen.mountPrefixedConfig(
            listOf("/ 0 0 0755", "/bin/tool 0 2000 0755", "# comment"),
            "/system", isContexts = false
        )
        assertEquals("/system 0 0 0755", fs[0])
        assertEquals("/system/bin/tool 0 2000 0755", fs[1])
        assertEquals("# comment", fs[2])
        // Already-prefixed and root mount pass through.
        val ctx = Kitchen.mountPrefixedConfig(
            listOf("/system/bin(/.*)? u:object_r:system_file:s0"),
            "/system", isContexts = true
        )
        assertEquals("/system/bin(/.*)? u:object_r:system_file:s0", ctx[0])
        val root = Kitchen.mountPrefixedConfig(
            listOf("/bin/tool 0 0 0755"), "/", isContexts = false
        )
        assertEquals("/bin/tool 0 0 0755", root[0])
    }

    @Test
    fun kitchenVbmetaRepackPatchesFlags() {
        val project = File(tmp.root, "vbmeta-kitchen")
        val disabled = File(tmp.root, "vbmeta.img")
        AvbTool.makeDisabledVbmeta(disabled)
        // Unpatch it first so repack has work to do: flags 3 -> 0.
        val bytes = disabled.readBytes()
        bytes[0x7B] = 0
        disabled.writeBytes(bytes)
        Kitchen.unpack(disabled, project)
        val out = File(tmp.root, "vbmeta-repacked.img")
        val summary = Kitchen.repack(project, out)
        assertTrue(summary.contains("0 -> 3"))
        assertEquals(3L, AvbTool.vbmetaFlags(out))
    }

    @Test
    fun e2fsdroidAndAvbWiredEverySurface() {
        assertEquals("libe2fsdroid.so", KitchenNative.TOOLS["e2fsdroid"])
        assertTrue(
            KitchenNative.statusLines().any { it.contains("avbtool") }
        )
        val kitchen = read("heavy/Kitchen.kt")
        assertTrue(kitchen.contains("runChecked(\n                    \"e2fsdroid\"") ||
            kitchen.contains("\"e2fsdroid\""))
        assertTrue(kitchen.contains("\"-S\", contextsFile.absolutePath"))
        assertTrue(kitchen.contains("\"-C\", fsConfigDerived.absolutePath"))
        assertTrue(kitchen.contains("AvbTool.addHashFooter"))
        assertTrue(kitchen.contains("AvbTool.patchVbmetaFlags"))
        assertTrue(kitchen.contains("--file-contexts="))
        assertTrue(kitchen.contains("--fs-config-file="))
        // No surface still claims the old limits.
        val screen = read("ui/heavy/KitchenScreen.kt")
        assertFalse(screen.contains("does not apply SELinux"))
        assertFalse(screen.contains("does not re-sign"))
        assertTrue(screen.contains("test key"))
        assertTrue(screen.contains("flags 3"))
        val heavy = read("ui/heavy/HeavyScreens.kt")
        assertTrue(heavy.contains("not re-signed here"))
    }

    @Test
    fun contextMenuActionsByMagicBytes() {
        fun img(name: String, magic: String): File {
            val f = File(tmp.root, name)
            val bytes = ByteArray(8192)
            magic.toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
            f.writeBytes(bytes)
            return f
        }
        val boot = img("boot.img", "ANDROID!")
        assertEquals(
            listOf(
                KitchenActions.Action.UNPACK,
                KitchenActions.Action.REPACK_SIGN,
                KitchenActions.Action.RAW_TO_SPARSE
            ),
            KitchenActions.actionsFor(boot)
        )
        val vbmeta = img("vbmeta.img", "AVB0")
        assertTrue(
            KitchenActions.actionsFor(vbmeta)
                .contains(KitchenActions.Action.DISABLE_VERIFICATION)
        )
        assertTrue(KitchenActions.describe(vbmeta).contains("flags now 0"))
        // Unknown .img still gets sparse conversion only.
        val unknown = img("mystery.img", "XXXX")
        assertEquals(
            listOf(KitchenActions.Action.RAW_TO_SPARSE),
            KitchenActions.actionsFor(unknown)
        )
        // Non-image gets nothing; flash is never offered.
        val txt = File(tmp.root, "note.txt").apply { writeText("hi") }
        assertTrue(KitchenActions.actionsFor(txt).isEmpty())
        assertFalse(
            KitchenActions.Action.values().any {
                it.label.contains("Flash", ignoreCase = true)
            }
        )
        // Runner acts directly: vbmeta disable via menu action.
        // V1.5.46: output under FilesKitchen/Out/vbmeta/.
        val summary = KitchenActions.run(
            KitchenActions.Action.DISABLE_VERIFICATION,
            vbmeta, tmp.root
        )
        assertTrue(summary.contains("flags 0 -> 3"))
        assertTrue(summary.contains("FilesKitchen/Out/vbmeta/"))
        assertEquals(
            3L,
            AvbTool.vbmetaFlags(
                File(
                    tmp.root,
                    "FilesKitchen/Out/vbmeta/vbmeta-disabled.img"
                )
            )
        )
        // Wiring surfaces: pill, chip sheet, selection Dev.
        val browse = read("ui/browse/BrowseScreen.kt")
        assertTrue(browse.contains("PillItem(\"Kitchen\""))
        assertTrue(browse.contains("ActionChip(\"Kitchen\""))
        assertTrue(browse.contains("selectionKitchenFile"))
        assertTrue(browse.contains("KitchenActionSheet"))
    }
}
