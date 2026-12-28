package com.anonymousx97.ophis.py

import java.io.File

internal data class InstalledPackage(
    val id: String,
    val name: String,
    val version: String,
    val sizeBytes: Long,
    val entryPaths: List<String>,
    val dependencies: List<String> = emptyList()
)

/** Scans and safely deletes pure-Python packages strictly confined inside `packagesDir`. */
internal object PythonPackages {

    fun listInstalled(packagesDir: File): List<InstalledPackage> {
        val base = packagesDir.canonicalFile
        val entries = base.listFiles() ?: return emptyList()
        val distInfos = entries
            .filter { it.isDirectory && it.name.endsWith(".dist-info") }
            .sortedBy { it.name.lowercase() }
        if (distInfos.isNotEmpty()) {
            return distInfos.map { dist -> parseDistInfo(base, dist) }
        }
        return entries
            .filter { !it.name.startsWith(".") && !it.name.startsWith("_") }
            .filter { it.isDirectory || it.name.endsWith(".py") }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                InstalledPackage(
                    id = file.name,
                    name = if (file.isFile) file.name.removeSuffix(".py") else file.name,
                    version = "",
                    sizeBytes = dirSizeBytes(file),
                    entryPaths = listOf(file.name)
                )
            }
    }

    fun delete(packagesDir: File, targets: List<InstalledPackage>): Int {
        if (targets.isEmpty()) return 0
        val base = packagesDir.canonicalFile
        val basePrefix = base.path + File.separator
        var deletedCount = 0
        for (pkg in targets) {
            var removedAny = false
            for (rel in pkg.entryPaths) {
                val target = try {
                    File(base, rel).canonicalFile
                } catch (_: Exception) {
                    continue
                }
                if (!target.path.startsWith(basePrefix)) continue
                if (target.exists() && target.deleteRecursively()) {
                    removedAny = true
                }
            }
            if (removedAny) deletedCount++
        }
        return deletedCount
    }

    private fun parseDistInfo(base: File, distDir: File): InstalledPackage {
        val basePrefix = base.path + File.separator
        val fallback = distDir.name.removeSuffix(".dist-info")
        var name = fallback.substringBeforeLast('-', fallback)
        var version = fallback.substringAfterLast('-', "")
        if (name == fallback) version = ""

        val dependencies = LinkedHashSet<String>()
        val metaFile = File(distDir, "METADATA")
        if (metaFile.isFile) {
            try {
                metaFile.useLines { lines ->
                    for (line in lines.take(160)) {
                        if (line.isBlank()) break
                        when {
                            line.startsWith("Name:", ignoreCase = true) ->
                                name = line.substringAfter(':').trim().ifEmpty { name }
                            line.startsWith("Version:", ignoreCase = true) ->
                                version = line.substringAfter(':').trim().ifEmpty { version }
                            line.startsWith("Requires-Dist:", ignoreCase = true) -> {
                                val dep = parseRequiresDistName(line.substringAfter(':').trim())
                                if (dep != null) dependencies.add(dep)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        val paths = LinkedHashSet<String>().apply { add(distDir.name) }
        var sizeBytes = 0L
        val recordFile = File(distDir, "RECORD")
        if (recordFile.isFile) {
            try {
                recordFile.useLines { lines ->
                    for (line in lines) {
                        val rel = line.substringBefore(',').trim()
                        if (rel.isEmpty() || rel.startsWith("..")) continue
                        val target = File(base, rel).canonicalFile
                        if (!target.path.startsWith(basePrefix) || !target.exists()) continue
                        paths.add(rel)
                        if (target.isFile) sizeBytes += target.length()
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (sizeBytes == 0L) sizeBytes = dirSizeBytes(distDir)

        return InstalledPackage(
            id = distDir.name,
            name = name,
            version = version,
            sizeBytes = sizeBytes,
            entryPaths = paths.toList(),
            dependencies = dependencies.toList()
        )
    }

    private fun parseRequiresDistName(raw: String): String? {
        val marker = raw.substringAfter(';', "").lowercase()
        if (marker.contains("extra ==") || marker.contains("extra==")) return null
        val depName = raw.substringBefore(';')
            .substringBefore('[')
            .substringBefore(' ')
            .substringBefore('(')
            .substringBefore('>')
            .substringBefore('<')
            .substringBefore('=')
            .substringBefore('~')
            .substringBefore('!')
            .trim()
            .lowercase()
            .replace(Regex("[-_.]+"), "-")
        return depName.takeIf { it.isNotEmpty() }
    }

    private fun dirSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
