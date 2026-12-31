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
        "e2fsdroid" to "libe2fsdroid.so",
        // V1.5.46: .sh flashing runner (static arm64 AOSP
        // fastboot, same pinned lzhiyong zip as e2fsdroid).
        "fastboot" to "libfastboot.so"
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
        KitchenOutputs.identityManifestLines(source)
            .forEach { sb.appendLine(it) }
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
        // V1.5.47 re-unpack into an existing project folder
        // cleans parts/tree first — no ghost files or
        // partitions merge into the new unpack. Hand-edited
        // fs_config/file_contexts are preserved aside with
        // a warning, never silently overwritten or reused.
        val cleanWarning = cleanProjectDir(destDir)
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
                val (partName, nameWarn) =
                    AvbTool.descriptorName(kind, src)
                val resolved = AvbTool.resolvePartitionSize(
                    src, null, info.avbOriginalSize
                        .takeIf { it > 0 } ?: src.length()
                )
                val extra = mutableMapOf(
                    "header_version" to info.headerVersion.toString(),
                    "page_size" to info.pageSize.toString(),
                    "cmdline" to info.cmdline.replace("\n", " "),
                    "avb_footer" to info.avbFooter.toString(),
                    "partition_name" to partName,
                    "partition_size_source" to resolved.source
                )
                // Only a footer-at-end MiB-aligned dump is
                // recorded as a known partition size; an
                // unknown size stays unknown in the manifest
                // (edit partition_size= to confirm it).
                if (resolved.warning == null) {
                    extra["partition_size"] = resolved.size.toString()
                } else {
                    extra["partition_size_unknown"] = "true"
                }
                writeManifest(destDir, kind, src, extra)
                "Boot unpacked: ${info.parts.joinToString { it.name }}. " +
                    "Edit parts/kernel.img or parts/ramdisk.img, then Repack. " +
                    "AVB partition $partName, size: ${resolved.source}." +
                    listOfNotNull(nameWarn, resolved.warning)
                        .joinToString(" ", prefix = " ")
            }
            "vendor_boot" -> {
                val (_, parts) = vendorBootInfo(src)
                src.copyTo(File(partsDir, "original.img"), overwrite = true)
                parts.forEach { part ->
                    checkCancel()
                    onProgress("Unpacking ${part.name}", part.size, src.length())
                    copyRange(src, part.offset, part.size, File(partsDir, part.name + ".img"))
                }
                val vbFooter = AvbTool.parseFooter(src)
                val vbResolved = AvbTool.resolvePartitionSize(
                    src, null,
                    vbFooter?.originalImageSize ?: src.length()
                )
                val vbExtra = mutableMapOf(
                    "avb_footer" to (vbFooter != null).toString(),
                    "partition_name" to "vendor_boot",
                    "partition_size_source" to vbResolved.source
                )
                if (vbResolved.warning == null) {
                    vbExtra["partition_size"] =
                        vbResolved.size.toString()
                } else {
                    vbExtra["partition_size_unknown"] = "true"
                }
                writeManifest(destDir, kind, src, vbExtra)
                "vendor_boot unpacked: ${parts.joinToString { it.name }}. " +
                    "Repack rebuilds header sizes from parts/." +
                    if (vbFooter != null)
                        " AVB footer present; repack re-signs it " +
                            "(partition size: ${vbResolved.source})." +
                            (vbResolved.warning?.let { " $it" } ?: "")
                    else " No AVB footer in original; none added."
            }
            "dtbo" -> {
                val (_, parts) = dtboInfo(src)
                src.copyTo(
                    File(partsDir, "original.img"), overwrite = true
                )
                parts.forEachIndexed { i, part ->
                    checkCancel()
                    copyRange(src, part.offset, part.size, File(partsDir, "dtbo_$i.dtb"))
                }
                val metas = dtboEntryMetas(src)
                val (pageSize, version, _) = dtboHeaderFields(src)
                File(destDir, "dtbo-entries.txt").writeText(
                    metas.mapIndexed { i, m ->
                        "$i id=${m.id} rev=${m.rev} " +
                            "custom=${m.custom.joinToString(",")}"
                    }.joinToString("\n") + "\n"
                )
                val dtboFooter = AvbTool.parseFooter(src)
                val dtboResolved = AvbTool.resolvePartitionSize(
                    src, null,
                    dtboFooter?.originalImageSize ?: src.length()
                )
                val dtboExtra = mutableMapOf(
                    "entries" to parts.size.toString(),
                    "page_size" to pageSize.toString(),
                    "dtbo_version" to version.toString(),
                    "avb_footer" to (dtboFooter != null).toString(),
                    "partition_name" to "dtbo",
                    "partition_size_source" to dtboResolved.source
                )
                if (dtboResolved.warning == null) {
                    dtboExtra["partition_size"] =
                        dtboResolved.size.toString()
                } else {
                    dtboExtra["partition_size_unknown"] = "true"
                }
                writeManifest(destDir, kind, src, dtboExtra)
                "DTBO unpacked: ${parts.size} entries as dtbo_N.dtb " +
                    "(entry id/rev/custom saved in dtbo-entries.txt). " +
                    "Replace/add/remove entries, then Repack." +
                    if (dtboFooter != null)
                        " AVB footer present; repack re-signs it." +
                            (dtboResolved.warning?.let { " $it" } ?: "")
                    else " No AVB footer in original; none added."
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
                val geo = info.geometry
                if (geo != null) {
                    File(destDir, "super-geometry.txt")
                        .writeText(encodeSuperGeometry(geo))
                }
                writeManifest(destDir, kind, src, mapOf(
                    "partitions" to info.partitions.joinToString(",") { it.name },
                    "groups" to info.partitions.map { it.group }.distinct().joinToString(","),
                    "geometry_source" to
                        if (geo != null) "captured" else "unavailable"
                ))
                "Super unpacked: ${info.partitions.joinToString { it.name }}. " +
                    "Repack uses bundled lpmake. " +
                    if (geo != null)
                        "Original geometry captured in " +
                            "super-geometry.txt (device " +
                            geo.devices.joinToString {
                                "${it.name}:${it.size}"
                            } + ", metadata slots " +
                            "${geo.metadataSlots}, groups " +
                            geo.groups.joinToString { it.name } +
                            "); repack preserves it."
                    else
                        "WARNING: original super geometry " +
                            "could not be captured; repack " +
                            "geometry will be invented/unverified."
            }
            "sparse" -> {
                onProgress("Expanding sparse", 0, src.length())
                val sparseResult =
                    sparseToRaw(src, File(partsDir, "raw.img"))
                writeManifest(destDir, kind, src)
                "Sparse expanded to parts/raw.img " +
                    "(${sparseResult.expandedSize} bytes, size " +
                    "verified" +
                    if (sparseResult.crcVerified)
                        ", CRC32 verified). "
                    else ", no CRC32 in image to verify). " +
                    "Repack re-sparsifies it."
            }
            "ext4", "erofs" -> {
                val tree = File(destDir, "tree").apply { mkdirs() }
                val extracted = extractTree(
                    src, kind, tree, isCancelled, onProgress
                )
                val count = extracted.count
                if (extracted.metadataLines.isNotEmpty()) {
                    File(destDir, "tree-metadata.txt").writeText(
                        extracted.metadataLines
                            .joinToString("\n") + "\n"
                    )
                }
                // Real SELinux contexts from the image beat
                // generated guesses: plat/vendor file_contexts
                // saved as the project file_contexts.txt.
                val contextsSource = saveRealFileContexts(destDir, tree)
                writeFsConfigAndContexts(destDir, tree)
                val fsSource = if (
                    extracted.metadataLines.isNotEmpty()
                ) "image-metadata" else "generated"
                writeManifest(destDir, kind, src, mapOf(
                    "files" to count.toString(),
                    "mount_point" to mountPointOf(src, tree),
                    "contexts_source" to (contextsSource ?: "generated"),
                    "fs_config_source" to fsSource,
                    "symlinks" to extracted.symlinks.toString()
                ))
                "$kind tree extracted: $count files into tree/ " +
                    "(${extracted.symlinks} symlink(s) kept as " +
                    "symlinks), fs_config.txt " +
                    (if (fsSource == "image-metadata")
                        "from image uid/gid/mode metadata, "
                    else "generated (uid/gid/modes guessed), ") +
                    "file_contexts.txt " +
                    (if (contextsSource != null)
                        "saved from $contextsSource in the image. "
                    else "generated (guessed labels, not real " +
                        "contexts). ") +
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
        return if (cleanWarning != null)
            "$summary $cleanWarning" else summary
    }

    /**
     * Clean a project folder before re-unpack. Returns a
     * warning when previous content/hand edits were set
     * aside, else null. Only known Kitchen entries are
     * removed; fs_config/file_contexts hand edits move to
     * *.hand-edited.txt for explicit re-apply.
     */
    fun cleanProjectDir(destDir: File): String? {
        if (!destDir.isDirectory) return null
        val known = listOf(
            "parts", "tree", "kitchen.txt", "super-geometry.txt",
            "dtbo-entries.txt", "tree-metadata.txt",
            "fs_config.e2fsdroid.txt", "file_contexts.e2fsdroid.txt",
            "fs_config.erofs.txt", "boot-unsigned.img"
        )
        val hadContent = known.any { File(destDir, it).exists() } ||
            File(destDir, "fs_config.txt").exists() ||
            File(destDir, "file_contexts.txt").exists()
        if (!hadContent) return null
        var preserved = false
        listOf("fs_config.txt", "file_contexts.txt").forEach { name ->
            val f = File(destDir, name)
            if (f.isFile) {
                val aside = File(
                    destDir,
                    name.removeSuffix(".txt") + ".hand-edited.txt"
                )
                aside.delete()
                if (f.renameTo(aside)) preserved = true
                else f.delete()
            }
        }
        known.forEach { name ->
            val f = File(destDir, name)
            if (f.isDirectory) f.deleteRecursively() else f.delete()
        }
        return "WARNING: re-unpack cleaned the previous " +
            "project in ${destDir.name} (old parts/tree " +
            "removed, no merge); tree/parts hand edits were " +
            "discarded" +
            if (preserved)
                ", fs_config/file_contexts hand edits kept " +
                    "as *.hand-edited.txt — re-apply manually " +
                    "if still wanted."
            else "."
    }

    /**
     * Descriptor partition name from image type
     * (boot/init_boot/vendor_boot/dtbo), never an
     * arbitrary filename. Nonexistent files (tests) fall
     * back to a known filename.
     */
    fun partitionNameOf(src: File): String =
        AvbTool.descriptorName(
            if (src.isFile) kindOf(src) else "unknown", src
        ).first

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
        if (dest.isFile) return "existing file_contexts.txt (hand-kept, not from image)"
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

    data class ExtractResult(
        val count: Int,
        val symlinks: Int,
        val metadataLines: List<String>
    )

    private fun createSymlink(dest: File, target: String) {
        dest.parentFile?.mkdirs()
        if (dest.exists() ||
            java.nio.file.Files.isSymbolicLink(dest.toPath())
        ) dest.delete()
        java.nio.file.Files.createSymbolicLink(
            dest.toPath(), java.nio.file.Paths.get(target)
        )
    }

    private fun extractTree(
        src: File, kind: String, tree: File,
        isCancelled: () -> Boolean,
        onProgress: (String, Long, Long) -> Unit
    ): ExtractResult {
        var count = 0
        var symlinks = 0
        val metadata = mutableListOf<String>()
        fun record(rel: String, e: FsEntry) {
            if (e.mode != 0) {
                metadata += "/$rel ${e.uid} ${e.gid} " +
                    (e.mode and 0xFFF).toString(8)
                        .padStart(4, '0') +
                    if (e.symlinkTarget != null)
                        " symlink=${e.symlinkTarget}" else ""
            }
        }
        // Native extract.erofs preserves modes/xattrs/symlinks
        // better when bundled; uid/gid are not captured on
        // this path (fs_config then honestly generated).
        if (kind == "erofs" && KitchenNative.available("extract.erofs")) {
            val r = KitchenNative.run(
                "extract.erofs",
                listOf("-i", src.absolutePath, "-o", tree.absolutePath, "-x", "-f", "-s"),
                isCancelled = isCancelled
            ) { line -> onProgress(line.take(60), 0, 0) }
            if (r.exitCode == 0) {
                val files = scanTree(tree)
                return ExtractResult(
                    files.count { !it.isDirectory },
                    files.count { it.isSymlink },
                    emptyList()
                )
            }
            // fall through to parser on failure; clear partials
            tree.listFiles()?.forEach { it.deleteRecursively() }
        }
        fun handleExt4(
            img: Ext4Image, entry: FsEntry, dir: File, rel: String
        ) {
            if (isCancelled()) throw IllegalStateException("cancelled")
            val dest = File(dir, entry.name)
            record(rel, entry)
            when {
                entry.symlinkTarget != null -> {
                    createSymlink(dest, entry.symlinkTarget)
                    symlinks++; count++
                }
                entry.isDir -> {
                    dest.mkdirs()
                    img.listDir(entry.inode).forEach { child ->
                        handleExt4(img, child, dest, "$rel/${child.name}")
                    }
                }
                else -> {
                    onProgress("Extracting ${entry.name}", entry.size, src.length())
                    img.extract(entry.inode, dest)
                    count++
                }
            }
        }
        fun handleErofs(
            img: ErofsImage, entry: FsEntry, dir: File, rel: String
        ) {
            if (isCancelled()) throw IllegalStateException("cancelled")
            val dest = File(dir, entry.name)
            record(rel, entry)
            when {
                entry.symlinkTarget != null -> {
                    createSymlink(dest, entry.symlinkTarget)
                    symlinks++; count++
                }
                entry.isDir -> {
                    dest.mkdirs()
                    img.listDir(entry.inode).forEach { child ->
                        handleErofs(img, child, dest, "$rel/${child.name}")
                    }
                }
                else -> {
                    onProgress("Extracting ${entry.name}", entry.size, src.length())
                    img.extract(entry.inode, dest)
                    count++
                }
            }
        }
        when (kind) {
            "ext4" -> {
                val img = Ext4Image(src)
                img.listDir().forEach { handleExt4(img, it, tree, it.name) }
            }
            "erofs" -> {
                val img = ErofsImage(src)
                img.listDir().forEach { handleErofs(img, it, tree, it.name) }
            }
        }
        return ExtractResult(count, symlinks, metadata)
    }

    data class TreeItem(
        val file: File, val rel: String,
        val isDirectory: Boolean, val isSymlink: Boolean
    )

    /** Scan tree without following symlinked dirs. */
    fun scanTree(tree: File): List<TreeItem> {
        val out = mutableListOf<TreeItem>()
        fun walk(dir: File, prefix: String) {
            dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                val rel = if (prefix.isEmpty()) f.name
                    else "$prefix/${f.name}"
                val link = java.nio.file.Files
                    .isSymbolicLink(f.toPath())
                val isDir = !link && f.isDirectory
                out += TreeItem(f, rel, isDir, link)
                if (isDir) walk(f, rel)
            }
        }
        if (tree.isDirectory) walk(tree, "")
        return out
    }

    data class FsConfigReport(
        val addedFsEntries: Int,
        val addedContextEntries: Int,
        val fromImageMetadata: Int,
        val generatedEntries: Int,
        val symlinks: Int
    ) {
        fun describe(contextsSource: String): String =
            "fs_config: $fromImageMetadata entr(ies) from " +
                "image uid/gid/mode metadata, " +
                "$generatedEntries generated/guessed, " +
                "$addedFsEntries added for files added " +
                "after unpack; contexts: $contextsSource" +
                if (addedContextEntries > 0)
                    " (+$addedContextEntries generated " +
                        "entr(ies) for new files)"
                else ""
    }

    /**
     * Generate/refresh fs_config.txt + file_contexts.txt
     * by scanning the tree (V1.5.47): entries for files
     * added after unpack are generated at repack, existing
     * hand-edited entries are preserved (never overwritten,
     * only missing paths appended), image uid/gid/mode
     * metadata (tree-metadata.txt) beats guesses, and
     * symlinks get symlink entries. Returns an honest
     * report of what was real vs generated.
     */
    fun refreshFsConfigAndContexts(
        projectDir: File, tree: File
    ): FsConfigReport {
        val fsConfig = File(projectDir, "fs_config.txt")
        val contexts = File(projectDir, "file_contexts.txt")
        val metadata = mutableMapOf<String, Triple<Long, Long, String>>()
        File(projectDir, "tree-metadata.txt")
            .takeIf { it.isFile }?.readLines()?.forEach { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 4) {
                    metadata[parts[0]] = Triple(
                        parts[1].toLongOrNull() ?: 0,
                        parts[2].toLongOrNull() ?: 0,
                        parts[3]
                    )
                }
            }
        val top = projectDir.name.lowercase()
        val baseContext = when {
            top.contains("vendor") -> "u:object_r:vendor_file:s0"
            top.contains("product") -> "u:object_r:product_file:s0"
            top.contains("odm") -> "u:object_r:vendor_file:s0"
            else -> "u:object_r:system_file:s0"
        }
        fun guessedMode(item: TreeItem): String = when {
            item.isSymlink -> "0777"
            item.isDirectory -> "0755"
            item.rel.contains("/bin/") ||
                item.rel.startsWith("bin/") ||
                item.rel.contains("/xbin/") ||
                item.rel.endsWith(".sh") -> "0755"
            else -> "0644"
        }
        fun guessedContext(rel: String): String = when {
            rel.startsWith("bin/") || rel.contains("/bin/") ->
                "u:object_r:system_file:s0"
            rel.startsWith("lib") && rel.endsWith(".so") ->
                "u:object_r:system_lib_file:s0"
            else -> baseContext
        }
        val items = scanTree(tree)
        // Existing entries: first token is the path.
        fun existingPaths(f: File): MutableSet<String> {
            if (!f.isFile) return mutableSetOf()
            return f.readLines().mapNotNull { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) null
                else t.split(Regex("\\s+")).firstOrNull()
            }.toMutableSet()
        }
        val fsExisting = existingPaths(fsConfig)
        val ctxExisting = existingPaths(contexts)
        val fsNew = mutableListOf<String>()
        val ctxNew = mutableListOf<String>()
        var fromMeta = 0
        var generated = 0
        fun consider(path: String, rel: String?, item: TreeItem?) {
            if (path !in fsExisting) {
                val meta = metadata[path]
                if (meta != null) {
                    fsNew += "$path ${meta.first} ${meta.second} ${meta.third}"
                    fromMeta++
                } else {
                    val mode = item?.let { guessedMode(it) } ?: "0755"
                    fsNew += "$path 0 0 $mode"
                    generated++
                }
                fsExisting += path
            } else if (metadata.containsKey(path)) {
                fromMeta++
            }
            val ctxPath = if (rel == null) "/" else
                "/" + Regex.escape(rel)
            val realPatterns = contexts.isFile &&
                contexts.readText().contains("(/.*)?")
            if (!realPatterns && ctxPath !in ctxExisting &&
                (rel == null || "/$rel" !in ctxExisting)
            ) {
                ctxNew += "$ctxPath " +
                    guessedContext(rel ?: "")
                ctxExisting += ctxPath
            }
        }
        consider("/", null, null)
        items.forEach { consider("/${it.rel}", it.rel, it) }
        val fsExisted = fsConfig.isFile
        val ctxExisted = contexts.isFile
        if (fsNew.isNotEmpty() || !fsExisted) {
            val prior = if (fsExisted) fsConfig.readText() else ""
            fsConfig.writeText(
                prior + (if (prior.isNotEmpty() &&
                    !prior.endsWith("\n")) "\n" else "") +
                    fsNew.joinToString("\n") +
                    if (fsNew.isNotEmpty()) "\n" else ""
            )
        }
        if (ctxNew.isNotEmpty() || !ctxExisted) {
            val prior = if (ctxExisted) contexts.readText() else ""
            contexts.writeText(
                prior + (if (prior.isNotEmpty() &&
                    !prior.endsWith("\n")) "\n" else "") +
                    ctxNew.joinToString("\n") +
                    if (ctxNew.isNotEmpty()) "\n" else ""
            )
        }
        return FsConfigReport(
            addedFsEntries = if (fsExisted) fsNew.size else 0,
            addedContextEntries = if (ctxExisted) ctxNew.size else 0,
            fromImageMetadata = fromMeta,
            generatedEntries = generated,
            symlinks = items.count { it.isSymlink }
        )
    }

    /** Compat wrapper (KitchenScreen regenerate). */
    fun writeFsConfigAndContexts(projectDir: File, tree: File) {
        refreshFsConfigAndContexts(projectDir, tree)
    }

    // ---- super geometry encode/decode/lpmake args ----

    fun encodeSuperGeometry(geo: SuperGeometry): String {
        val sb = StringBuilder()
        sb.appendLine("# Files Kitchen super geometry — captured from original super metadata")
        sb.appendLine("metadata_max_size=${geo.metadataMaxSize}")
        sb.appendLine("metadata_slots=${geo.metadataSlots}")
        sb.appendLine("logical_block_size=${geo.logicalBlockSize}")
        geo.devices.forEach {
            sb.appendLine(
                "device=${it.name}:${it.size}:${it.firstSector}:" +
                    "${it.alignment}:${it.alignmentOffset}:${it.flags}"
            )
        }
        geo.groups.forEach {
            sb.appendLine("group=${it.name}:${it.maximumSize}:${it.flags}")
        }
        geo.partitions.forEach {
            sb.appendLine(
                "partition=${it.name}:${it.sizeBytes}:${it.group}:" +
                    "${it.attributes}"
            )
        }
        return sb.toString()
    }

    fun decodeSuperGeometry(text: String): SuperGeometry? {
        var maxSize = 65536L; var slots = 2L; var block = 4096L
        val devices = mutableListOf<SuperDevice>()
        val groups = mutableListOf<SuperGroup>()
        val partitions = mutableListOf<SuperPartition>()
        text.lineSequence().forEach { line ->
            val t = line.trim()
            when {
                t.startsWith("metadata_max_size=") ->
                    maxSize = t.substringAfter('=').toLongOrNull() ?: maxSize
                t.startsWith("metadata_slots=") ->
                    slots = t.substringAfter('=').toLongOrNull() ?: slots
                t.startsWith("logical_block_size=") ->
                    block = t.substringAfter('=').toLongOrNull() ?: block
                t.startsWith("device=") -> {
                    val f = t.substringAfter('=').split(":")
                    if (f.size >= 2) devices += SuperDevice(
                        f[0], f[1].toLongOrNull() ?: 0,
                        f.getOrNull(2)?.toLongOrNull() ?: 0,
                        f.getOrNull(3)?.toLongOrNull() ?: 0,
                        f.getOrNull(4)?.toLongOrNull() ?: 0,
                        f.getOrNull(5)?.toLongOrNull() ?: 0
                    )
                }
                t.startsWith("group=") -> {
                    val f = t.substringAfter('=').split(":")
                    if (f.isNotEmpty()) groups += SuperGroup(
                        f[0], f.getOrNull(1)?.toLongOrNull() ?: 0,
                        f.getOrNull(2)?.toLongOrNull() ?: 0
                    )
                }
                t.startsWith("partition=") -> {
                    val f = t.substringAfter('=').split(":")
                    if (f.size >= 3) partitions += SuperPartition(
                        f[0], f[1].toLongOrNull() ?: 0,
                        emptyList(), f[2],
                        f.getOrNull(3)?.toLongOrNull() ?: 0
                    )
                }
            }
        }
        if (devices.isEmpty() || groups.isEmpty()) return null
        return SuperGeometry(
            maxSize, slots, block, devices, groups, partitions
        )
    }

    data class SuperArgs(
        val args: List<String>,
        val preserved: Boolean,
        val warnings: List<String>
    )

    /**
     * lpmake args. With captured [geo], device size,
     * groups (incl. A/B), metadata slots and partition
     * attributes/sizes are preserved; without it the
     * geometry is invented and the warning says so plainly.
     */
    fun superLpmakeArgs(
        imgs: List<File>, geo: SuperGeometry?, dest: File
    ): SuperArgs {
        val warnings = mutableListOf<String>()
        if (geo == null) {
            val total = imgs.sumOf { alignUp(it.length(), 1048576) }
            val args = mutableListOf(
                "--metadata-size", "65536",
                "--metadata-slots", "2",
                "--device", "super:$total",
                "--group", "group_a:$total"
            )
            imgs.forEach { img ->
                val name = img.nameWithoutExtension
                args += listOf(
                    "--partition",
                    "$name:readonly:${img.length()}:group_a",
                    "--image", "$name=${img.absolutePath}"
                )
            }
            args += listOf("--output", dest.absolutePath)
            warnings += "WARNING: original super geometry " +
                "unavailable — device size, groups and " +
                "metadata slots were INVENTED (sum of " +
                "partitions, one group_a, 2 slots) and are " +
                "UNVERIFIED against the real super partition. " +
                "Re-unpack the original super.img with this " +
                "version to capture its geometry."
            return SuperArgs(args, false, warnings)
        }
        val device = geo.devices.first()
        val args = mutableListOf(
            "--metadata-size", geo.metadataMaxSize.toString(),
            "--metadata-slots", geo.metadataSlots.toString(),
            "--device", "${device.name}:${device.size}"
        )
        geo.groups.forEach { g ->
            // lpmake needs a size; original 0 = no max,
            // use device size and say so.
            val size = if (g.maximumSize > 0) g.maximumSize
                else device.size
            if (g.maximumSize == 0L) warnings +=
                "Group ${g.name} had no maximum size; " +
                    "lpmake given device size $size."
            args += listOf("--group", "${g.name}:$size")
        }
        val byName = geo.partitions.associateBy { it.name }
        val present = imgs.map { it.nameWithoutExtension }.toSet()
        geo.partitions.filter { it.name !in present }
            .forEach {
                warnings += "Partition ${it.name} from " +
                    "original geometry has no image in " +
                    "parts/ and was omitted."
            }
        var totalUsed = 0L
        imgs.forEach { img ->
            val name = img.nameWithoutExtension
            val orig = byName[name]
            val group = orig?.group?.takeIf { g ->
                geo.groups.any { it.name == g }
            } ?: geo.groups.first().name.also {
                warnings += "Partition $name was not in " +
                    "original geometry; assigned to group " +
                    "$it (unverified)."
            }
            val size = if (orig != null &&
                orig.sizeBytes >= img.length()
            ) orig.sizeBytes else img.length().also {
                if (orig != null) warnings +=
                    "Partition $name image (${img.length()}) " +
                        "is larger than original size " +
                        "${orig.sizeBytes}; metadata size grown."
            }
            totalUsed += alignUp(size, geo.logicalBlockSize)
            val attrs = if (orig?.readonly == true ||
                orig == null
            ) "readonly" else "none"
            args += listOf(
                "--partition", "$name:$attrs:$size:$group",
                "--image", "$name=${img.absolutePath}"
            )
        }
        if (totalUsed > device.size) {
            warnings += "WARNING: partitions total " +
                "$totalUsed exceeds original device size " +
                "${device.size}; lpmake/flashing may refuse."
        }
        args += listOf("--output", dest.absolutePath)
        return SuperArgs(args, true, warnings)
    }

    /**
     * Repack a Kitchen project folder into [dest].
     * V1.5.47: written to a temp file and renamed only on
     * success — failed/cancelled repack leaves no partial
     * file with the final name.
     */
    fun repack(
        projectDir: File,
        dest: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String = KitchenOutputs.writeAtomically(dest) { tmp ->
        repackTo(projectDir, tmp, isCancelled, onProgress)
            .replace(tmp.absolutePath, dest.absolutePath)
            .replace(tmp.name, dest.name)
    }

    private fun repackTo(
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
                    .apply { delete() }
                val (before, _) = repackBoot(original, tmp, kernel, ramdisk)
                checkCancel()
                // avbtool add_hash_footer, SHA256_RSA2048 with
                // the AOSP test key, at the original partition
                // size when the original carried a footer.
                val (partName, nameWarn) =
                    AvbTool.descriptorName("boot", File(
                        project.sourceName
                    ))
                val manifestName = project.manifest["partition_name"]
                val useName = manifestName?.ifBlank { null }
                    ?: partName
                val confirmed = project.manifest["partition_size"]
                    ?.toLongOrNull()
                val resolved = AvbTool.resolvePartitionSize(
                    original, confirmed, tmp.length()
                )
                val partSize = resolved.size
                onProgress("Signing boot (avbtool add_hash_footer)", 0, partSize)
                val footer = AvbTool.addHashFooter(
                    tmp, dest, useName, partSize
                )
                tmp.delete()
                val after = sha256Hex(dest)
                val verify = AvbTool.verifyHashFooter(dest, partSize)
                "Boot repacked + AVB re-signed (${dest.length()} bytes, " +
                    "partition $useName, partition size " +
                    "$partSize from ${resolved.source}, " +
                    "original data " +
                    "${footer.originalImageSize} bytes). " +
                    "SHA-256 before ${before.take(12)}… after ${after.take(12)}…. " +
                    "$verify. " +
                    listOfNotNull(nameWarn, resolved.warning)
                        .joinToString(" ") +
                    " WARNING: signed with the AOSP test key — this only " +
                    "boots with vbmeta verification disabled (flags 3) " +
                    "or an unlocked bootloader. It is not an OEM signature."
            }
            "vendor_boot" -> {
                val unsigned = File(projectDir, "vendor-unsigned.img")
                    .apply { delete() }
                repackVendorBoot(projectDir, unsigned)
                val original = File(partsDir, "original.img")
                val hadFooter =
                    project.manifest["avb_footer"] == "true" ||
                        AvbTool.parseFooter(original) != null
                if (hadFooter) {
                    val resolved = AvbTool.resolvePartitionSize(
                        original,
                        project.manifest["partition_size"]
                            ?.toLongOrNull(),
                        unsigned.length()
                    )
                    AvbTool.addHashFooter(
                        unsigned, dest, "vendor_boot",
                        resolved.size
                    )
                    unsigned.delete()
                    val verify = AvbTool.verifyHashFooter(
                        dest, resolved.size
                    )
                    "vendor_boot repacked + AVB re-signed " +
                        "(${dest.length()} bytes, partition " +
                        "vendor_boot, size ${resolved.size} " +
                        "from ${resolved.source}). $verify. " +
                        (resolved.warning?.plus(" ") ?: "") +
                        "WARNING: AOSP test key — only boots " +
                        "with vbmeta flags 3 or unlocked " +
                        "bootloader."
                } else {
                    unsigned.copyTo(dest, overwrite = true)
                    unsigned.delete()
                    "vendor_boot repacked (${dest.length()} " +
                        "bytes) from parts/. WARNING: " +
                        "original had no AVB footer, so none " +
                        "was added — if your device expects " +
                        "one, this image is unsigned."
                }
            }
            "dtbo" -> {
                val entries = partsDir.listFiles()
                    ?.filter { it.name.matches(Regex("dtbo_\\d+\\.dtb")) }
                    ?.sortedBy {
                        it.name.removePrefix("dtbo_").removeSuffix(".dtb")
                            .toIntOrNull() ?: 0
                    } ?: emptyList()
                require(entries.isNotEmpty()) { "no dtbo_N.dtb entries in parts/" }
                val savedMetas = readDtboEntryMetas(projectDir)
                val metas = entries.map { entry ->
                    val idx = entry.name.removePrefix("dtbo_")
                        .removeSuffix(".dtb").toIntOrNull() ?: -1
                    savedMetas[idx]
                }
                val addedCount = metas.count { it == null }
                val pageSize = project.manifest["page_size"]
                    ?.toLongOrNull()?.takeIf { it > 0 } ?: 4096
                val version = project.manifest["dtbo_version"]
                    ?.toLongOrNull() ?: 0
                val unsigned = File(projectDir, "dtbo-unsigned.img")
                    .apply { delete() }
                buildDtbo(
                    entries, unsigned, pageSize,
                    metas.map {
                        it ?: DtboEntryMeta(0, 0, listOf(0, 0, 0, 0))
                    }, version
                )
                val original = File(partsDir, "original.img")
                val hadFooter =
                    project.manifest["avb_footer"] == "true" ||
                        (original.isFile &&
                            AvbTool.parseFooter(original) != null)
                val metaNote = "Entry id/rev/custom preserved " +
                    "for ${metas.size - addedCount} entr(ies)" +
                    if (addedCount > 0)
                        "; $addedCount added entr(ies) got " +
                            "id/rev/custom 0 (edit " +
                            "dtbo-entries.txt to set them)."
                    else "."
                if (hadFooter) {
                    val resolved = AvbTool.resolvePartitionSize(
                        original.takeIf { it.isFile },
                        project.manifest["partition_size"]
                            ?.toLongOrNull(),
                        unsigned.length()
                    )
                    AvbTool.addHashFooter(
                        unsigned, dest, "dtbo", resolved.size
                    )
                    unsigned.delete()
                    val verify = AvbTool.verifyHashFooter(
                        dest, resolved.size
                    )
                    "DTBO repacked + AVB re-signed: " +
                        "${entries.size} entries, " +
                        "${dest.length()} bytes, partition " +
                        "dtbo size ${resolved.size} from " +
                        "${resolved.source}. $metaNote $verify. " +
                        (resolved.warning?.plus(" ") ?: "") +
                        "WARNING: AOSP test key — only boots " +
                        "with vbmeta flags 3 or unlocked " +
                        "bootloader."
                } else {
                    unsigned.copyTo(dest, overwrite = true)
                    unsigned.delete()
                    "DTBO repacked: ${entries.size} entries, " +
                        "${dest.length()} bytes. $metaNote " +
                        "WARNING: original had no AVB footer, " +
                        "so none was added — if your device " +
                        "expects one, this image is unsigned."
                }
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
                val geo = File(projectDir, "super-geometry.txt")
                    .takeIf { it.isFile }
                    ?.let { decodeSuperGeometry(it.readText()) }
                val superArgs = superLpmakeArgs(imgs, geo, dest)
                onProgress("Repacking super (lpmake)", 0, dest.length())
                KitchenNative.runChecked(
                    "lpmake", superArgs.args,
                    isCancelled = isCancelled
                ) { onProgress(it.take(60), 0, 0) }
                "Super repacked with lpmake: " +
                    "${imgs.joinToString { it.nameWithoutExtension }}, " +
                    "${dest.length()} bytes. " +
                    (if (superArgs.preserved && geo != null)
                        "Original geometry preserved: device " +
                            geo.devices.joinToString {
                                "${it.name}:${it.size}"
                            } + ", metadata slots " +
                            "${geo.metadataSlots}, groups " +
                            geo.groups.joinToString {
                                "${it.name}:${it.maximumSize}"
                            } + ", partition attributes/sizes " +
                            "from original metadata. "
                    else
                        "Geometry NOT preserved. ") +
                    superArgs.warnings.joinToString(" ")
            }
            "ext4" -> {
                val tree = File(projectDir, "tree")
                require(tree.isDirectory) { "tree/ missing — re-unpack first" }
                val fsReport =
                    refreshFsConfigAndContexts(projectDir, tree)
                val treeBytes = scanTree(tree)
                    .filter { !it.isDirectory && !it.isSymlink }
                    .sumOf { it.file.length() }
                val origSize = project.manifest["source_size"]
                    ?.toLongOrNull() ?: 0L
                val sizeBytes = maxOf(
                    alignUp((treeBytes * 13 / 10).coerceAtLeast(16L shl 20), 4096),
                    if (origSize > 0) alignUp(origSize, 4096) else 0L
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
                    "label $label, mount $mount). " +
                    fsReport.describe(
                        if (realContexts)
                            "real contexts from the image " +
                                "(${project.manifest["contexts_source"]})"
                        else "GENERATED/guessed contexts " +
                            "(not real SELinux labels)"
                    ) + ". ${fsReport.symlinks} symlink(s) " +
                    "in tree kept as symlinks."
            }
            "erofs" -> {
                val tree = File(projectDir, "tree")
                require(tree.isDirectory) { "tree/ missing — re-unpack first" }
                val fsReport =
                    refreshFsConfigAndContexts(projectDir, tree)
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
                    "mount-point $useMount). " +
                    fsReport.describe(
                        if (realContexts)
                            "real contexts from the image " +
                                "(${project.manifest["contexts_source"]})"
                        else "GENERATED/guessed contexts " +
                            "(not real SELinux labels)"
                    ) + ". ${fsReport.symlinks} symlink(s) " +
                    "in tree kept as symlinks."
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

    fun readDtboEntryMetas(
        projectDir: File
    ): Map<Int, DtboEntryMeta> {
        val f = File(projectDir, "dtbo-entries.txt")
        if (!f.isFile) return emptyMap()
        return f.readLines().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            val idx = parts.firstOrNull()?.toIntOrNull()
                ?: return@mapNotNull null
            fun field(name: String): String? = parts
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
            idx to DtboEntryMeta(
                id = field("id")?.toLongOrNull() ?: 0,
                rev = field("rev")?.toLongOrNull() ?: 0,
                custom = field("custom")?.split(",")
                    ?.map { it.toLongOrNull() ?: 0 }
                    ?: listOf(0, 0, 0, 0)
            )
        }.toMap()
    }

    /**
     * Build a dtbo image (AOSP mkdtboimg layout,
     * big-endian), preserving entry id/rev/custom and
     * header version when [metas]/[version] are given.
     */
    fun buildDtbo(
        entries: List<File>, dest: File, pageSize: Long = 4096,
        metas: List<DtboEntryMeta> = emptyList(),
        version: Long = 0
    ) = KitchenOutputs.writeAtomically(dest) { tmp ->
        buildDtboTo(entries, tmp, pageSize, metas, version)
    }

    private fun buildDtboTo(
        entries: List<File>, dest: File, pageSize: Long = 4096,
        metas: List<DtboEntryMeta> = emptyList(),
        version: Long = 0
    ) {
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
            be32(header, 28, version)
            entries.forEachIndexed { i, f ->
                val e = (entriesOff + i * entrySize).toInt()
                be32(header, e, f.length())
                be32(header, e + 4, offsets[i])
                val meta = metas.getOrNull(i)
                be32(header, e + 8, meta?.id ?: 0)
                be32(header, e + 12, meta?.rev ?: 0)
                for (c in 0 until 4) {
                    be32(
                        header, e + 16 + c * 4,
                        meta?.custom?.getOrNull(c) ?: 0
                    )
                }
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
