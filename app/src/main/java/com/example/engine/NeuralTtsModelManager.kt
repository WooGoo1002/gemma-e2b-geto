package com.example.engine

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

enum class KokoroPackVariant(
    val displayLabel: String,
    val shortLabel: String,
    val isFastEngine: Boolean
) {
    KITTEN_NANO_V0_8("KittenTTS Nano Fast", "Fast (30 MB • 8 voices)", true),
    MULTI_LANG_V1_0("Kokoro-82M Multi-Lang v1.0", "Studio (126 MB • 54 voices)", false),
    EN_V0_19("Kokoro-82M English v0.19", "English (99 MB • 11 voices)", false)
}

data class InstalledKokoroPack(
    val dir: File,
    val modelFile: File,
    val voicesFile: File,
    val tokensFile: File,
    val espeakDataDir: File?,
    val dictDir: File?,
    val lexiconCsv: String,
    val ruleFstsCsv: String,
    val variant: KokoroPackVariant,
    val sizeBytes: Long
) {
    val estimatedVoiceCount: Int
        get() = when (variant) {
            KokoroPackVariant.KITTEN_NANO_V0_8 -> 8
            KokoroPackVariant.MULTI_LANG_V1_0 -> 54
            KokoroPackVariant.EN_V0_19 -> 11
        }
}

sealed interface NeuralPackState {
    data object NotInstalled : NeuralPackState

    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val packLabel: String
    ) : NeuralPackState {
        val progressFraction: Float
            get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class Extracting(
        val filesExtracted: Int,
        val currentFile: String
    ) : NeuralPackState

    data class Ready(
        val pack: InstalledKokoroPack
    ) : NeuralPackState

    data class Error(
        val message: String
    ) : NeuralPackState
}

/**
 * Manages the offline Kokoro-82M INT8 neural voice pack stored inside app-private filesDir:
 * - One-tap HTTPS download of the official Sherpa-ONNX Kokoro-82M archive (~126 MB, 54 voices).
 * - Offline "Put File" import via zero-permission SAF OpenDocument (.tar.bz2, .tar.gz, .tar, .zip).
 * - Safe path-traversal-guarded extraction that flattens a single top-level archive folder.
 * - Clean removal to reclaim device storage.
 */
class NeuralTtsModelManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val rootDir = File(context.filesDir, "neural_tts")
    private val kokoroDir = File(rootDir, "kokoro")
    private val tempDir = File(rootDir, "tmp")

    private val _state = MutableStateFlow<NeuralPackState>(NeuralPackState.NotInstalled)
    val state: StateFlow<NeuralPackState> = _state.asStateFlow()

    private var activeJob: Job? = null

    init {
        refreshInstalledState()
    }

    fun refreshInstalledState(): InstalledKokoroPack? {
        val pack = inspectInstalledPack(kokoroDir)
        _state.value = if (pack != null) NeuralPackState.Ready(pack) else NeuralPackState.NotInstalled
        return pack
    }

    fun startDownload(target: KokoroPackVariant = KokoroPackVariant.KITTEN_NANO_V0_8) {
        if (activeJob?.isActive == true) return
        val (url, expectedBytes, label) = when (target) {
            KokoroPackVariant.KITTEN_NANO_V0_8 -> Triple(
                KITTEN_NANO_INT8_URL,
                EXPECTED_KITTEN_BYTES,
                KITTEN_PACK_LABEL
            )
            else -> Triple(
                KOKORO_MULTI_LANG_INT8_URL,
                EXPECTED_DOWNLOAD_BYTES,
                PACK_LABEL
            )
        }
        activeJob = scope.launch(Dispatchers.IO) {
            tempDir.mkdirs()
            val archiveFile = File(tempDir, "neural-download.tar.bz2")
            try {
                if (archiveFile.exists()) archiveFile.delete()
                _state.value = NeuralPackState.Downloading(0L, expectedBytes, label)

                downloadWithRedirects(url, archiveFile) { downloaded, total ->
                    _state.value = NeuralPackState.Downloading(
                        bytesDownloaded = downloaded,
                        totalBytes = if (total > 0L) total else expectedBytes,
                        packLabel = label
                    )
                }

                installFromLocalArchive(archiveFile, archiveFile.name)
            } catch (_: CancellationException) {
                if (archiveFile.exists()) archiveFile.delete()
                refreshInstalledState()
            } catch (t: Throwable) {
                if (archiveFile.exists()) archiveFile.delete()
                _state.value = NeuralPackState.Error(
                    t.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not download the neural voice pack. Check your connection or use Put File."
                )
            }
        }
    }

    fun importFromUri(uri: Uri) {
        if (activeJob?.isActive == true) return
        activeJob = scope.launch(Dispatchers.IO) {
            tempDir.mkdirs()
            val stagingFile = File(tempDir, "kokoro-import.bin")
            try {
                if (stagingFile.exists()) stagingFile.delete()
                _state.value = NeuralPackState.Extracting(0, "Reading selected archive…")
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open the selected file.")
                input.use { src ->
                    FileOutputStream(stagingFile).use { dst ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            if (!isActive) throw CancellationException()
                            val n = src.read(buffer)
                            if (n <= 0) break
                            dst.write(buffer, 0, n)
                            total += n
                            if (total % (4 * 1024 * 1024) < buffer.size) {
                                _state.value = NeuralPackState.Extracting(
                                    0,
                                    "Copying archive (${total / (1024 * 1024)} MB)…"
                                )
                            }
                        }
                    }
                }
                installFromLocalArchive(stagingFile, uri.lastPathSegment.orEmpty())
            } catch (_: CancellationException) {
                if (stagingFile.exists()) stagingFile.delete()
                refreshInstalledState()
            } catch (t: Throwable) {
                if (stagingFile.exists()) stagingFile.delete()
                _state.value = NeuralPackState.Error(
                    t.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not import voice pack. Expected kokoro-int8-multi-lang-v1_0.tar.bz2 or .zip."
                )
            }
        }
    }

    fun cancelActiveTask() {
        activeJob?.cancel()
        activeJob = null
    }

    fun deletePack(onDeleted: () -> Unit = {}) {
        cancelActiveTask()
        scope.launch(Dispatchers.IO) {
            onDeleted()
            runCatching { kokoroDir.deleteRecursively() }
            runCatching { tempDir.deleteRecursively() }
            _state.value = NeuralPackState.NotInstalled
        }
    }

    private suspend fun installFromLocalArchive(archiveFile: File, hintName: String) {
        val stagingExtract = File(tempDir, "extract_${System.currentTimeMillis()}")
        try {
            stagingExtract.mkdirs()
            extractArchiveSafely(
                archiveFile = archiveFile,
                destDir = stagingExtract,
                hintName = hintName,
                onProgress = { count, name ->
                    _state.value = NeuralPackState.Extracting(count, name)
                }
            )

            // Flatten single top-level directory (e.g. kokoro-int8-multi-lang-v1_0/...)
            val extractedRoot = findKokoroPackRoot(stagingExtract)
                ?: error("Archive does not contain a valid Kokoro pack (missing model.onnx / voices.bin / tokens.txt).")

            val validated = inspectInstalledPack(extractedRoot)
                ?: error("Voice pack is incomplete (expected model.int8.onnx or model.onnx, voices.bin, tokens.txt).")

            val oldBackup = File(rootDir, "kokoro_old_${System.currentTimeMillis()}")
            if (kokoroDir.exists()) {
                kokoroDir.renameTo(oldBackup)
            }
            if (!extractedRoot.renameTo(kokoroDir)) {
                // Fallback copy if rename across paths fails
                extractedRoot.copyRecursively(kokoroDir, overwrite = true)
            }
            runCatching { oldBackup.deleteRecursively() }
            runCatching { stagingExtract.deleteRecursively() }
            runCatching { archiveFile.delete() }

            val finalPack = inspectInstalledPack(kokoroDir)
                ?: error("Failed to finalize installed voice pack (expected ${validated.modelFile.name}).")
            _state.value = NeuralPackState.Ready(finalPack)
        } catch (t: Throwable) {
            runCatching { stagingExtract.deleteRecursively() }
            runCatching { archiveFile.delete() }
            throw t
        }
    }

    private suspend fun downloadWithRedirects(
        startUrl: String,
        outputFile: File,
        onProgress: (Long, Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var currentUrl = startUrl
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (true) {
                if (!isActive) throw CancellationException()
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "AgniteRT-Android/1.0")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val next = conn.getHeaderField("Location")
                        ?: error("Download redirect missing Location header.")
                    conn.disconnect()
                    redirects++
                    if (redirects > 8) error("Too many redirects while downloading voice pack.")
                    currentUrl = if (next.startsWith("http")) next else URL(URL(currentUrl), next).toString()
                    continue
                }
                if (code !in 200..299) {
                    error("Download failed (HTTP $code).")
                }
                break
            }

            val totalBytes = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(outputFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastEmitMs = 0L
                    while (true) {
                        if (!isActive) throw CancellationException()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 120L || (totalBytes > 0 && downloaded >= totalBytes)) {
                            lastEmitMs = now
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    if (downloaded < 1_000_000L) {
                        error("Downloaded file looks too small (${downloaded / 1024} KB). Please try again.")
                    }
                    onProgress(downloaded, totalBytes)
                }
            }
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun extractArchiveSafely(
        archiveFile: File,
        destDir: File,
        hintName: String,
        onProgress: (Int, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val header = ByteArray(4)
        FileInputStream(archiveFile).use { fis ->
            fis.read(header)
        }
        val format = detectArchiveFormat(header, hintName)
        var count = 0

        FileInputStream(archiveFile).use { rawFis ->
            val buffered = BufferedInputStream(rawFis, 64 * 1024)
            when (format) {
                ArchiveFormat.ZIP -> {
                    ZipArchiveInputStream(buffered).use { zis ->
                        while (true) {
                            if (!isActive) throw CancellationException()
                            val entry = zis.nextEntry ?: break
                            val target = resolveSafeExtractionTarget(destDir, entry.name) ?: continue
                            if (entry.isDirectory) {
                                target.mkdirs()
                            } else {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { out -> copyStream(zis, out) }
                                count++
                                if (count == 1 || count % 15 == 0) {
                                    onProgress(count, target.name)
                                }
                            }
                        }
                    }
                }
                ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR -> {
                    val tarSource: InputStream = when (format) {
                        ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(buffered, true)
                        ArchiveFormat.TAR_GZ -> GzipCompressorInputStream(buffered)
                        else -> buffered
                    }
                    TarArchiveInputStream(tarSource).use { tis ->
                        while (true) {
                            if (!isActive) throw CancellationException()
                            val entry = tis.nextEntry ?: break
                            val target = resolveSafeExtractionTarget(destDir, entry.name) ?: continue
                            if (entry.isDirectory) {
                                target.mkdirs()
                            } else {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { out -> copyStream(tis, out) }
                                count++
                                if (count == 1 || count % 15 == 0) {
                                    onProgress(count, target.name)
                                }
                            }
                        }
                    }
                }
            }
        }
        onProgress(count, "Finalizing…")
    }

    private fun copyStream(input: InputStream, output: FileOutputStream) {
        val buf = ByteArray(32 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
        }
    }

    companion object {
        const val KITTEN_PACK_LABEL = "KittenTTS Nano Fast (8 voices)"
        const val KITTEN_NANO_INT8_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kitten-nano-en-v0_8-int8.tar.bz2"
        const val EXPECTED_KITTEN_BYTES = 31_250_000L // ~29.8 MB

        const val PACK_LABEL = "Kokoro-82M Studio (54 voices)"
        const val KOKORO_MULTI_LANG_INT8_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2"
        const val EXPECTED_DOWNLOAD_BYTES = 132_330_000L // ~126.2 MB

        enum class ArchiveFormat { TAR_BZ2, TAR_GZ, TAR, ZIP }

        /**
         * Detects archive compression format by magic bytes first, falling back to filename hint.
         */
        fun detectArchiveFormat(magic: ByteArray, hintName: String): ArchiveFormat {
            if (magic.size >= 3 && magic[0] == 'B'.code.toByte() && magic[1] == 'Z'.code.toByte() && magic[2] == 'h'.code.toByte()) {
                return ArchiveFormat.TAR_BZ2
            }
            if (magic.size >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()) {
                return ArchiveFormat.TAR_GZ
            }
            if (magic.size >= 2 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()) {
                return ArchiveFormat.ZIP
            }
            val lower = hintName.lowercase()
            return when {
                lower.endsWith(".zip") -> ArchiveFormat.ZIP
                lower.endsWith(".gz") || lower.endsWith(".tgz") -> ArchiveFormat.TAR_GZ
                lower.endsWith(".bz2") || lower.endsWith(".tbz2") -> ArchiveFormat.TAR_BZ2
                else -> ArchiveFormat.TAR
            }
        }

        /**
         * Safe path resolution guarding against Zip-Slip / Tar-Slip ("../") traversal entries.
         */
        fun resolveSafeExtractionTarget(destDir: File, rawEntryName: String): File? {
            val normalized = rawEntryName.replace('\\', '/').trimStart('/')
            if (normalized.isEmpty() || normalized.startsWith("__MACOSX")) return null
            val destCanonical = destDir.canonicalFile
            val candidate = File(destCanonical, normalized).canonicalFile
            val destPath = destCanonical.path
            val prefix = if (destPath.endsWith(File.separator)) destPath else destPath + File.separator
            if (candidate.path != destPath && !candidate.path.startsWith(prefix)) {
                throw SecurityException("Refusing unsafe archive entry: $rawEntryName")
            }
            return candidate
        }

        fun findKokoroPackRoot(root: File): File? {
            if (inspectInstalledPack(root) != null) return root
            val children = root.listFiles()?.filter { it.isDirectory }.orEmpty()
            for (child in children) {
                if (inspectInstalledPack(child) != null) return child
                val nested = child.listFiles()?.firstOrNull { it.isDirectory && inspectInstalledPack(it) != null }
                if (nested != null) return nested
            }
            return null
        }

        fun inspectInstalledPack(dir: File): InstalledKokoroPack? {
            if (!dir.exists() || !dir.isDirectory) return null
            val modelFile = listOf("model.int8.onnx", "model.fp32.onnx", "model.fp16.onnx", "model.onnx")
                .map { File(dir, it) }
                .firstOrNull { it.isFile && it.length() > 1_000_000L }
                ?: return null
            val voicesFile = File(dir, "voices.bin").takeIf { it.isFile && it.length() > 100_000L }
                ?: return null
            val tokensFile = File(dir, "tokens.txt").takeIf { it.isFile && it.length() > 50L }
                ?: return null

            val espeakDir = File(dir, "espeak-ng-data").takeIf { it.isDirectory }
            val dictDir = File(dir, "dict").takeIf { it.isDirectory }

            val lexicons = listOf("lexicon-us-en.txt", "lexicon-gb-en.txt", "lexicon-zh.txt", "lexicon-en-us.txt")
                .map { File(dir, it) }
                .filter { it.isFile }
            val lexiconCsv = lexicons.joinToString(",") { it.absolutePath }

            val fsts = listOf("date-zh.fst", "number-zh.fst", "phone-zh.fst")
                .map { File(dir, it) }
                .filter { it.isFile }
            val ruleFstsCsv = fsts.joinToString(",") { it.absolutePath }

            // Distinguish KittenTTS Nano v0.8 (small model ~15-35MB & small 8-speaker voices.bin ~3.3MB)
            // vs Kokoro-82M Multi-Lang v1.0 (large voices.bin >12MB or lexicon-zh.txt) vs Kokoro EN v0.19
            val isMultiLang = File(dir, "lexicon-zh.txt").isFile ||
                dictDir != null ||
                voicesFile.length() > 12_000_000L
            val isKittenNano = !isMultiLang && (
                dir.name.contains("kitten", ignoreCase = true) ||
                    (modelFile.length() < 45_000_000L && voicesFile.length() < 5_000_000L)
                )
            val variant = when {
                isMultiLang -> KokoroPackVariant.MULTI_LANG_V1_0
                isKittenNano -> KokoroPackVariant.KITTEN_NANO_V0_8
                else -> KokoroPackVariant.EN_V0_19
            }
            if (variant == KokoroPackVariant.KITTEN_NANO_V0_8) {
                val hasEspeakTables = espeakDir != null &&
                    listOf("phontab", "phonindex", "phondata", "intonations", "en_dict", "lang/gmw/en-US")
                        .all { rel ->
                            val f = File(espeakDir, rel)
                            f.isFile && f.length() > 0L
                        }
                if (!hasEspeakTables) return null
            }

            val sizeBytes = runCatching {
                dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(modelFile.length() + voicesFile.length())

            return InstalledKokoroPack(
                dir = dir,
                modelFile = modelFile,
                voicesFile = voicesFile,
                tokensFile = tokensFile,
                espeakDataDir = espeakDir,
                dictDir = dictDir,
                lexiconCsv = lexiconCsv,
                ruleFstsCsv = ruleFstsCsv,
                variant = variant,
                sizeBytes = sizeBytes
            )
        }
    }
}
