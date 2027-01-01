package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.local.CharacterCardEntity
import com.example.model.AlternativeSwipeCodec
import com.example.model.CharacterCardCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

enum class TokenBudgetStatus(val label: String) {
    OK("Fits well"),
    NEAR_CAP("Near cap"),
    OVER_CAP("Tight / Over")
}

enum class FolderCardSort(val label: String) {
    NAME_ASC("Name"),
    TOKENS_ASC("Lowest tok"),
    TOKENS_DESC("Highest tok")
}

data class FolderCardEntry(
    val documentUri: Uri,
    val fileName: String,
    val name: String,
    val descriptionSnippet: String,
    val tags: List<String>,
    val definitionTokens: Int,
    val greetingTokens: Int,
    val totalTokens: Int,
    val maxContextTokens: Int,
    val percentOfContext: Int,
    val status: TokenBudgetStatus,
    val formatLabel: String,
    val hasAvatar: Boolean
)

/**
 * Scans a zero-permission SAF document tree URI for Tavern / ChatterUI `.png` and `.json`
 * character cards and computes accurate definition + greeting token estimates against the
 * user's active context window cap.
 */
object CharacterFolderScanner {

    private const val MAX_CARD_FILE_BYTES = 16L * 1024L * 1024L

    fun classifyTokenBudget(
        definitionTokens: Int,
        greetingTokens: Int,
        maxContextTokens: Int
    ): TokenBudgetStatus {
        val safeCap = maxContextTokens.coerceAtLeast(256)
        val total = (definitionTokens + greetingTokens).coerceAtLeast(0)
        val ratio = total.toFloat() / safeCap.toFloat()
        return when {
            ratio >= 0.70f -> TokenBudgetStatus.OVER_CAP
            ratio >= 0.45f -> TokenBudgetStatus.NEAR_CAP
            else -> TokenBudgetStatus.OK
        }
    }

    fun computePercentOfContext(totalTokens: Int, maxContextTokens: Int): Int {
        val safeCap = maxContextTokens.coerceAtLeast(256)
        return ((totalTokens.toFloat() / safeCap.toFloat()) * 100f).toInt().coerceAtLeast(0)
    }

    fun estimateCardTokens(card: CharacterCardEntity, userName: String): Pair<Int, Int> {
        val systemPrompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = userName
        )
        val defTokens = AlternativeSwipeCodec.estimateTokens(systemPrompt)
        val greetingTokens = if (card.firstMes.isBlank()) {
            0
        } else {
            AlternativeSwipeCodec.estimateTokens(
                CharacterCardCodec.replaceMacros(card.firstMes, card.name, userName)
            )
        }
        return defTokens to greetingTokens
    }

    fun filterAndSort(
        entries: List<FolderCardEntry>,
        query: String,
        sort: FolderCardSort
    ): List<FolderCardEntry> {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.name.lowercase().contains(q) ||
                    it.fileName.lowercase().contains(q) ||
                    it.descriptionSnippet.lowercase().contains(q) ||
                    it.tags.any { tag -> tag.lowercase().contains(q) }
            }
        }
        return when (sort) {
            FolderCardSort.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            FolderCardSort.TOKENS_ASC -> filtered.sortedWith(compareBy({ it.totalTokens }, { it.name.lowercase() }))
            FolderCardSort.TOKENS_DESC -> filtered.sortedWith(compareByDescending<FolderCardEntry> { it.totalTokens }.thenBy { it.name.lowercase() })
        }
    }

    fun resolveFolderDisplayName(context: Context, treeUri: Uri): String {
        runCatching {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        val raw = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        return raw.substringAfterLast(':').substringAfterLast('/').ifBlank { "Selected Folder" }
    }

    suspend fun scanFolder(
        context: Context,
        treeUri: Uri,
        userName: String,
        maxContextTokens: Int,
        onProgress: (scannedFiles: Int, foundCards: Int) -> Unit = { _, _ -> }
    ): List<FolderCardEntry> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)

        val candidates = mutableListOf<Triple<String, String, String>>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                if (size > MAX_CARD_FILE_BYTES) continue
                val lower = displayName.lowercase()
                val isPng = lower.endsWith(".png") || mime == "image/png"
                val isJson = lower.endsWith(".json") || mime == "application/json"
                if (isPng || isJson) {
                    candidates.add(Triple(docId, displayName, if (isPng) "PNG" else "JSON"))
                }
            }
        } ?: throw IllegalStateException("Could not open the selected folder. Please re-select it.")

        val found = mutableListOf<FolderCardEntry>()
        var scanned = 0
        for ((docId, fileName, formatLabel) in candidates) {
            coroutineContext.ensureActive()
            scanned++
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val parsed = runCatching {
                val bytes = resolver.openInputStream(docUri)?.use { it.readBytes() } ?: return@runCatching null
                if (bytes.size.toLong() > MAX_CARD_FILE_BYTES) return@runCatching null
                CharacterCardCodec.parseBytes(bytes)
            }.getOrNull()
            if (parsed != null) {
                val card = parsed.card
                val (defTok, greetTok) = estimateCardTokens(card, userName)
                val totalTok = defTok + greetTok
                val pct = computePercentOfContext(totalTok, maxContextTokens)
                val snippet = card.description.ifBlank { card.scenario }.ifBlank { card.firstMes }
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(140)
                found.add(
                    FolderCardEntry(
                        documentUri = docUri,
                        fileName = fileName,
                        name = card.name,
                        descriptionSnippet = snippet,
                        tags = card.tagsList,
                        definitionTokens = defTok,
                        greetingTokens = greetTok,
                        totalTokens = totalTok,
                        maxContextTokens = maxContextTokens,
                        percentOfContext = pct,
                        status = classifyTokenBudget(defTok, greetTok, maxContextTokens),
                        formatLabel = formatLabel,
                        hasAvatar = parsed.embeddedPngBytes != null
                    )
                )
            }
            if (scanned % 3 == 0 || scanned == candidates.size) {
                onProgress(scanned, found.size)
            }
        }
        found.sortedBy { it.name.lowercase() }
    }

    suspend fun loadThumbnail(context: Context, docUri: Uri, targetPx: Int = 112): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(docUri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
                val maxSrc = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
                if (maxSrc <= 0) return@runCatching null
                var sample = 1
                while (maxSrc / (sample * 2) >= targetPx) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(docUri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            }.getOrNull()
        }
}
