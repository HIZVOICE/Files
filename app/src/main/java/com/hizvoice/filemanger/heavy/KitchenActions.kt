package com.hizvoice.filemanger.heavy

import java.io.File

/**
 * V1.5.45 context-menu Kitchen actions: which actions a
 * file offers, by magic-byte kind (Kitchen.kindOf), not
 * just extension. Runner acts on the selected file
 * directly — unpack/repack/sign/convert in background —
 * never just opens the Kitchen tab.
 *
 * Flash to partition is deliberately NOT here; flashing
 * runs through the V1.5.46 .sh runner (ScriptRunner),
 * where the whole script is previewed first.
 */
object KitchenActions {

    enum class Action(val label: String) {
        UNPACK("Unpack"),
        EXTRACT("Extract"),
        EXTRACT_PARTITIONS("Extract partitions"),
        REPACK_SIGN("Repack + AVB sign"),
        REPACK("Repack"),
        REPACK_CONTEXTS("Repack with contexts"),
        DISABLE_VERIFICATION("Disable verification (flags 3)"),
        SPARSE_TO_RAW("Convert sparse to raw"),
        RAW_TO_SPARSE("Convert raw to sparse")
    }

    /** Kind by magic bytes; payload.bin by name+manifest. */
    fun kindOf(file: File): String =
        if (file.isFile) Kitchen.kindOf(file) else "unknown"

    fun isKitchenFile(file: File): Boolean =
        actionsFor(file).isNotEmpty()

    fun actionsFor(file: File): List<Action> {
        if (!file.isFile) return emptyList()
        val kind = kindOf(file)
        val actions = when (kind) {
            "boot" -> listOf(Action.UNPACK, Action.REPACK_SIGN)
            "super" -> listOf(Action.UNPACK, Action.REPACK)
            "ext4", "erofs" -> listOf(
                Action.EXTRACT, Action.REPACK_CONTEXTS
            )
            "vbmeta" -> listOf(Action.DISABLE_VERIFICATION)
            "payload" -> listOf(Action.EXTRACT_PARTITIONS)
            "sparse" -> listOf(Action.SPARSE_TO_RAW)
            "vendor_boot", "dtbo", "dtb", "logo" -> listOf(
                Action.UNPACK, Action.REPACK
            )
            else -> emptyList()
        }
        // Any other .img still gets sparse conversion.
        return if (actions.isEmpty() &&
            file.extension.equals("img", ignoreCase = true)
        ) {
            listOf(Action.RAW_TO_SPARSE)
        } else if (kind != "sparse" && kind != "payload" &&
            file.extension.equals("img", ignoreCase = true)
        ) {
            actions + Action.RAW_TO_SPARSE
        } else {
            actions
        }
    }

    fun describe(file: File): String {
        val kind = kindOf(file)
        return when (kind) {
            "boot" -> "Boot image — unpack parts, or repack + " +
                "AVB sign with the AOSP test key (only boots " +
                "with vbmeta flags 3 or unlocked bootloader)."
            "super" -> "Super image — lpunpack unpack, " +
                "lpmake repack from the Kitchen project."
            "ext4" -> "ext4 image — extract tree (real SELinux " +
                "contexts saved), repack mke2fs + e2fsdroid " +
                "with contexts."
            "erofs" -> "EROFS image — extract tree, repack " +
                "mkfs.erofs with file_contexts + fs_config."
            "vbmeta" -> {
                val flags = runCatching { AvbTool.vbmetaFlags(file) }
                    .getOrDefault(-1)
                "vbmeta image — flags now $flags. Disable " +
                    "verification patches byte 0x7B to 0x03 " +
                    "(flags 3) into a new file; original kept."
            }
            "payload" -> "payload.bin — extract partitions " +
                "into a Kitchen project."
            "sparse" -> "Sparse image — convert to raw."
            else -> "Kitchen image ($kind)."
        }
    }

    /**
     * Run [action] on [file]. Projects live in
     * [kitchenRoot] (Download/FilesKitchen), outputs in
     * [downloadDir]. Repack uses the existing project if
     * present, otherwise unpacks first then repacks
     * (round-trip), so the action always acts directly.
     */
    fun run(
        action: Action,
        file: File,
        kitchenRoot: File,
        downloadDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String {
        kitchenRoot.mkdirs()
        downloadDir.mkdirs()
        val projectDir = File(
            kitchenRoot, file.nameWithoutExtension + "-kitchen"
        )
        fun ensureProject(): File {
            if (!File(projectDir, "kitchen.txt").isFile) {
                Kitchen.unpack(file, projectDir, isCancelled, onProgress)
            }
            return projectDir
        }
        return when (action) {
            Action.UNPACK, Action.EXTRACT,
            Action.EXTRACT_PARTITIONS -> {
                val summary = Kitchen.unpack(
                    file, projectDir, isCancelled, onProgress
                )
                "$summary\nProject: ${projectDir.absolutePath}"
            }
            Action.REPACK_SIGN -> {
                // Direct on the selected boot image: rebuild
                // header, then avbtool add_hash_footer at the
                // original partition size when it had a footer.
                val tmp = File(downloadDir, file.nameWithoutExtension + "-unsigned.img")
                val dest = File(
                    downloadDir,
                    file.nameWithoutExtension + "-signed.img"
                )
                val (before, _) = repackBoot(file, tmp, null, null)
                val hadFooter = AvbTool.parseFooter(file) != null
                val minSize = alignUp(
                    tmp.length() + AvbTool.MAX_VBMETA_SIZE +
                        AvbTool.MAX_FOOTER_SIZE, AvbTool.BLOCK
                )
                val partSize = if (hadFooter) {
                    alignUp(maxOf(file.length(), minSize), AvbTool.BLOCK)
                } else minSize
                val partName = Kitchen.partitionNameOf(file)
                val footer = AvbTool.addHashFooter(
                    tmp, dest, partName, partSize
                )
                tmp.delete()
                val verify = AvbTool.verifyHashFooter(dest)
                "Repacked + AVB signed ${dest.name} " +
                    "(${dest.length()} bytes, partition $partName, " +
                    "data ${footer.originalImageSize} bytes, " +
                    "SHA-256 before ${before.take(12)}… " +
                    "after ${sha256Hex(dest).take(12)}…). $verify. " +
                    "WARNING: AOSP test key — only boots with " +
                    "vbmeta flags 3 or unlocked bootloader.\n" +
                    "Output: ${dest.absolutePath}"
            }
            Action.REPACK, Action.REPACK_CONTEXTS -> {
                val project = ensureProject()
                val dest = File(
                    downloadDir,
                    file.nameWithoutExtension + "-repacked.img"
                )
                val summary = Kitchen.repack(
                    project, dest, isCancelled, onProgress
                )
                "$summary\nOutput: ${dest.absolutePath}"
            }
            Action.DISABLE_VERIFICATION -> {
                val dest = File(
                    downloadDir,
                    file.nameWithoutExtension + "-disabled.img"
                )
                val (before, after) = AvbTool.patchVbmetaFlags(file, dest)
                "vbmeta verification disabled: flags $before -> $after " +
                    "(byte 0x7B = 0x03). Original kept unchanged.\n" +
                    "Output: ${dest.absolutePath}"
            }
            Action.SPARSE_TO_RAW -> {
                val dest = File(
                    downloadDir, file.nameWithoutExtension + "-raw.img"
                )
                onProgress("Expanding sparse", 0, file.length())
                sparseToRaw(file, dest)
                "Sparse converted to raw ${dest.name} " +
                    "(${dest.length()} bytes).\n" +
                    "Output: ${dest.absolutePath}"
            }
            Action.RAW_TO_SPARSE -> {
                val dest = File(
                    downloadDir, file.nameWithoutExtension + "-sparse.img"
                )
                onProgress("Sparsifying", 0, file.length())
                rawToSparse(file, dest)
                "Raw converted to sparse ${dest.name} " +
                    "(${dest.length()} bytes from ${file.length()} raw).\n" +
                    "Output: ${dest.absolutePath}"
            }
        }
    }
}
