package com.anonymousx97.ophis.backup

import android.util.Base64
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.RamPolicy
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.module.ModuleEnvStore
import com.anonymousx97.ophis.module.ModuleLimits
import com.anonymousx97.ophis.module.ModuleOverridesStore
import com.anonymousx97.ophis.module.ModuleStore
import com.anonymousx97.ophis.task.TaskStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter

/**
 * Streams selected Ophis scopes into an encrypted `.json.aes` staging file under
 * `noBackupFilesDir/backup_tmp/` with constant ~64 KB memory usage.
 */
internal class BackupExporter(
    private val pythonRoot: File,
    private val moduleStore: ModuleStore,
    private val envStore: ModuleEnvStore,
    private val overridesStore: ModuleOverridesStore,
    private val taskStore: TaskStore,
    private val commandManager: CommandManager,
    private val securityGuard: SecurityGuard,
    private val ramPolicy: RamPolicy,
    private val isDumpHelperEnabled: () -> Boolean,
    private val appVersionName: String,
    private val appVersionCode: Int
) {
    fun exportToFile(
        outputFile: File,
        scopes: Set<BackupScope>,
        password: CharArray,
        iterations: Int = BackupCrypto.DEFAULT_ITERATIONS
    ): BackupExportResult {
        val fileScopes = scopes.filter {
            it in setOf(
                BackupScope.PLUGINS,
                BackupScope.ADAPTERS,
                BackupScope.TASKS,
                BackupScope.BUILTINS,
                BackupScope.SDK,
                BackupScope.PACKAGES
            )
        }
        val bundledHashes = moduleStore.readBundledHashesSnapshot()
        var fileCount = 0
        var envModuleCount = 0
        var envKeyCount = 0
        var overrideCount = 0
        var taskJobCount = 0
        val includeSettings = BackupScope.SETTINGS in scopes

        BackupCrypto.encryptToFile(outputFile, password, iterations) { plainOut ->
            val writer = BufferedWriter(OutputStreamWriter(plainOut, Charsets.UTF_8), BackupCrypto.IO_CHUNK_BYTES)
            writer.write("{\"schema\":1")
            writer.write(",\"created_at\":${System.currentTimeMillis()}")
            writer.write(",\"app_version\":")
            BackupIo.writeJsonString(writer, appVersionName)
            writer.write(",\"app_version_code\":$appVersionCode")
            writer.write(",\"scopes\":[")
            scopes.sortedBy { it.ordinal }.forEachIndexed { idx, s ->
                if (idx > 0) writer.write(','.code)
                BackupIo.writeJsonString(writer, s.id)
            }
            writer.write(']'.code)

            // Files
            writer.write(",\"files\":{")
            var firstFile = true
            for (scope in fileScopes) {
                val subDir = File(pythonRoot, scope.id)
                if (!subDir.isDirectory) continue
                val files = collectFilesSorted(subDir)
                for (file in files) {
                    if (!ModuleLimits.isPathConfined(subDir, file)) continue
                    val relPath = "${scope.id}/${file.relativeTo(subDir).invariantSeparatorsPath}"
                    if (!BackupIo.isSafeRelativeBackupPath(relPath)) continue
                    val bundledHash = if (moduleStore.isBundledRelPath(relPath)) {
                        bundledHashes[relPath] ?: moduleStore.computeApkBundledHash(relPath)
                    } else {
                        null
                    }
                    if (!firstFile) writer.write(','.code)
                    firstFile = false
                    BackupIo.writeJsonString(writer, relPath)
                    writer.write(":{\"b64\":\"")
                    val (sha256, sizeBytes) = file.inputStream().use { ins ->
                        BackupIo.streamBase64AndHash(ins, writer)
                    }
                    writer.write("\",\"sha256\":")
                    BackupIo.writeJsonString(writer, sha256)
                    writer.write(",\"size\":$sizeBytes")
                    if (bundledHash != null) {
                        writer.write(",\"bundled_sha256\":")
                        BackupIo.writeJsonString(writer, bundledHash)
                    }
                    writer.write('}'.code)
                    fileCount++
                }
            }
            writer.write('}'.code)

            // Env secrets (decrypted in RAM from AndroidKeyStore, re-encrypted inside backup envelope)
            if (BackupScope.ENV in scopes) {
                writer.write(",\"env\":{")
                var firstMod = true
                for (modId in envStore.listAllModuleIds()) {
                    val keys = envStore.listKeys(modId)
                    if (keys.isEmpty()) continue
                    val pairs = ArrayList<Pair<String, String>>(keys.size)
                    for (k in keys) {
                        val value = envStore.get(modId, k) ?: continue
                        pairs.add(k to Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    }
                    if (pairs.isEmpty()) continue
                    if (!firstMod) writer.write(','.code)
                    firstMod = false
                    BackupIo.writeJsonString(writer, modId)
                    writer.write(":{")
                    pairs.forEachIndexed { idx, (k, b64) ->
                        if (idx > 0) writer.write(','.code)
                        BackupIo.writeJsonString(writer, k)
                        writer.write(':'.code)
                        BackupIo.writeJsonString(writer, b64)
                    }
                    writer.write('}'.code)
                    envModuleCount++
                    envKeyCount += pairs.size
                }
                writer.write('}'.code)
            }

            // Module overrides
            if (BackupScope.OVERRIDES in scopes) {
                writer.write(",\"overrides\":{")
                var firstOv = true
                for (modId in overridesStore.listAllOverrideIds()) {
                    val ov = overridesStore.getOverride(modId) ?: continue
                    val ovObj = JSONObject()
                    ov.enabled?.let { ovObj.put("enabled", it) }
                    ov.apps?.let { ovObj.put("apps", JSONArray(it.sorted())) }
                    ov.triggers?.let { ovObj.put("triggers", JSONArray(it)) }
                    if (ovObj.length() == 0) continue
                    if (!firstOv) writer.write(','.code)
                    firstOv = false
                    BackupIo.writeJsonString(writer, modId)
                    writer.write(':'.code)
                    writer.write(ovObj.toString())
                    overrideCount++
                }
                writer.write('}'.code)
            }

            // Task schedules & triggers metadata
            if (BackupScope.TASKS_META in scopes) {
                writer.write(",\"tasks_meta\":[")
                val jobs = taskStore.list()
                jobs.forEachIndexed { idx, job ->
                    if (idx > 0) writer.write(','.code)
                    writer.write(job.toJson().toString())
                    taskJobCount++
                }
                writer.write(']'.code)
            }

            // Settings
            if (includeSettings) {
                val settingsObj = BackupSettingsCodec.snapshot(
                    commandManager = commandManager,
                    securityGuard = securityGuard,
                    ramPolicy = ramPolicy,
                    dumpHelperEnabled = isDumpHelperEnabled()
                )
                writer.write(",\"settings\":")
                writer.write(settingsObj.toString())
            }

            writer.write('}'.code)
            writer.flush()
        }

        return BackupExportResult(
            fileCount = fileCount,
            envModuleCount = envModuleCount,
            envKeyCount = envKeyCount,
            overrideCount = overrideCount,
            taskJobCount = taskJobCount,
            includedSettings = includeSettings,
            encryptedBytes = outputFile.length()
        )
    }

    private fun collectFilesSorted(root: File): List<File> {
        val out = ArrayList<File>()
        fun walk(dir: File) {
            val entries = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
            for (entry in entries) {
                if (entry.name == "__pycache__") continue
                if (entry.isDirectory) {
                    walk(entry)
                } else if (entry.isFile) {
                    out.add(entry)
                }
            }
        }
        walk(root)
        return out
    }
}
