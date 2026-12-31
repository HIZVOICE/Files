package com.hizvoice.filemanger.heavy

import java.io.File

/**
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
     * Most recent existing project for [image] (new home
     * first, legacy Download/FilesKitchen second), or null.
     */
    fun latestProjectFor(storage: File, image: File): File? {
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
                            Regex(
                                Regex.escape(base) + "-\\d+"
                            )
                        )) &&
                    File(it, "kitchen.txt").isFile
            }?.let { candidates += it }
        }
        return candidates.maxByOrNull { it.lastModified() }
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
