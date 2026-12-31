package com.example.util

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Full breakdown of Agnite RT app-private storage across `filesDir`, `noBackupFilesDir`,
 * `cacheDir`, and Room databases so users can see why Android/MIUI "User data" grew multi-GB
 * and reclaim space with one tap without losing chats or character cards.
 */
data class StorageBreakdown(
    val engineCacheBytes: Long = 0L,
    val engineCacheFolderCount: Int = 0,
    val npuArtifactsBytes: Long = 0L,
    val listeningModelsBytes: Long = 0L,
    val listeningModelCount: Int = 0,
    val orphanAndTempBytes: Long = 0L,
    val mainModelBytes: Long = 0L,
    val mainModelCount: Int = 0,
    val neuralTtsBytes: Long = 0L,
    val attachmentsAndAvatarsBytes: Long = 0L,
    val databaseBytes: Long = 0L
) {
    /**
     * Bytes safe to wipe with one tap without removing the active chat model,
     * character cards, or chat transcripts.
     */
    val reclaimableSafeBytes: Long
        get() = engineCacheBytes + npuArtifactsBytes + orphanAndTempBytes

    /**
     * Total bytes inside app-private User Data + Cache.
     */
    val totalBytes: Long
        get() = engineCacheBytes +
            npuArtifactsBytes +
            listeningModelsBytes +
            orphanAndTempBytes +
            mainModelBytes +
            neuralTtsBytes +
            attachmentsAndAvatarsBytes +
            databaseBytes
}

data class StorageCleanupResult(
    val bytesFreed: Long,
    val itemsDeleted: Int,
    val breakdown: StorageBreakdown
)

object StorageCleanupManager {

    private const val DIR_MODELS = "models"
    private const val DIR_CACHE = "litertlm_cache"
    private const val DIR_NPU_SECTIONS = "npu_sections"
    private const val DIR_NPU_DISPATCH = "npu_dispatch"
    private const val DIR_NEURAL_TTS = "neural_tts"
    private const val DIR_ATTACHMENTS = "attachments"
    private const val DIR_CHARACTER_AVATARS = "character_avatars"
    private const val DIR_TRANSCRIBE_CHUNKS = "transcribe_chunks"

    fun scan(
        context: Context,
        activeMainModelPath: String? = null,
        activeListeningModelPath: String? = null
    ): StorageBreakdown {
        val filesDir = context.filesDir
        val noBackupDir = context.noBackupFilesDir
        val cacheDir = context.cacheDir

        // 1. Compiled LiteRT-LM caches (noBackupFilesDir/litertlm_cache + legacy cacheDir/litertlm_cache)
        val engineCacheDir = File(noBackupDir, DIR_CACHE)
        val legacyCacheDir = File(cacheDir, DIR_CACHE)
        val cacheFolders = engineCacheDir.listFiles()?.count { it.isDirectory } ?: 0
        val engineCacheBytes = dirSizeBytes(engineCacheDir) + dirSizeBytes(legacyCacheDir)

        // 2. NPU staged sections, dispatch libs, and logs
        val npuSectionsBytes = dirSizeBytes(File(filesDir, DIR_NPU_SECTIONS))
        val npuDispatchBytes = dirSizeBytes(File(filesDir, DIR_NPU_DISPATCH))
        val npuLogFilesBytes = filesDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("npu_") }
            ?.sumOf { it.length() } ?: 0L
        val npuArtifactsBytes = npuSectionsBytes + npuDispatchBytes + npuLogFilesBytes

        // 3. Models directory: active main .litertlm vs asr_* listening models vs stale .part/duplicates
        val modelsDir = File(filesDir, DIR_MODELS)
        var mainModelBytes = 0L
        var mainModelCount = 0
        var listeningBytes = 0L
        var listeningCount = 0
        var orphanModelBytes = 0L

        val modelFiles = modelsDir.listFiles()?.toList().orEmpty()
        val resolvedActiveMain = activeMainModelPath?.takeIf { File(it).isFile }
            ?: modelFiles
                .filter { isValidMainModelFile(it) }
                .maxByOrNull { it.lastModified() }
                ?.absolutePath

        for (entry in modelFiles) {
            if (entry.isDirectory) {
                orphanModelBytes += dirSizeBytes(entry)
                continue
            }
            val size = entry.length()
            val name = entry.name
            when {
                name.endsWith(".part", ignoreCase = true) ||
                    name.endsWith(".tmp", ignoreCase = true) ||
                    !name.lowercase(Locale.ROOT).endsWith(".litertlm") -> {
                    orphanModelBytes += size
                }
                name.startsWith("asr_") -> {
                    listeningBytes += size
                    listeningCount++
                }
                resolvedActiveMain != null && entry.absolutePath == resolvedActiveMain -> {
                    mainModelBytes += size
                    mainModelCount++
                }
                resolvedActiveMain == null && activeListeningModelPath != entry.absolutePath -> {
                    // Fallback if no resolved path matched yet
                    mainModelBytes += size
                    mainModelCount++
                }
                else -> {
                    orphanModelBytes += size
                }
            }
        }

        // 4. Temp files, chunks, and Android cacheDir (excluding legacyCacheDir already counted)
        val transcribeChunksBytes = dirSizeBytes(File(filesDir, DIR_TRANSCRIBE_CHUNKS))
        val neuralTmpBytes = dirSizeBytes(File(File(filesDir, DIR_NEURAL_TTS), "tmp"))
        val otherAppCacheBytes = (dirSizeBytes(cacheDir) - dirSizeBytes(legacyCacheDir)).coerceAtLeast(0L)
        val orphanAndTempBytes = orphanModelBytes + transcribeChunksBytes + neuralTmpBytes + otherAppCacheBytes

        // 5. Installed neural TTS voice packs (excluding tmp/)
        val neuralRoot = File(filesDir, DIR_NEURAL_TTS)
        val neuralTtsBytes = (dirSizeBytes(neuralRoot) - neuralTmpBytes).coerceAtLeast(0L)

        // 6. Attachments & Avatars
        val attachmentsBytes = dirSizeBytes(File(filesDir, DIR_ATTACHMENTS))
        val avatarsBytes = dirSizeBytes(File(filesDir, DIR_CHARACTER_AVATARS))

        // 7. Room database files
        val dbFile = context.getDatabasePath("edge_tune.db")
        val dbWal = File(dbFile.absolutePath + "-wal")
        val dbShm = File(dbFile.absolutePath + "-shm")
        val databaseBytes = (if (dbFile.isFile) dbFile.length() else 0L) +
            (if (dbWal.isFile) dbWal.length() else 0L) +
            (if (dbShm.isFile) dbShm.length() else 0L)

        return StorageBreakdown(
            engineCacheBytes = engineCacheBytes,
            engineCacheFolderCount = cacheFolders,
            npuArtifactsBytes = npuArtifactsBytes,
            listeningModelsBytes = listeningBytes,
            listeningModelCount = listeningCount,
            orphanAndTempBytes = orphanAndTempBytes,
            mainModelBytes = mainModelBytes,
            mainModelCount = mainModelCount,
            neuralTtsBytes = neuralTtsBytes,
            attachmentsAndAvatarsBytes = attachmentsBytes + avatarsBytes,
            databaseBytes = databaseBytes
        )
    }

    /**
     * Safely deletes all multi-GB compiled LiteRT-LM engine caches, NPU sections/dispatch artifacts,
     * orphan `.part` or duplicate `.litertlm` files, audio chunks, and temp caches.
     * Preserves the active main chat `.litertlm`, active listening model, Room DB chats, and character cards.
     */
    fun cleanHeavyCachesAndJunk(
        context: Context,
        activeMainModelPath: String? = null,
        activeListeningModelPath: String? = null
    ): StorageCleanupResult {
        var freed = 0L
        var deleted = 0

        val filesDir = context.filesDir
        val noBackupDir = context.noBackupFilesDir
        val cacheDir = context.cacheDir

        // 1. Wipe LiteRT-LM compiled cache directories (biggest User data bloat)
        listOf(
            File(noBackupDir, DIR_CACHE),
            File(cacheDir, DIR_CACHE)
        ).forEach { dir ->
            val (f, d) = clearDirContents(dir)
            freed += f
            deleted += d
        }

        // 2. Wipe NPU artifacts & logs
        listOf(
            File(filesDir, DIR_NPU_SECTIONS),
            File(filesDir, DIR_NPU_DISPATCH)
        ).forEach { dir ->
            val (f, d) = deleteDirRecursivelyCounted(dir)
            freed += f
            deleted += d
        }
        filesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("npu_")) {
                val len = f.length()
                if (f.delete()) {
                    freed += len
                    deleted++
                }
            }
        }

        // 3. Clean stale .part / duplicate / orphan files inside models/ while preserving active models
        val modelsDir = File(filesDir, DIR_MODELS)
        val modelFiles = modelsDir.listFiles()?.toList().orEmpty()
        val resolvedActiveMain = activeMainModelPath?.takeIf { File(it).isFile }
            ?: modelFiles
                .filter { isValidMainModelFile(it) }
                .maxByOrNull { it.lastModified() }
                ?.absolutePath
        val resolvedActiveListening = activeListeningModelPath?.takeIf { File(it).isFile }
            ?: modelFiles
                .filter { isValidListeningModelFile(it) }
                .maxByOrNull { it.lastModified() }
                ?.absolutePath

        for (entry in modelFiles) {
            val abs = entry.absolutePath
            val keep = entry.isFile &&
                ((resolvedActiveMain != null && abs == resolvedActiveMain) ||
                    (resolvedActiveListening != null && abs == resolvedActiveListening)) &&
                !entry.name.endsWith(".part", ignoreCase = true)
            if (!keep) {
                val (f, d) = deleteEntryRecursivelyCounted(entry)
                freed += f
                deleted += d
            }
        }

        // 4. Clean transient transcribe chunks, neural TTS temp files, and Android cacheDir
        listOf(
            File(filesDir, DIR_TRANSCRIBE_CHUNKS),
            File(File(filesDir, DIR_NEURAL_TTS), "tmp"),
            cacheDir
        ).forEach { dir ->
            val (f, d) = clearDirContents(dir)
            freed += f
            deleted += d
        }

        return StorageCleanupResult(
            bytesFreed = freed,
            itemsDeleted = deleted,
            breakdown = scan(context, resolvedActiveMain, resolvedActiveListening)
        )
    }

    fun clearListeningModels(
        context: Context,
        activeMainModelPath: String? = null
    ): StorageCleanupResult {
        var freed = 0L
        var deleted = 0
        val modelsDir = File(context.filesDir, DIR_MODELS)
        modelsDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("asr_")) {
                val (b, c) = deleteEntryRecursivelyCounted(f)
                freed += b
                deleted += c
            }
        }
        return StorageCleanupResult(
            bytesFreed = freed,
            itemsDeleted = deleted,
            breakdown = scan(context, activeMainModelPath, null)
        )
    }

    fun clearAttachments(
        context: Context,
        activeMainModelPath: String? = null,
        activeListeningModelPath: String? = null
    ): StorageCleanupResult {
        val (freed, deleted) = clearDirContents(File(context.filesDir, DIR_ATTACHMENTS))
        return StorageCleanupResult(
            bytesFreed = freed,
            itemsDeleted = deleted,
            breakdown = scan(context, activeMainModelPath, activeListeningModelPath)
        )
    }

    fun clearAllModels(context: Context): StorageCleanupResult {
        val (freedModels, deletedModels) = clearDirContents(File(context.filesDir, DIR_MODELS))
        val (freedCache, deletedCache) = clearDirContents(File(context.noBackupFilesDir, DIR_CACHE))
        return StorageCleanupResult(
            bytesFreed = freedModels + freedCache,
            itemsDeleted = deletedModels + deletedCache,
            breakdown = scan(context, null, null)
        )
    }

    fun isValidMainModelFile(file: File): Boolean =
        file.isFile &&
            file.length() > 1024L &&
            !file.name.startsWith("asr_") &&
            !file.name.endsWith(".part", ignoreCase = true) &&
            !file.name.endsWith(".tmp", ignoreCase = true) &&
            file.name.lowercase(Locale.ROOT).endsWith(".litertlm")

    fun isValidListeningModelFile(file: File): Boolean =
        file.isFile &&
            file.length() > 1024L &&
            file.name.startsWith("asr_") &&
            !file.name.endsWith(".part", ignoreCase = true) &&
            file.name.lowercase(Locale.ROOT).endsWith(".litertlm")

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", safe / 1_073_741_824.0)
            safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private fun clearDirContents(dir: File): Pair<Long, Int> {
        if (!dir.exists() || !dir.isDirectory) return 0L to 0
        var freed = 0L
        var count = 0
        dir.listFiles()?.forEach { child ->
            val (f, c) = deleteEntryRecursivelyCounted(child)
            freed += f
            count += c
        }
        return freed to count
    }

    private fun deleteDirRecursivelyCounted(dir: File): Pair<Long, Int> {
        if (!dir.exists()) return 0L to 0
        return deleteEntryRecursivelyCounted(dir)
    }

    private fun deleteEntryRecursivelyCounted(entry: File): Pair<Long, Int> {
        if (!entry.exists()) return 0L to 0
        var bytes = 0L
        var files = 0
        entry.walkBottomUp().forEach { item ->
            val len = if (item.isFile) item.length() else 0L
            if (item.delete()) {
                if (len > 0L) {
                    bytes += len
                    files++
                }
            }
        }
        return bytes to files
    }
}
