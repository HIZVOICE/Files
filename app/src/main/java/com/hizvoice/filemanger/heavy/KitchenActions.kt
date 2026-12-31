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
                "AVB sign with the AOSP test key (edited " +
                "project parts are used when a matching " +
                "project exists; only boots with vbmeta " +
                "flags 3 or unlocked bootloader)."
            "super" -> "Super image — lpunpack unpack " +
                "(original geometry captured), lpmake " +
                "repack preserving it; invented geometry " +
                "is warned, never claimed preserved."
            "ext4" -> "ext4 image — extract tree (uid/gid/" +
                "modes/symlinks saved; image SELinux contexts " +
                "saved when present in the image, otherwise " +
                "generated and labelled), repack mke2fs + " +
                "e2fsdroid."
            "erofs" -> "EROFS image — extract tree, repack " +
                "mkfs.erofs with file_contexts + fs_config " +
                "(real contexts when present, otherwise " +
                "generated and labelled)."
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
     * Run [action] on [file]. V1.5.47 safety: projects are
     * keyed by full source identity (canonical path + size
     * + mtime) — a same-named image from another folder
     * never reuses a stale project, and the mismatch is
     * warned in the result. Outputs are unique and written
     * temp-then-rename, so failure/cancel leaves no partial
     * final-name file. Boot Repack + AVB sign uses the
     * edited project parts when a matching project exists
     * and states which source was used.
     */
    fun run(
        action: Action,
        file: File,
        storage: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String {
        val base = file.nameWithoutExtension
        fun out(name: String): File =
            KitchenOutputs.outputFile(storage, base, name)
        val mismatch = KitchenOutputs
            .projectMismatchWarning(storage, file)
        fun ensureProject(): File =
            KitchenOutputs.latestProjectFor(storage, file)
                ?: KitchenOutputs.newProjectDir(storage, file)
                    .also { dir ->
                        try {
                            Kitchen.unpack(
                                file, dir, isCancelled, onProgress
                            )
                        } catch (e: Throwable) {
                            dir.deleteRecursively()
                            throw e
                        }
                    }
        fun withMismatch(text: String): String =
            if (mismatch != null) "$text\n$mismatch" else text
        return when (action) {
            Action.UNPACK, Action.EXTRACT,
            Action.EXTRACT_PARTITIONS -> {
                val projectDir =
                    KitchenOutputs.newProjectDir(storage, file)
                val summary = try {
                    Kitchen.unpack(
                        file, projectDir, isCancelled, onProgress
                    )
                } catch (e: Throwable) {
                    // No partial project left behind.
                    projectDir.deleteRecursively()
                    throw e
                }
                withMismatch(
                    "$summary\nProject: ${projectDir.absolutePath}"
                )
            }
            Action.REPACK_SIGN -> {
                val project =
                    KitchenOutputs.latestProjectFor(storage, file)
                val dest = out(
                    file.nameWithoutExtension + "-signed.img"
                )
                if (project != null &&
                    File(project, "parts/original.img").isFile
                ) {
                    // Edited project parts win over the
                    // selected image (V1.5.47 fix).
                    val summary = Kitchen.repack(
                        project, dest, isCancelled, onProgress
                    )
                    withMismatch(
                        "Source: edited Kitchen project " +
                            "${project.absolutePath} " +
                            "(parts/kernel.img + " +
                            "parts/ramdisk.img) — selected " +
                            "image used only for identity " +
                            "match.\n$summary\n" +
                            "Output: ${dest.absolutePath}"
                    )
                } else {
                    val tmp = out(
                        file.nameWithoutExtension + "-unsigned.img"
                    )
                    try {
                        val (before, _) =
                            repackBoot(file, tmp, null, null)
                        val (partName, nameWarn) =
                            AvbTool.descriptorName(
                                Kitchen.kindOf(file), file
                            )
                        val resolved =
                            AvbTool.resolvePartitionSize(
                                file, null, tmp.length()
                            )
                        val footer = AvbTool.addHashFooter(
                            tmp, dest, partName, resolved.size
                        )
                        val verify = AvbTool.verifyHashFooter(
                            dest, resolved.size
                        )
                        withMismatch(
                            "Source: selected image " +
                                "${file.absolutePath} (no " +
                                "matching edited project).\n" +
                                "Repacked + AVB signed " +
                                "${dest.name} " +
                                "(${dest.length()} bytes, " +
                                "partition $partName, " +
                                "partition size " +
                                "${resolved.size} from " +
                                "${resolved.source}, data " +
                                "${footer.originalImageSize} " +
                                "bytes, SHA-256 before " +
                                "${before.take(12)}… after " +
                                "${sha256Hex(dest).take(12)}…). " +
                                "$verify. " +
                                listOfNotNull(
                                    nameWarn, resolved.warning
                                ).joinToString(" ") +
                                " WARNING: AOSP test key — " +
                                "only boots with vbmeta " +
                                "flags 3 or unlocked " +
                                "bootloader.\n" +
                                "Output: ${dest.absolutePath}"
                        )
                    } finally {
                        tmp.delete()
                    }
                }
            }
            Action.REPACK, Action.REPACK_CONTEXTS -> {
                val project = ensureProject()
                val dest = out(
                    file.nameWithoutExtension + "-repacked.img"
                )
                val summary = Kitchen.repack(
                    project, dest, isCancelled, onProgress
                )
                withMismatch(
                    "Source project: ${project.absolutePath} " +
                        "(identity-matched to " +
                        "${file.absolutePath}).\n$summary\n" +
                        "Output: ${dest.absolutePath}"
                )
            }
            Action.DISABLE_VERIFICATION -> {
                val dest = out(
                    file.nameWithoutExtension + "-disabled.img"
                )
                val (before, after) =
                    AvbTool.patchVbmetaFlags(file, dest)
                "vbmeta verification disabled: flags $before -> $after " +
                    "(byte 0x7B = 0x03). Original kept unchanged.\n" +
                    "Output: ${dest.absolutePath}"
            }
            Action.SPARSE_TO_RAW -> {
                val dest = out(
                    file.nameWithoutExtension + "-raw.img"
                )
                onProgress("Expanding sparse", 0, file.length())
                val result = sparseToRaw(file, dest)
                "Sparse converted to raw ${dest.name} " +
                    "(${dest.length()} bytes, size verified" +
                    if (result.crcVerified)
                        ", CRC32 verified).\n"
                    else ", no CRC32 in image to verify).\n" +
                    "Output: ${dest.absolutePath}"
            }
            Action.RAW_TO_SPARSE -> {
                val dest = out(
                    file.nameWithoutExtension + "-sparse.img"
                )
                onProgress("Sparsifying", 0, file.length())
                rawToSparse(file, dest)
                "Raw converted to sparse ${dest.name} " +
                    "(${dest.length()} bytes from " +
                    "${file.length()} raw).\n" +
                    "Output: ${dest.absolutePath}"
            }
        }
    }
}
