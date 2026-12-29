package com.anonymousx97.ophis.backup

import android.util.Base64
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.RamPolicy
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.module.ModuleEnvStore
import com.anonymousx97.ophis.module.ModuleLimits
import com.anonymousx97.ophis.module.ModuleOverride
import com.anonymousx97.ophis.module.ModuleOverridesStore
import com.anonymousx97.ophis.module.ModuleStore
import com.anonymousx97.ophis.task.ScheduledJob
import com.anonymousx97.ophis.task.TaskStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader

/**
 * Streaming backup inspector and restorer.
 *
 * Security invariants:
 * - Zero plaintext backup files are ever written to disk (`import.enc` stays AES-256-GCM encrypted).
 * - `applyRestore()` writes selected files to `stageDir` and collects prefs in RAM, verifying
 *   the GCM authentication tag **before** committing anything to `filesDir/python/` or prefs.
 * - Forces `global_paused = true` when restoring settings, plugins, or tasks.
 */
internal class BackupRestorer(
    private val pythonRoot: File,
    private val moduleStore: ModuleStore,
    private val envStore: ModuleEnvStore,
    private val overridesStore: ModuleOverridesStore,
    private val taskStore: TaskStore,
    private val commandManager: CommandManager,
    private val securityGuard: SecurityGuard,
    private val ramPolicy: RamPolicy,
    private val setDumpHelperEnabled: (Boolean) -> Unit,
    private val appVersionName: String,
    private val appVersionCode: Int
) {
    fun inspectAndPlan(encryptedFile: File, password: CharArray): BackupRestorePlan {
        val apkHashCache = HashMap<String, String?>()
        return BackupCrypto.decryptFromFile(encryptedFile, password) { plainIn ->
            val jr = StreamingJsonReader(BufferedReader(InputStreamReader(plainIn, Charsets.UTF_8), BackupCrypto.IO_CHUNK_BYTES))
            var schema = 0
            var createdAt = 0L
            var backupVer = ""
            var backupVerCode = 0
            val declaredScopes = LinkedHashSet<BackupScope>()
            val plannedFiles = ArrayList<PlannedFileEntry>()
            var envModules = 0
            var envKeys = 0
            var overrideCount = 0
            var taskCount = 0
            var hasSettings = false

            jr.readObject { key ->
                when (key) {
                    "schema" -> schema = jr.readInt()
                    "created_at" -> createdAt = jr.readLong()
                    "app_version" -> backupVer = jr.readString()
                    "app_version_code" -> backupVerCode = jr.readInt()
                    "scopes" -> jr.readStringList().forEach { BackupScope.fromId(it)?.let(declaredScopes::add) }
                    "files" -> jr.readObject { relPath ->
                        val entry = inspectFileEntry(jr, relPath, apkHashCache)
                        if (entry != null) {
                            plannedFiles.add(entry)
                            declaredScopes.add(entry.scope)
                        }
                    }
                    "env" -> {
                        jr.readObject { modId ->
                            var modHasKeys = false
                            jr.readObject { _ ->
                                jr.skipValue()
                                envKeys++
                                modHasKeys = true
                            }
                            if (modHasKeys && ModuleLimits.isValidModuleId(modId)) envModules++
                        }
                        if (envKeys > 0) declaredScopes.add(BackupScope.ENV)
                    }
                    "overrides" -> {
                        jr.readObject { _ ->
                            jr.skipValue()
                            overrideCount++
                        }
                        if (overrideCount > 0) declaredScopes.add(BackupScope.OVERRIDES)
                    }
                    "tasks_meta" -> {
                        jr.readArray {
                            jr.skipValue()
                            taskCount++
                        }
                        if (taskCount > 0) declaredScopes.add(BackupScope.TASKS_META)
                    }
                    "settings" -> {
                        jr.skipValue()
                        hasSettings = true
                        declaredScopes.add(BackupScope.SETTINGS)
                    }
                    else -> jr.skipValue()
                }
            }
            if (schema != 1) throw BackupException("Unsupported backup schema v$schema")
            BackupRestorePlan(
                schema = schema,
                createdAtMs = createdAt,
                backupAppVersion = backupVer,
                backupAppVersionCode = backupVerCode,
                currentAppVersion = appVersionName,
                currentAppVersionCode = appVersionCode,
                presentScopes = declaredScopes,
                files = plannedFiles,
                envModuleCount = envModules,
                envKeyCount = envKeys,
                overrideCount = overrideCount,
                taskJobCount = taskCount,
                hasSettings = hasSettings
            )
        }
    }

    fun applyRestore(
        encryptedFile: File,
        password: CharArray,
        selectedScopes: Set<BackupScope>,
        forceDivergedBundled: Boolean,
        stageDir: File
    ): BackupRestoreResult {
        if (stageDir.exists()) stageDir.deleteRecursively()
        stageDir.mkdirs()

        try {
            val apkHashCache = HashMap<String, String?>()
            val pending = BackupCrypto.decryptFromFile(encryptedFile, password) { plainIn ->
                val jr = StreamingJsonReader(BufferedReader(InputStreamReader(plainIn, Charsets.UTF_8), BackupCrypto.IO_CHUNK_BYTES))
                var schema = 0
                val stagedFiles = ArrayList<Pair<String, File>>()
                var skippedUpToDate = 0
                var skippedBundled = 0
                val warnings = ArrayList<String>()
                val envData = LinkedHashMap<String, LinkedHashMap<String, String>>()
                val overridesData = LinkedHashMap<String, ModuleOverride>()
                val tasksData = ArrayList<ScheduledJob>()
                var settingsObj: JSONObject? = null

                jr.readObject { key ->
                    when (key) {
                        "schema" -> schema = jr.readInt()
                        "files" -> jr.readObject { relPath ->
                            val scope = BackupScope.scopeForRelPath(relPath)
                            if (scope == null || scope !in selectedScopes || !BackupIo.isSafeRelativeBackupPath(relPath)) {
                                jr.skipValue()
                                return@readObject
                            }
                            val outcome = stageFileEntry(jr, relPath, scope, stageDir, forceDivergedBundled, apkHashCache)
                            when (outcome) {
                                is StageOutcome.Staged -> stagedFiles.add(relPath to outcome.tempFile)
                                StageOutcome.SkippedUpToDate -> skippedUpToDate++
                                StageOutcome.SkippedBundled -> skippedBundled++
                                is StageOutcome.Warning -> warnings.add(outcome.message)
                            }
                        }
                        "env" -> {
                            if (BackupScope.ENV !in selectedScopes) {
                                jr.skipValue()
                            } else {
                                jr.readObject { modId ->
                                    val modMap = LinkedHashMap<String, String>()
                                    jr.readObject { envKey ->
                                        val b64 = jr.readString()
                                        if (ModuleLimits.isValidModuleId(modId) && ModuleLimits.isValidEnvKey(envKey)) {
                                            try {
                                                val decoded = String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8)
                                                modMap[envKey] = decoded
                                            } catch (_: Exception) {
                                                warnings.add("Skipped invalid env value for $modId:$envKey")
                                            }
                                        }
                                    }
                                    if (modMap.isNotEmpty()) envData[modId] = modMap
                                }
                            }
                        }
                        "overrides" -> {
                            if (BackupScope.OVERRIDES !in selectedScopes) {
                                jr.skipValue()
                            } else {
                                jr.readObject { modId ->
                                    val obj = jr.readJsonObject()
                                    if (ModuleLimits.isValidModuleId(modId)) {
                                        parseOverride(obj)?.let { overridesData[modId] = it }
                                    }
                                }
                            }
                        }
                        "tasks_meta" -> {
                            if (BackupScope.TASKS_META !in selectedScopes) {
                                jr.skipValue()
                            } else {
                                jr.readArray {
                                    ScheduledJob.fromJson(jr.readJsonObject())?.let(tasksData::add)
                                }
                            }
                        }
                        "settings" -> {
                            if (BackupScope.SETTINGS !in selectedScopes) {
                                jr.skipValue()
                            } else {
                                settingsObj = jr.readJsonObject()
                            }
                        }
                        else -> jr.skipValue()
                    }
                }
                if (schema != 1) throw BackupException("Unsupported backup schema v$schema")
                PendingCommit(stagedFiles, skippedUpToDate, skippedBundled, envData, overridesData, tasksData, settingsObj, warnings)
            }

            // GCM tag is now verified — safe to commit staged files and preferences.
            var writtenFiles = 0
            for ((relPath, tempFile) in pending.stagedFiles) {
                val target = File(pythonRoot, relPath)
                if (!ModuleLimits.isPathConfined(pythonRoot, target)) continue
                target.parentFile?.mkdirs()
                val atomicTmp = File(target.parentFile, ".restore_${target.name}")
                tempFile.inputStream().use { ins ->
                    FileOutputStream(atomicTmp).use { outs -> BackupIo.copyChunked(ins, outs) }
                }
                if (!atomicTmp.renameTo(target)) {
                    target.delete()
                    if (!atomicTmp.renameTo(target)) {
                        atomicTmp.inputStream().use { ins ->
                            FileOutputStream(target).use { outs -> BackupIo.copyChunked(ins, outs) }
                        }
                        atomicTmp.delete()
                    }
                }
                writtenFiles++
            }

            var restoredEnvKeys = 0
            if (pending.envData.isNotEmpty()) {
                for ((modId, map) in pending.envData) {
                    for ((k, v) in map) {
                        if (envStore.set(modId, k, v)) {
                            restoredEnvKeys++
                        } else {
                            pending.warnings.add("Could not store env key $modId:$k (Keystore unavailable?)")
                        }
                    }
                }
            }

            var restoredOverrides = 0
            for ((modId, ov) in pending.overridesData) {
                overridesStore.setOverride(modId, ov)
                restoredOverrides++
            }

            var restoredTasks = 0
            for (job in pending.tasksData) {
                taskStore.put(job)
                restoredTasks++
            }

            val restoredSettings = pending.settingsObj != null
            pending.settingsObj?.let { obj ->
                BackupSettingsCodec.apply(obj, commandManager, securityGuard, ramPolicy, setDumpHelperEnabled)
            }

            val shouldPause = restoredSettings ||
                BackupScope.PLUGINS in selectedScopes ||
                BackupScope.TASKS in selectedScopes ||
                BackupScope.TASKS_META in selectedScopes
            if (shouldPause) {
                securityGuard.setPaused(true)
            }

            return BackupRestoreResult(
                writtenFiles = writtenFiles,
                skippedUpToDate = pending.skippedUpToDate,
                skippedBundled = pending.skippedBundled,
                restoredEnvKeys = restoredEnvKeys,
                restoredOverrides = restoredOverrides,
                restoredTasks = restoredTasks,
                restoredSettings = restoredSettings,
                globalPausedForced = shouldPause,
                warnings = pending.warnings
            )
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private fun inspectFileEntry(
        jr: StreamingJsonReader,
        relPath: String,
        apkHashCache: MutableMap<String, String?>
    ): PlannedFileEntry? {
        val scope = BackupScope.scopeForRelPath(relPath)
        if (scope == null || !BackupIo.isSafeRelativeBackupPath(relPath)) {
            jr.skipValue()
            return null
        }
        var backupSha: String? = null
        var bundledSha: String? = null
        var size = 0L
        jr.readObject { field ->
            when (field) {
                "sha256" -> backupSha = jr.readString()
                "bundled_sha256" -> bundledSha = jr.readNullableString()
                "size" -> size = jr.readLong()
                else -> jr.skipValue()
            }
        }
        val target = File(pythonRoot, relPath)
        val existsLocally = target.isFile && ModuleLimits.isPathConfined(pythonRoot, target)
        val diskSha = if (existsLocally) BackupIo.sha256File(target) else null
        val (status, localModified) = classifyFile(relPath, backupSha, bundledSha, diskSha, apkHashCache)
        return PlannedFileEntry(relPath, scope, status, existsLocally, localModified, size)
    }

    private fun stageFileEntry(
        jr: StreamingJsonReader,
        relPath: String,
        scope: BackupScope,
        stageDir: File,
        forceDivergedBundled: Boolean,
        apkHashCache: MutableMap<String, String?>
    ): StageOutcome {
        val tempFile = File(stageDir, relPath)
        tempFile.parentFile?.mkdirs()
        var actualSha = ""
        var expectedSha: String? = null
        var bundledSha: String? = null
        var hasNullByte = false

        jr.readObject { field ->
            when (field) {
                "b64" -> {
                    actualSha = FileOutputStream(tempFile).use { fos ->
                        jr.streamBase64String { bytes, len ->
                            if (scope != BackupScope.PACKAGES && !hasNullByte) {
                                for (i in 0 until len) {
                                    if (bytes[i] == 0.toByte()) {
                                        hasNullByte = true
                                        break
                                    }
                                }
                            }
                            fos.write(bytes, 0, len)
                        }.first
                    }
                }
                "sha256" -> expectedSha = jr.readString()
                "bundled_sha256" -> bundledSha = jr.readNullableString()
                else -> jr.skipValue()
            }
        }

        if (!tempFile.isFile || (expectedSha != null && actualSha != expectedSha)) {
            tempFile.delete()
            return StageOutcome.Warning("Hash mismatch for $relPath")
        }
        if (scope != BackupScope.PACKAGES && hasNullByte) {
            tempFile.delete()
            return StageOutcome.Warning("Rejected binary script $relPath")
        }
        val target = File(pythonRoot, relPath)
        val diskSha = if (target.isFile && ModuleLimits.isPathConfined(pythonRoot, target)) {
            BackupIo.sha256File(target)
        } else {
            null
        }
        val (status, _) = classifyFile(relPath, actualSha, bundledSha, diskSha, apkHashCache)
        return when (status) {
            BundledFileStatus.UP_TO_DATE -> {
                tempFile.delete()
                StageOutcome.SkippedUpToDate
            }
            BundledFileStatus.STOCK_VERSION_DIFF -> {
                tempFile.delete()
                StageOutcome.SkippedBundled
            }
            BundledFileStatus.CUSTOM_DIVERGED -> {
                if (forceDivergedBundled) {
                    StageOutcome.Staged(tempFile)
                } else {
                    tempFile.delete()
                    StageOutcome.SkippedBundled
                }
            }
            BundledFileStatus.USER_FILE, BundledFileStatus.CUSTOM_COMPATIBLE -> StageOutcome.Staged(tempFile)
        }
    }

    private fun classifyFile(
        relPath: String,
        backupSha: String?,
        backupBundledSha: String?,
        diskSha: String?,
        apkHashCache: MutableMap<String, String?>
    ): Pair<BundledFileStatus, Boolean> {
        if (diskSha != null && backupSha != null && diskSha == backupSha) {
            return BundledFileStatus.UP_TO_DATE to false
        }
        if (!moduleStore.isBundledRelPath(relPath)) {
            return BundledFileStatus.USER_FILE to (diskSha != null && diskSha != backupSha)
        }
        val currentApkSha = apkHashCache.getOrPut(relPath) { moduleStore.computeApkBundledHash(relPath) }
        val localModified = diskSha != null && currentApkSha != null && diskSha != currentApkSha
        if (backupSha != null && backupBundledSha != null && backupSha == backupBundledSha) {
            return if (currentApkSha != null && currentApkSha != backupSha) {
                BundledFileStatus.STOCK_VERSION_DIFF to localModified
            } else {
                BundledFileStatus.CUSTOM_COMPATIBLE to localModified
            }
        }
        return if (backupBundledSha != null && currentApkSha != null && backupBundledSha == currentApkSha) {
            BundledFileStatus.CUSTOM_COMPATIBLE to localModified
        } else {
            BundledFileStatus.CUSTOM_DIVERGED to localModified
        }
    }

    private fun parseOverride(obj: JSONObject): ModuleOverride? {
        val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.opt("enabled") as? Boolean else null
        val apps = obj.optJSONArray("apps")?.let { arr ->
            val set = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val pkg = arr.optString(i, "").trim()
                if (ModuleLimits.isValidPackageName(pkg)) set.add(pkg)
            }
            set
        }
        val triggers = obj.optJSONArray("triggers")?.let { arr ->
            val list = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val trig = arr.optString(i, "").trim()
                if (ModuleLimits.isValidTriggerPrefix(trig)) list.add(trig)
                if (list.size >= ModuleLimits.MAX_TRIGGERS) break
            }
            list.toList()
        }
        return ModuleOverride(enabled, apps, triggers).takeUnless { it.isEmpty() }
    }

    private sealed class StageOutcome {
        data class Staged(val tempFile: File) : StageOutcome()
        object SkippedUpToDate : StageOutcome()
        object SkippedBundled : StageOutcome()
        data class Warning(val message: String) : StageOutcome()
    }

    private data class PendingCommit(
        val stagedFiles: List<Pair<String, File>>,
        val skippedUpToDate: Int,
        val skippedBundled: Int,
        val envData: Map<String, Map<String, String>>,
        val overridesData: Map<String, ModuleOverride>,
        val tasksData: List<ScheduledJob>,
        val settingsObj: JSONObject?,
        val warnings: MutableList<String>
    )
}
