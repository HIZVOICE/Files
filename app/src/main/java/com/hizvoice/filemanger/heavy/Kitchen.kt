package com.hizvoice.filemanger.heavy

import com.hizvoice.filemanger.rom.PayloadBin
import com.hizvoice.filemanger.rom.PayloadExtractor
import java.io.File

/**
 * V1.5.43 Dev → Kitchen: ROM image unpack / edit / repack,
 * MIO-KITCHEN-inspired workflow (reference: ColdWindScholar's
 * MIO-KITCHEN-SOURCE, credited in About/README) but own
 * implementation on Files' existing parsers (DevFormats).
 *
 * Unpack writes a project folder:
 *   kitchen.txt      manifest (kind, source name, sizes)
 *   parts/           boot/vendor_boot/dtbo/super/payload parts
 *   tree/            ext4/EROFS extracted filesystem tree
 *   fs_config.txt    generated uid/gid/mode per path
 *   file_contexts.txt generated SELinux labels per path
 * Repack reads the same folder back. ext4/EROFS/super repack
 * shells out to arm64 native tools built in CI from upstream
 * sources (scripts/build-kitchen.sh) shipped as lib*.so and
 * exec'd from nativeLibraryDir, same trick as lib7zz.so.
 * A tool that is not bundled fails honestly by name — never a
 * fake success.
 */
object KitchenNative {
    @Volatile var nativeDir: String? = null

    /** tool name -> bundled lib file name */
    val TOOLS = linkedMapOf(
        "mkfs.erofs" to "libmkfserofs.so",
        "extract.erofs" to "libextracterofs.so",
        "mke2fs" to "libmke2fs.so",
        "e2fsck" to "libe2fsck.so",
        "lpmake" to "liblpmake.so",
        "lpunpack" to "liblpunpack.so",
        "magiskboot" to "libmagiskboot.so",
        "dtc" to "libdtc.so",
        "e2fsdroid" to "libe2fsdroid.so"
        // sparse <-> raw is own Kotlin (DevFormats), no binary.
    )

    fun binary(tool: String): File? {
        val lib = TOOLS[tool] ?: return null
        return nativeDir?.let { File(it, lib) }?.takeIf { it.exists() }
    }

    fun available(tool: String): Boolean = binary(tool) != null

    fun statusLines(): List<String> = TOOLS.keys.map { tool ->
        val bin = binary(tool)
        if (bin != null) "$tool — bundled (${bin.length() / 1024} KB)"
        else "$tool — not bundled in this build"
    } + "avbtool — built-in Kotlin (add_hash_footer / " +
        "make_vbmeta_image / vbmeta patch, AOSP test key)"

    data class RunResult(val exitCode: Int, val output: String)

    fun run(
        tool: String,
        args: List<String>,
        workDir: File? = null,
        isCancelled: () -> Boolean = { false },
        onLine: (String) -> Unit = {}
    ): RunResult {
        val bin = binary(tool)
            ?: throw IllegalStateException(
                "$tool is not bundled in this build — repack needs it. " +
                    "Unpack/edit still works; see Kitchen tool list."
            )
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
            .redirectErrorStream(true)
        if (workDir != null) pb.directory(workDir)
        val proc = pb.start()
        val out = StringBuilder()
        val reader = Thread {
            proc.inputStream.bufferedReader().forEachLine { line ->
                synchronized(out) { out.append(line).append('\n') }
                onLine(line)
            }
        }.apply { isDaemon = true; start() }
        while (proc.isAlive) {
            if (isCancelled()) { proc.destroyForcibly(); break }
            Thread.sleep(100)
        }
        val code = proc.waitFor()
        reader.join(2000)
        return RunResult(code, synchronized(out) { out.toString() })
    }

    fun runChecked(
        tool: String,
        args: List<String>,
        workDir: File? = null,
        isCancelled: () -> Boolean = { false },
        onLine: (String) -> Unit = {}
    ): String {
        val r = run(tool, args, workDir, isCancelled, onLine)
        if (isCancelled()) throw IllegalStateException("cancelled")
        if (r.exitCode != 0) throw IllegalStateException(
            "$tool failed (${r.exitCode}): " +
                r.output.lineSequence().filter { it.isNotBlank() }
                    .toList().takeLast(3).joinToString(" | ")
                    .ifBlank { "no output" }
        )
        return r.output
    }
}

object Kitchen {

    data class Project(
        val dir: File,
        val kind: String,
        val sourceName: String,
        val manifest: Map<String, String>
    )

    fun isPayload(file: File): Boolean =
        runCatching { PayloadBin.isPayloadBin(file) }.getOrDefault(false)

    fun isLogo(file: File): Boolean {
        if (!file.name.contains("logo", ignoreCase = true)) return false
        if (file.length() < 16) return false
        val head = readAt(file, 0, 16)
        val magic = String(head, 0, 8, Charsets.US_ASCII)
        // Xiaomi logo.img starts with a small header; several
        // variants exist, so detection is name + not-a-known-kind.
        return magic.contains("LOGO") || detectKind(file) == ImgKind.UNKNOWN
    }

    fun kindOf(file: File): String = when {
        isPayload(file) -> "payload"
        else -> when (detectKind(file)) {
            ImgKind.BOOT -> "boot"
            ImgKind.VENDOR_BOOT -> "vendor_boot"
            ImgKind.DTBO -> "dtbo"
            ImgKind.DTB -> "dtb"
            ImgKind.SUPER -> "super"
            ImgKind.SPARSE -> "sparse"
            ImgKind.EXT4 -> "ext4"
            ImgKind.EROFS -> "erofs"
            ImgKind.VBMETA -> "vbmeta"
            else -> if (isLogo(file)) "logo" else "unknown"
        }
    }

    fun infoLines(file: File): List<InfoLine> {
        val kind = kindOf(file)
        val lines = mutableListOf(
            InfoLine("Kitchen kind", kind),
            InfoLine("File", "${file.name} • ${file.length()} bytes")
        )
        runCatching {
            when (kind) {
                "boot" -> {
                    val i = parseBoot(file)
                    lines += InfoLine("Header", "v${i.headerVersion}, page ${i.pageSize}")
                    lines += InfoLine("Cmdline", i.cmdline.ifBlank { "—" })
                    i.kernelVersion?.let { lines += InfoLine("Kernel", it) }
                    lines += InfoLine("Ramdisk", "${i.ramdiskFormat}, ${i.ramdiskSize} bytes")
                    i.parts.forEach {
                        lines += InfoLine("Part ${it.name}", "${it.size} bytes @${it.offset}")
                    }
                    if (i.avbFooter) lines += InfoLine("AVB footer", "present (carried on repack)")
                }
                "vendor_boot" -> lines += vendorBootInfo(file).first
                "dtbo" -> lines += dtboInfo(file).first
                "dtb" -> lines += dtbInfo(file)
                "super" -> lines += parseSuper(file).lines
                "sparse" -> lines += sparseInfo(file)
                "ext4" -> lines += Ext4Image(file).info()
                "erofs" -> lines += ErofsImage(file).info()
                "vbmeta" -> lines += vbmetaInfo(file)
                "payload" -> {
                    val info = PayloadBin.parse(file)
                    if (info != null) {
                        lines += InfoLine("Partitions", info.partitions.size.toString())
                        info.partitions.forEach {
                            lines += InfoLine(
                                "Partition ${it.name}",
                                "${it.sizeBytes} bytes" +
                                    if (it.isExtractable) "" else " (delta ops: ${it.unsupportedOps.joinToString()})"
                            )
                        }
                    }
                }
                "logo" -> lines += InfoLine(
                    "Note",
                    "Xiaomi logo variants differ; unpack keeps the raw image, repack writes it back unchanged unless replaced"
                )
                else -> lines += InfoLine(
                    "Note",
                    "Unknown image — Kitchen cannot unpack this yet"
                )
            }
        }.onFailure {
            lines += InfoLine("Parse note", it.message ?: it.javaClass.simpleName)
        }
        return lines
    }

    private fun writeManifest(
        dir: File, kind: String, source: File,
        extra: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.appendLine("# Files Kitchen project — edit parts/tree, then Repack")
        sb.appendLine("kind=$kind")
        sb.appendLine("source=${source.name}")
        sb.appendLine("source_size=${source.length()}")
        extra.forEach { (k, v) -> sb.appendLine("$k=$v") }
        File(dir, "kitchen.txt").writeText(sb.toString())
    }

    fun readProject(dir: File): Project {
        val manifestFile = File(dir, "kitchen.txt")
        require(manifestFile.isFile) {
            "not a Kitchen project (kitchen.txt missing in ${dir.name})"
        }
        val map = linkedMapOf<String, String>()
        manifestFile.readLines().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val eq = t.indexOf('=')
            if (eq > 0) map[t.substring(0, eq).trim()] =
                t.substring(eq + 1).trim()
        }
        return Project(
            dir = dir,
            kind = map["kind"] ?: "unknown",
            sourceName = map["source"] ?: dir.name,
            manifest = map
        )
    }

    /**
     * Unpack [src] into project folder [destDir].
     * Returns a human summary. Progress via [onProgress].
     */
    fun unpack(
        src: File,
        destDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String {
        val kind = kindOf(src)
        require(kind != "unknown") {
            "Kitchen does not know this image yet (${src.name})"
        }
        destDir.mkdirs()
        val partsDir = File(destDir, "parts").apply { mkdirs() }
        fun checkCancel() {
            if (isCancelled()) throw IllegalStateException("cancelled")
        }
        val summary = when (kind) {
            "boot" -> {
                val info = parseBoot(src)
                // Keep the original as the repack header source.
                src.copyTo(File(partsDir, "original.img"), overwrite = true)
                info.parts.forEach { part ->
                    checkCancel()
                    onProgress("Unpacking ${part.name}", part.size, src.length())
                    copyRange(src, part.offset, part.size, File(partsDir, part.name + ".img"))
                }
                writeManifest(destDir, kind, src, mapOf(
                    "header_version" to info.headerVersion.toString(),
                    "page_size" to info.pageSize.toString(),
                    "cmdline" to info.cmdline.replace("\n", " "),
                    "avb_footer" to info.avbFooter.toString(),
                    "partition_size" to src.length().toString(),
                    "partition_name" to partitionNameOf(src)
                ))
                "Boot unpacked: ${info.parts.joinToString { it.name }}. " +
                    "Edit parts/kernel.img or parts/ramdisk.img, then Repack."
            }
            "vendor_boot" -> {
                val (_, parts) = vendorBootInfo(src)
                src.copyTo(File(partsDir, "original.img"), overwrite = true)
                parts.forEach { part ->
                    checkCancel()
                    onProgress("Unpacking ${part.name}", part.size, src.length())
                    copyRange(src, part.offset, part.size, File(partsDir, part.name + ".img"))
                }
                writeManifest(destDir, kind, src)
                "vendor_boot unpacked: ${parts.joinToString { it.name }}. " +
                    "Repack rebuilds header sizes from parts/."
            }
            "dtbo" -> {
                val (_, parts) = dtboInfo(src)
                parts.forEachIndexed { i, part ->
                    checkCancel()
                    copyRange(src, part.offset, part.size, File(partsDir, "dtbo_$i.dtb"))
                }
                writeManifest(destDir, kind, src, mapOf(
                    "entries" to parts.size.toString()
                ))
                "DTBO unpacked: ${parts.size} entries as dtbo_N.dtb. " +
                    "Replace/add/remove entries, then Repack."
            }
            "dtb" -> {
                src.copyTo(File(partsDir, "dtb.dtb"), overwrite = true)
                writeManifest(destDir, kind, src)
                "DTB copied to parts/dtb.dtb. Use dtc (if bundled) via Terminal to decompile."
            }
            "super" -> {
                val info = parseSuper(src)
                // Bundled lpunpack (AOSP) is the primary super
                // extractor; own parser is the fallback and
                // still supplies group metadata for repack.
                var viaLpunpack = false
                if (KitchenNative.available("lpunpack")) {
                    val r = KitchenNative.run(
                        "lpunpack",
                        listOf(src.absolutePath, partsDir.absolutePath),
                        isCancelled = isCancelled
                    ) { line -> onProgress(line.take(60), 0, src.length()) }
                    viaLpunpack = r.exitCode == 0 &&
                        (partsDir.listFiles()?.any {
                            it.isFile && it.extension == "img" && it.length() > 0
                        } == true)
                    if (!viaLpunpack) {
                        partsDir.listFiles()?.forEach { it.delete() }
                    }
                }
                if (!viaLpunpack) {
                    info.partitions.forEach { part ->
                        checkCancel()
                        onProgress("Extracting ${part.name}", part.sizeBytes, src.length())
                        extractSuperPartition(src, part, File(partsDir, part.name + ".img"))
                    }
                }
                writeManifest(destDir, kind, src, mapOf(
                    "partitions" to info.partitions.joinToString(",") { it.name },
                    "groups" to info.partitions.map { it.group }.distinct().joinToString(",")
                ))
                "Super unpacked: ${info.partitions.joinToString { it.name }}. " +
                    "Repack uses bundled lpmake."
            }
            "sparse" -> {
                onProgress("Expanding sparse", 0, src.length())
                sparseToRaw(src, File(partsDir, "raw.img"))
                writeManifest(destDir, kind, src)
                "Sparse expanded to parts/raw.img. Repack re-sparsifies it."
            }
            "ext4", "erofs" -> {
                val tree = File(destDir, "tree").apply { mkdirs() }
                val count = extractTree(src, kind, tree, isCancelled, onProgress)
                // Real SELinux contexts from the image beat
                // generated guesses: plat/vendor file_contexts
                // saved as the project file_contexts.txt.
                val contextsSource = saveRealFileContexts(destDir, tree)
                writeFsConfigAndContexts(destDir, tree)
                writeManifest(destDir, kind, src, mapOf(
                    "files" to count.toString(),
                    "mount_point" to mountPointOf(src, tree),
                    "contexts_source" to (contextsSource ?: "generated")
                ))
                "$kind tree extracted: $count files into tree/, " +
                    "fs_config.txt generated, file_contexts.txt " +
                    (if (contextsSource != null)
                        "saved from $contextsSource in the image. "
                    else "generated. ") +
                    "Edit tree/, fix the two txt files if needed, then Repack."
            }
            "payload" -> {
                val info = PayloadBin.parse(src)
                    ?: throw IllegalStateException("payload.bin manifest not readable")
                var done = 0
                val skipped = mutableListOf<String>()
                info.partitions.forEach { part ->
                    checkCancel()
                    if (!part.isExtractable) {
                        skipped += part.name
                        return@forEach
                    }
                    onProgress("Extracting ${part.name}", part.sizeBytes, info.totalPartitionBytes)
                    PayloadExtractor.extract(
                        src, info, part, File(partsDir, part.name + ".img"),
                        isCancelled = isCancelled
                    )
                    done++
                }
                writeManifest(destDir, kind, src, mapOf(
                    "partitions" to info.partitions.joinToString(",") { it.name }
                ))
                "payload.bin unpacked: $done partitions" +
                    if (skipped.isEmpty()) "."
                    else ", skipped delta partitions: ${skipped.joinToString()}."
            }
            "vbmeta" -> {
                src.copyTo(File(partsDir, "vbmeta.img"), overwrite = true)
                val flags = runCatching { AvbTool.vbmetaFlags(src) }
                    .getOrDefault(-1)
                writeManifest(destDir, kind, src, mapOf(
                    "flags" to flags.toString()
                ))
                "vbmeta copied to parts/ (flags $flags). Repack patches " +
                    "flags to 3 (hashtree + verification disabled, " +
                    "byte 0x7B). Descriptor editing is not wired."
            }
            "logo" -> {
                src.copyTo(File(partsDir, "logo.img"), overwrite = true)
                writeManifest(destDir, kind, src)
                "Logo image kept raw in parts/logo.img. Replace it with a same-format logo, then Repack."
            }
            else -> throw IllegalStateException("Kitchen cannot unpack kind=$kind yet")
        }
        onProgress("Done", src.length(), src.length())
        return summary
    }

    /** Partition name guess: boot.img -> boot, boot_a.img -> boot. */
    fun partitionNameOf(src: File): String {
        val base = src.nameWithoutExtension.lowercase()
        return base.removeSuffix("_a").removeSuffix("_b")
            .ifBlank { "boot" }
    }

    /**
     * Mount point for ext4/EROFS repack contexts: from the
     * image name (system/vendor/product/odm/...), or "/"
     * for system-as-root trees containing system/.
     */
    fun mountPointOf(src: File, tree: File): String {
        if (File(tree, "system").isDirectory &&
            File(tree, "system/build.prop").isFile
        ) return "/"
        val base = src.nameWithoutExtension.lowercase()
            .removeSuffix("_a").removeSuffix("_b")
        return when (base) {
            "system", "vendor", "product", "odm", "system_ext",
            "vendor_dlkm", "odm_dlkm", "system_dlkm" -> "/$base"
            else -> "/system"
        }
    }

    /**
     * Copy real plat/vendor file_contexts out of an extracted
     * tree into the project as file_contexts.txt. Returns the
     * source path inside the tree, or null if none found.
     * Existing project file_contexts.txt is never overwritten.
     */
    fun saveRealFileContexts(projectDir: File, tree: File): String? {
        val dest = File(projectDir, "file_contexts.txt")
        if (dest.isFile) return "existing file_contexts.txt"
        val candidates = listOf(
            "etc/selinux/plat_file_contexts",
            "etc/selinux/vendor_file_contexts",
            "system/etc/selinux/plat_file_contexts",
            "system/etc/selinux/vendor_file_contexts",
            "etc/selinux/plat_file_contexts.cil",
            "etc/selinux/vendor_file_contexts.cil"
        )
        for (rel in candidates) {
            val f = File(tree, rel)
            if (f.isFile && f.length() > 0) {
                f.copyTo(dest, overwrite = false)
                return rel
            }
        }
        return null
    }

    /**
     * Derive mount-prefixed fs_config / file_contexts for
     * e2fsdroid + mkfs.erofs: their lookups use full paths
     * including the mount point (/system/bin/...), while
     * Kitchen's generated files are tree-relative (/bin/...).
     * Real plat/vendor contexts already carry full paths and
     * are passed unchanged ([prefixContexts] false).
     */
    fun mountPrefixedConfig(
        lines: List<String>, mountPoint: String, isContexts: Boolean
    ): List<String> {
        if (mountPoint == "/") return lines
        return lines.map { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@map line
            val sp = t.indexOfFirst { it.isWhitespace() }
            if (sp < 0) return@map line
            val path = t.substring(0, sp)
            val rest = t.substring(sp)
            when {
                path == mountPoint || path.startsWith("$mountPoint/") -> line
                path == "/" -> mountPoint + rest
                path.startsWith("/") -> mountPoint + path + rest
                else -> "$mountPoint/$path$rest"
            }
        }
    }

    private fun extractTree(
        src: File, kind: String, tree: File,
        isCancelled: () -> Boolean,
        onProgress: (String, Long, Long) -> Unit
    ): Int {
        var count = 0
        // Native extract.erofs preserves modes/xattrs better when
        // bundled; fall back to the Kotlin parser otherwise.
        if (kind == "erofs" && KitchenNative.available("extract.erofs")) {
            val r = KitchenNative.run(
                "extract.erofs",
                listOf("-i", src.absolutePath, "-o", tree.absolutePath, "-x", "-f", "-s"),
                isCancelled = isCancelled
            ) { line -> onProgress(line.take(60), 0, 0) }
            if (r.exitCode == 0) {
                return tree.walkTopDown().count { it.isFile }
            }
            // fall through to parser on failure
        }
        fun walkExt4(img: Ext4Image, inode: Long, dir: File) {
            img.listDir(inode).forEach { entry ->
                if (isCancelled()) throw IllegalStateException("cancelled")
                val dest = File(dir, entry.name)
                if (entry.isDir) {
                    dest.mkdirs()
                    walkExt4(img, entry.inode, dest)
                } else {
                    onProgress("Extracting ${entry.name}", entry.size, src.length())
                    img.extract(entry.inode, dest)
                    count++
                }
            }
        }
        fun walkErofs(img: ErofsImage, nid: Long, dir: File) {
            img.listDir(nid).forEach { entry ->
                if (isCancelled()) throw IllegalStateException("cancelled")
                val dest = File(dir, entry.name)
                if (entry.isDir) {
                    dest.mkdirs()
                    walkErofs(img, entry.inode, dest)
                } else {
                    onProgress("Extracting ${entry.name}", entry.size, src.length())
                    img.extract(entry.inode, dest)
                    count++
                }
            }
        }
        when (kind) {
            "ext4" -> {
                val tree = File(projectDir, "tree")
                require(tree.isDirectory) { "tree/ missing — re-unpack first" }
                writeFsConfigAndContexts(projectDir, tree)
                val treeBytes = tree.walkTopDown().filter { it.isFile }
                    .sumOf { it.length() }
                val origSize = project.manifest["source_size"]
                    ?.toLongOrNull() ?: 0
                val sizeBytes = maxOf(
                    alignUp((treeBytes * 13 / 10).coerceAtLeast(16L shl 20), 4096),
                    if (origSize > 0) alignUp(origSize, 4096) else 0
                )
                val blocks = sizeBytes / 4096
                val label = project.sourceName.substringBefore('.')
                    .take(16).ifBlank { "system" }
                val mount = project.manifest["mount_point"]
                    ?.ifBlank { null } ?: "/system"
                val realContexts =
                    (project.manifest["contexts_source"] ?: "generated") !=
                        "generated"
                // e2fsdroid lookups use full mount-prefixed
                // paths; derive prefixed copies. Real plat/
                // vendor contexts already carry full paths.
                val fsConfigDerived = File(projectDir, "fs_config.e2fsdroid.txt")
                fsConfigDerived.writeText(
                    mountPrefixedConfig(
                        File(projectDir, "fs_config.txt").readLines(),
                        mount, isContexts = false
                    ).joinToString("\n") + "\n"
                )
                val contextsFile = if (realContexts) {
                    File(projectDir, "file_contexts.txt")
                } else {
                    File(projectDir, "file_contexts.e2fsdroid.txt").also {
                        it.writeText(
                            mountPrefixedConfig(
                                File(projectDir, "file_contexts.txt").readLines(),
                                mount, isContexts = true
                            ).joinToString("\n") + "\n"
                        )
                    }
                }
                onProgress("Repacking ext4 (mke2fs)", 0, sizeBytes)
                dest.delete()
                // 1) mke2fs formats an empty ext4 of exact size.
                KitchenNative.runChecked(
                    "mke2fs",
                    listOf(
                        "-t", "ext4", "-b", "4096",
                        "-L", label,
                        "-O", "^metadata_csum,^64bit",
                        "-F", dest.absolutePath, blocks.toString()
                    ),
                    isCancelled = isCancelled
                ) { onProgress(it.take(60), 0, sizeBytes) }
                checkCancel()
                // 2) e2fsdroid populates it, applying
                // fs_config permissions + SELinux contexts.
                onProgress("Populating ext4 (e2fsdroid)", 0, sizeBytes)
                KitchenNative.runChecked(
                    "e2fsdroid",
                    listOf(
                        "-e", "-T", "0",
                        "-S", contextsFile.absolutePath,
                        "-C", fsConfigDerived.absolutePath,
                        "-f", tree.absolutePath,
                        "-a", mount,
                        dest.absolutePath
                    ),
                    isCancelled = isCancelled
                ) { onProgress(it.take(60), 0, sizeBytes) }
                "ext4 repacked with mke2fs + e2fsdroid (${dest.length()} bytes, " +
                    "label $label, mount $mount). SELinux contexts from " +
                    (if (realContexts) "the image's own file_contexts"
                    else "generated file_contexts.txt") +
                    " and fs_config permissions applied by e2fsdroid."
            }
            "erofs" -> {
                val img = ErofsImage(src)
                // root nid is private; listDir() default is root,
                // so seed the walk from the default listing.
                img.listDir().forEach { entry ->
                    if (isCancelled()) throw IllegalStateException("cancelled")
                    val dest = File(tree, entry.name)
                    if (entry.isDir) {
                        dest.mkdirs()
                        walkErofs(img, entry.inode, dest)
                    } else {
                        img.extract(entry.inode, dest)
                        count++
                    }
                }
            }
        }
        return count
    }

    /**
     * Generate fs_config.txt + file_contexts.txt for a tree.
     * Existing files are preserved (never overwritten) so a
     * hand-fixed config survives re-unpack; delete to regenerate.
     * Modes: dirs 0755, bin/xbin executables 0755, files 0644.
     * Contexts: Android system/vendor/product style defaults by
     * top folder name, system_file fallback. This is a starting
     * point like MIO's auto-fix, not a proof of correct labels.
     */
    fun writeFsConfigAndContexts(projectDir: File, tree: File) {
        val fsConfig = File(projectDir, "fs_config.txt")
        val contexts = File(projectDir, "file_contexts.txt")
        if (fsConfig.isFile && contexts.isFile) return
        val top = projectDir.name.lowercase()
        val baseContext = when {
            top.contains("vendor") -> "u:object_r:vendor_file:s0"
            top.contains("product") -> "u:object_r:product_file:s0"
            top.contains("odm") -> "u:object_r:vendor_file:s0"
            top.contains("system_ext") -> "u:object_r:system_file:s0"
            else -> "u:object_r:system_file:s0"
        }
        val fsLines = mutableListOf<String>()
        val ctxLines = mutableListOf<String>()
        fun rel(f: File): String =
            f.relativeTo(tree).path.replace(File.separatorChar, '/')
        fsLines += "/ 0 0 0755"
        ctxLines += "/ $baseContext"
        tree.walkTopDown().sortedBy { it.path }.forEach { f ->
            if (f == tree) return@forEach
            val r = rel(f)
            val mode = when {
                f.isDirectory -> "0755"
                r.contains("/bin/") || r.startsWith("bin/") ||
                    r.contains("/xbin/") || r.endsWith(".sh") -> "0755"
                else -> "0644"
            }
            fsLines += "/$r 0 0 $mode"
            val ctx = when {
                r.startsWith("bin/") || r.contains("/bin/") ->
                    "u:object_r:system_file:s0"
                r.startsWith("lib") && r.endsWith(".so") ->
                    "u:object_r:system_lib_file:s0"
                r.startsWith("etc/") -> "u:object_r:system_file:s0"
                r.startsWith("app/") || r.startsWith("priv-app/") ->
                    "u:object_r:system_file:s0"
                else -> baseContext
            }
            ctxLines += "/${Regex.escape(r)} $ctx"
        }
        if (!fsConfig.isFile) fsConfig.writeText(fsLines.joinToString("\n") + "\n")
        if (!contexts.isFile) contexts.writeText(ctxLines.joinToString("\n") + "\n")
    }

    /** Repack a Kitchen project folder into [dest]. */
    fun repack(
        projectDir: File,
        dest: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String {
        val project = readProject(projectDir)
        val partsDir = File(projectDir, "parts")
        dest.parentFile?.mkdirs()
        fun checkCancel() {
            if (isCancelled()) throw IllegalStateException("cancelled")
        }
        val summary = when (project.kind) {
            "boot" -> {
                val original = File(partsDir, "original.img")
                require(original.isFile) { "parts/original.img missing — re-unpack first" }
                val kernel = File(partsDir, "kernel.img").takeIf { it.isFile }
                val ramdisk = File(partsDir, "ramdisk.img").takeIf { it.isFile }
                onProgress("Repacking boot", 0, original.length())
                val tmp = File(projectDir, "boot-unsigned.img")
                val (before, _) = repackBoot(original, tmp, kernel, ramdisk)
                checkCancel()
                // avbtool add_hash_footer, SHA256_RSA2048 with
                // the AOSP test key, at the original partition
                // size when the original carried a footer.
                val partName = project.manifest["partition_name"]
                    ?.ifBlank { null } ?: partitionNameOf(original)
                val origPartSize = project.manifest["partition_size"]
                    ?.toLongOrNull() ?: original.length()
                val hadFooter = project.manifest["avb_footer"] == "true" ||
                    AvbTool.parseFooter(original) != null
                val minSize = alignUp(
                    tmp.length() + AvbTool.MAX_VBMETA_SIZE +
                        AvbTool.MAX_FOOTER_SIZE, AvbTool.BLOCK
                )
                val partSize = if (hadFooter) {
                    alignUp(maxOf(origPartSize, minSize), AvbTool.BLOCK)
                } else minSize
                onProgress("Signing boot (avbtool add_hash_footer)", 0, partSize)
                val footer = AvbTool.addHashFooter(
                    tmp, dest, partName, partSize
                )
                tmp.delete()
                val after = sha256Hex(dest)
                val verify = AvbTool.verifyHashFooter(dest)
                "Boot repacked + AVB re-signed (${dest.length()} bytes, " +
                    "partition $partName, original data " +
                    "${footer.originalImageSize} bytes). " +
                    "SHA-256 before ${before.take(12)}… after ${after.take(12)}…. " +
                    "$verify. " +
                    "WARNING: signed with the AOSP test key — this only " +
                    "boots with vbmeta verification disabled (flags 3) " +
                    "or an unlocked bootloader. It is not an OEM signature."
            }
            "vendor_boot" -> {
                repackVendorBoot(projectDir, dest)
                "vendor_boot repacked (${dest.length()} bytes) from parts/."
            }
            "dtbo" -> {
                val entries = partsDir.listFiles()
                    ?.filter { it.name.matches(Regex("dtbo_\\d+\\.dtb")) }
                    ?.sortedBy {
                        it.name.removePrefix("dtbo_").removeSuffix(".dtb")
                            .toIntOrNull() ?: 0
                    } ?: emptyList()
                require(entries.isNotEmpty()) { "no dtbo_N.dtb entries in parts/" }
                buildDtbo(entries, dest)
                "DTBO repacked: ${entries.size} entries, ${dest.length()} bytes."
            }
            "dtb" -> {
                val dtb = File(partsDir, "dtb.dtb")
                require(dtb.isFile) { "parts/dtb.dtb missing" }
                dtb.copyTo(dest, overwrite = true)
                "DTB written back (${dest.length()} bytes)."
            }
            "sparse" -> {
                val raw = File(partsDir, "raw.img")
                require(raw.isFile) { "parts/raw.img missing" }
                onProgress("Sparsifying", 0, raw.length())
                rawToSparse(raw, dest)
                "Sparse image repacked (${dest.length()} bytes from ${raw.length()} raw)."
            }
            "super" -> {
                val imgs = partsDir.listFiles()
                    ?.filter { it.extension == "img" }
                    ?.sortedBy { it.name } ?: emptyList()
                require(imgs.isNotEmpty()) { "no partition .img files in parts/" }
                val group = project.manifest["groups"]
                    ?.split(",")?.firstOrNull()?.ifBlank { null }
                    ?: "group_a"
                val total = imgs.sumOf { alignUp(it.length(), 1048576) }
                val args = mutableListOf(
                    "--metadata-size", "65536",
                    "--metadata-slots", "2",
                    "--device", "super:$total",
                    "--group", "$group:$total"
                )
                imgs.forEach { img ->
                    val name = img.nameWithoutExtension
                    args += listOf(
                        "--partition", "$name:readonly:${img.length()}:$group",
                        "--image", "$name=${img.absolutePath}"
                    )
                }
                args += listOf("--output", dest.absolutePath)
                onProgress("Repacking super (lpmake)", 0, total)
                KitchenNative.runChecked("lpmake", args, isCancelled = isCancelled) {
                    onProgress(it.take(60), 0, total)
                }
                "Super repacked with lpmake: ${imgs.joinToString { it.nameWithoutExtension }}, ${dest.length()} bytes."
            }
            "ext4" -> {
                val tree = File(projectDir, "tree")
                require(tree.isDirectory) { "tree/ missing — re-unpack first" }
                writeFsConfigAndContexts(projectDir, tree)
                val treeBytes = tree.walkTopDown().filter { it.isFile }
                    .sumOf { it.length() }
                val origSize = project.manifest["source_size"]
                    ?.toLongOrNull() ?: 0
                val sizeBytes = maxOf(
                    alignUp((treeBytes * 13 / 10).coerceAtLeast(16L shl 20), 4096),
                    if (origSize > 0) alignUp(origSize, 4096) else 0
                )
                val blocks = sizeBytes / 4096
                val label = project.sourceName.substringBefore('.')
                    .take(16).ifBlank { "system" }
                onProgress("Repacking ext4 (mke2fs)", 0, sizeBytes)
                // mke2fs -d populates from the tree. fs_config /
                // file_contexts are kept beside the project for
                // reference; plain mke2fs cannot apply SELinux
                // contexts (that needs AOSP make_ext4fs) — honest
                // limit, stated in the result.
                KitchenNative.runChecked(
                    "mke2fs",
                    listOf(
                        "-t", "ext4", "-b", "4096",
                        "-d", tree.absolutePath,
                        "-L", label,
                        "-O", "^metadata_csum,^64bit",
                        "-F", dest.absolutePath, blocks.toString()
                    ),
                    isCancelled = isCancelled
                ) { onProgress(it.take(60), 0, sizeBytes) }
                checkCancel()
                "ext4 repacked with mke2fs (${dest.length()} bytes, label $label). " +
                    "Note: SELinux contexts from file_contexts.txt are NOT applied by mke2fs — " +
                    "flashing a system partition built this way may need context fixing."
            }
            "erofs" -> {
                val tree = File(projectDir, "tree")
                require(tree.isDirectory) { "tree/ missing — re-unpack first" }
                writeFsConfigAndContexts(projectDir, tree)
                val mount = project.manifest["mount_point"]
                    ?.ifBlank { null } ?: "/"
                val realContexts =
                    (project.manifest["contexts_source"] ?: "generated") !=
                        "generated"
                // Real contexts carry full paths: mount point
                // must match and fs_config needs the prefix.
                // Generated contexts are tree-relative: keep
                // mount-point=/ so they match as written.
                val useMount = if (realContexts) mount else "/"
                val fsConfigFile = if (realContexts && mount != "/") {
                    File(projectDir, "fs_config.erofs.txt").also {
                        it.writeText(
                            mountPrefixedConfig(
                                File(projectDir, "fs_config.txt").readLines(),
                                mount, isContexts = false
                            ).joinToString("\n") + "\n"
                        )
                    }
                } else File(projectDir, "fs_config.txt")
                val args = mutableListOf(
                    "-zlz4hc,9",
                    "--mount-point=$useMount",
                    "--fs-config-file=${fsConfigFile.absolutePath}",
                    "--file-contexts=${File(projectDir, "file_contexts.txt").absolutePath}",
                    dest.absolutePath,
                    tree.absolutePath
                )
                onProgress("Repacking EROFS (mkfs.erofs)", 0, 0)
                KitchenNative.runChecked(
                    "mkfs.erofs", args, isCancelled = isCancelled
                ) { onProgress(it.take(60), 0, 0) }
                "EROFS repacked with mkfs.erofs (${dest.length()} bytes, " +
                    "mount-point $useMount), fs_config + file_contexts applied."
            }
            "payload" -> throw IllegalStateException(
                "payload.bin repack is not wired yet — unpack/edit the partition images, " +
                    "then flash them directly or build an OTA on PC."
            )
            "vbmeta" -> {
                val img = File(partsDir, "vbmeta.img")
                require(img.isFile) { "parts/vbmeta.img missing" }
                onProgress("Patching vbmeta flags", 0, img.length())
                val (beforeFlags, afterFlags) =
                    AvbTool.patchVbmetaFlags(img, dest)
                "vbmeta flags patched $beforeFlags -> $afterFlags " +
                    "(hashtree + verification disabled, byte 0x7B = 0x03; " +
                    "${dest.length()} bytes). The old signature no longer " +
                    "matches — that is expected, verification is off, " +
                    "not forged. Descriptor editing is not wired."
            }
            "logo" -> {
                val img = File(partsDir, "logo.img")
                require(img.isFile) { "parts/logo.img missing" }
                img.copyTo(dest, overwrite = true)
                "Logo written back (${dest.length()} bytes)."
            }
            else -> throw IllegalStateException(
                "Kitchen cannot repack kind=${project.kind} yet"
            )
        }
        onProgress("Done", dest.length(), dest.length())
        return summary
    }

    private fun repackVendorBoot(projectDir: File, dest: File) {
        val partsDir = File(projectDir, "parts")
        val original = File(partsDir, "original.img")
        require(original.isFile) { "parts/original.img missing — re-unpack first" }
        val head = readAt(original, 0, 8192)
        val le = Le(head)
        require(String(head, 0, 8, Charsets.US_ASCII) == "VNDRBOOT") {
            "original is not vendor_boot"
        }
        val version = le.u32(8)
        val pageSize = le.u32(12).takeIf { it > 0 } ?: 4096
        val headerSize = le.u32(2100)
        val ramdisk = File(partsDir, "vendor_ramdisk.img")
        val dtb = File(partsDir, "dtb.img")
        val bootconfig = File(partsDir, "bootconfig.img")
        val header = head.copyOf(maxOf(headerSize, pageSize).toInt())
        putU32(header, 24, if (ramdisk.isFile) ramdisk.length() else 0)
        putU32(header, 2104, if (dtb.isFile) dtb.length() else 0)
        if (version >= 4) {
            // Fragment table offsets/sizes may be stale after
            // editing fragments — keep table bytes from original
            // only when ramdisk size is unchanged.
            val origRamdiskSize = le.u32(24)
            require(!ramdisk.isFile || ramdisk.length() == origRamdiskSize) {
                "vendor_boot v4 fragment table would go stale if vendor_ramdisk size changes — " +
                    "edit fragments in place keeping size, or repack on PC"
            }
            putU32(header, 2128, if (bootconfig.isFile) bootconfig.length() else 0)
        }
        dest.outputStream().buffered().use { out ->
            out.write(header, 0, alignUp(headerSize.coerceAtLeast(pageSize), pageSize).toInt())
            fun writePadded(f: File) {
                if (!f.isFile) return
                f.inputStream().use { it.copyTo(out) }
                val pad = alignUp(f.length(), pageSize) - f.length()
                if (pad > 0) out.write(ByteArray(pad.toInt()))
            }
            writePadded(ramdisk)
            writePadded(dtb)
            if (version >= 4) {
                // Copy ramdisk table from original.
                val (_, parts) = vendorBootInfo(original)
                val dtbPart = parts.firstOrNull { it.name == "dtb" }
                val tableSize = le.u32(2116)
                if (tableSize > 0 && dtbPart != null) {
                    val tableOff = dtbPart.offset + alignUp(dtbPart.size, pageSize)
                    val table = readAt(original, tableOff, tableSize.toInt())
                    out.write(table)
                    val pad = alignUp(tableSize, pageSize) - tableSize
                    if (pad > 0) out.write(ByteArray(pad.toInt()))
                }
                writePadded(bootconfig)
            }
        }
    }

    /** Build a dtbo image (AOSP mkdtboimg layout, big-endian). */
    fun buildDtbo(entries: List<File>, dest: File, pageSize: Long = 4096) {
        val headerSize = 32L
        val entrySize = 32L
        val entriesOff = headerSize
        var dataOff = alignUp(entriesOff + entrySize * entries.size, pageSize)
        val offsets = entries.map { f ->
            val off = dataOff
            dataOff += alignUp(f.length(), pageSize)
            off
        }
        val total = dataOff
        fun be32(b: ByteArray, o: Int, v: Long) {
            b[o] = ((v shr 24) and 0xFF).toByte()
            b[o + 1] = ((v shr 16) and 0xFF).toByte()
            b[o + 2] = ((v shr 8) and 0xFF).toByte()
            b[o + 3] = (v and 0xFF).toByte()
        }
        dest.outputStream().buffered().use { out ->
            val header = ByteArray(entriesOff.toInt() + (entrySize * entries.size).toInt())
            be32(header, 0, 0xD7B7AB1E)
            be32(header, 4, total)
            be32(header, 8, headerSize)
            be32(header, 12, entrySize)
            be32(header, 16, entries.size.toLong())
            be32(header, 20, entriesOff)
            be32(header, 24, pageSize)
            be32(header, 28, 0)
            entries.forEachIndexed { i, f ->
                val e = (entriesOff + i * entrySize).toInt()
                be32(header, e, f.length())
                be32(header, e + 4, offsets[i])
                // id/rev/custom left 0
            }
            out.write(header)
            var written = header.size.toLong()
            entries.forEachIndexed { i, f ->
                val pad = offsets[i] - written
                if (pad > 0) out.write(ByteArray(pad.toInt()))
                f.inputStream().use { it.copyTo(out) }
                written = offsets[i] + f.length()
                val tail = alignUp(f.length(), pageSize) - f.length()
                if (tail > 0) {
                    out.write(ByteArray(tail.toInt()))
                    written += tail
                }
            }
        }
    }
}
