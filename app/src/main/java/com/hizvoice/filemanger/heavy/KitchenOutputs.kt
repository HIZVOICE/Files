package com.hizvoice.filemanger.heavy

import java.io.File

/**
 * V1.5.47 Kitchen safety: projects are keyed by full source
 * identity (canonical path + size + mtime in kitchen.txt),
 * never basename alone — a same-named image from another
 * folder/ROM never silently reuses an old project. Outputs
 * are written to a temp file and renamed only on success,
 * so a failed/cancelled job leaves no partial final file.
 *
 * V1.5.46 output home: every Kitchen/script output goes to
 * a dedicated folder in internal storage, never Download
 * root (Hizvoice: Download is messy, can't tell what
 * belongs to what):
 *
 *   FilesKitchen/
 *     Projects/<image>-kitchen/     unpack projects
 *     Out/<image>/                  signed/repacked/disabled/
 *                                   raw/sparse outputs
 *     Out/<script>/                 .sh runner logs
 *
 * Existing Download/FilesKitchen projects and Download
 * outputs are left untouched; only new outputs land here.
 * Nothing silently overwrites: unique -2/-3 suffixes.
 */
object KitchenOutputs {

    /** FilesApp registers Browse navigation for Open folder. */
    @Volatile var openFolderHandler: ((File) -> Unit)? = null

    fun openFolder(dir: File) {
        openFolderHandler?.invoke(dir)
    }

    fun root(storage: File): File =
        File(storage, "FilesKitchen").apply { mkdirs() }

    fun projectsRoot(storage: File): File =
        File(root(storage), "Projects").apply { mkdirs() }

    fun outRoot(storage: File): File =
        File(root(storage), "Out").apply { mkdirs() }

    fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('.', '_').ifBlank { "output" }

    /** Out/<base>/ for one image/script, created. */
    fun outDirFor(storage: File, baseName: String): File =
        File(outRoot(storage), sanitize(baseName))
            .apply { mkdirs() }

    /** Unique file in [dir]: name, name-2, name-3, … */
    fun uniqueFile(dir: File, name: String): File {
        dir.mkdirs()
        val first = File(dir, name)
        if (!first.exists()) return first
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (true) {
            val candidate = File(dir, "$stem-$i$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    /** Unique dir in [parent]: name, name-2, name-3, … */
    fun uniqueDir(parent: File, name: String): File {
        parent.mkdirs()
        val first = File(parent, name)
        if (!first.exists()) return first.apply { mkdirs() }
        var i = 2
        while (true) {
            val candidate = File(parent, "$name-$i")
            if (!candidate.exists()) {
                return candidate.apply { mkdirs() }
            }
            i++
        }
    }

    /**
     * New unpack project dir for [image], unique so a fresh
     * unpack never merges into an older project.
     */
    fun newProjectDir(storage: File, image: File): File =
        uniqueDir(
            projectsRoot(storage),
            sanitize(image.nameWithoutExtension) + "-kitchen"
        )

    /**
     * Full source identity for project keying: canonical
     * path + size + mtime. Two same-named images from
     * different folders (or a replaced file) differ.
     */
    fun sourceIdentity(image: File): String {
        val canon = runCatching { image.canonicalPath }
            .getOrDefault(image.absolutePath)
        return "$canon|${image.length()}|${image.lastModified()}"
    }

    /** Manifest lines recording [sourceIdentity]. */
    fun identityManifestLines(image: File): List<String> {
        val canon = runCatching { image.canonicalPath }
            .getOrDefault(image.absolutePath)
        return listOf(
            "source_path=$canon",
            "source_size=${image.length()}",
            "source_mtime=${image.lastModified()}",
            "source_identity=${sourceIdentity(image)}"
        )
    }

    /** True only when [projectDir]'s manifest identity
     *  exactly matches [image]. Legacy projects without an
     *  identity never match (no silent stale reuse). */
    fun projectMatchesSource(projectDir: File, image: File): Boolean {
        val manifest = File(projectDir, "kitchen.txt")
        if (!manifest.isFile) return false
        val map = manifest.readLines().mapNotNull { line ->
            val eq = line.indexOf('=')
            if (eq > 0) line.substring(0, eq).trim() to
                line.substring(eq + 1).trim() else null
        }.toMap()
        val recorded = map["source_identity"] ?: return false
        return recorded == sourceIdentity(image)
    }

    private fun basenameProjects(
        storage: File, image: File
    ): List<File> {
        val base = sanitize(image.nameWithoutExtension) + "-kitchen"
        val candidates = mutableListOf<File>()
        listOf(
            projectsRoot(storage),
            File(File(storage, "Download"), "FilesKitchen")
        ).forEach { parent ->
            parent.listFiles()?.filter {
                it.isDirectory &&
                    (it.name == base ||
                        it.name.matches(
                            Regex(Regex.escape(base) + "-\\d+")
                        )) &&
                    File(it, "kitchen.txt").isFile
            }?.let { candidates += it }
        }
        return candidates
    }

    /**
     * Most recent existing project for this exact source
     * (identity match), or null. Same-basename projects for
     * a different source are NOT returned.
     */
    fun latestProjectFor(storage: File, image: File): File? =
        basenameProjects(storage, image)
            .filter { projectMatchesSource(it, image) }
            .maxByOrNull { it.lastModified() }

    /**
     * Warning when same-basename projects exist but none
     * matches this source identity, else null. Shown in
     * the result so a fresh unpack is never a silent swap.
     */
    fun projectMismatchWarning(
        storage: File, image: File
    ): String? {
        val all = basenameProjects(storage, image)
        if (all.isEmpty()) return null
        if (all.any { projectMatchesSource(it, image) }) return null
        return "WARNING: ${all.size} existing project(s) named " +
            "for ${image.name} belong to a different source " +
            "(path/size/mtime mismatch) and were NOT reused; " +
            "a fresh project was unpacked from " +
            "${image.absolutePath} (${image.length()} bytes)."
    }

    /**
     * Write via temp file in the same folder, rename to
     * [dest] only on success. On failure/cancel the temp
     * is deleted and no partial file carries the final
     * name. [dest] must not already exist (unique names).
     */
    fun <T> writeAtomically(dest: File, block: (File) -> T): T {
        dest.parentFile?.mkdirs()
        require(!dest.exists()) {
            "output already exists: ${dest.name}"
        }
        val tmp = File(
            dest.parentFile,
            "." + dest.name + ".tmp-" +
                System.nanoTime().toString(36)
        )
        try {
            val result = block(tmp)
            check(tmp.isFile) { "no output was produced" }
            check(tmp.renameTo(dest)) {
                "could not move finished output into place"
            }
            return result
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    /** Unique output file Out/<base>/<name>. */
    fun outputFile(
        storage: File, baseName: String, name: String
    ): File = uniqueFile(outDirFor(storage, baseName), name)

    /**
     * ROM package detection from archive entry names:
     * payload.bin, flash scripts, OTA updater, or ROM
     * partition images. Ordinary archives keep their
     * existing extract destinations.
     */
    fun isRomArchive(entryNames: List<String>): Boolean {
        val names = entryNames.map {
            it.lowercase().trim('/')
        }
        val basenames = names.map { it.substringAfterLast('/') }
        if (basenames.any {
                it == "payload.bin" ||
                    it.startsWith("flash-all.") ||
                    it == "flash_all.sh" ||
                    it == "updater-script" ||
                    it == "update-binary"
            }
        ) return true
        val romImages = setOf(
            "boot.img", "init_boot.img", "vendor_boot.img",
            "super.img", "system.img", "vendor.img",
            "product.img", "vbmeta.img", "dtbo.img",
            "recovery.img", "odm.img", "system_ext.img"
        )
        return basenames.count { it in romImages } >= 2 ||
            names.any {
                it.contains("meta-inf/com/google/android/")
            }
    }

    /** Unique ROM extract dir Out/<archive>/extracted[-n]. */
    fun romExtractDir(storage: File, archive: File): File =
        uniqueDir(
            outDirFor(storage, archive.nameWithoutExtension),
            "extracted"
        )

    /** Unique .sh runner log Out/<script>/script-….log */
    fun scriptLogFile(storage: File, script: File): File {
        val stamp = java.text.SimpleDateFormat(
            "yyyyMMdd-HHmmss", java.util.Locale.US
        ).format(java.util.Date())
        return uniqueFile(
            outDirFor(storage, script.nameWithoutExtension),
            "script-$stamp.log"
        )
    }
}
