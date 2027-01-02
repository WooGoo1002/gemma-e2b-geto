package com.example.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.Base64
import com.example.data.local.CharacterCardEntity
import com.example.engine.HybridOptimizer
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.CRC32

/**
 * Codec for Tavern / ChatterUI Character Cards (V1 flat JSON, V2 chara_card_v2, V3 chara_card_v3)
 * stored as standalone .json or embedded inside PNG `tEXt` (`ccv3` / `chara`) chunks.
 */
object CharacterCardCodec {

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    data class ImportedCard(
        val card: CharacterCardEntity,
        val embeddedPngBytes: ByteArray? = null
    )

    fun isPng(bytes: ByteArray): Boolean {
        if (bytes.size < PNG_SIGNATURE.size) return false
        for (i in PNG_SIGNATURE.indices) {
            if (bytes[i] != PNG_SIGNATURE[i]) return false
        }
        return true
    }

    /**
     * Parses either a PNG with embedded `ccv3`/`chara` chunk or a raw JSON character card.
     */
    fun parseBytes(bytes: ByteArray): ImportedCard {
        return if (isPng(bytes)) {
            val jsonStr = extractCardJsonFromPng(bytes)
                ?: throw IllegalArgumentException("PNG does not contain a 'chara' or 'ccv3' character card chunk.")
            val entity = parseJson(jsonStr)
            ImportedCard(card = entity, embeddedPngBytes = bytes)
        } else {
            val jsonStr = String(bytes, StandardCharsets.UTF_8).trim()
            if (!jsonStr.startsWith("{")) {
                throw IllegalArgumentException("Unsupported file format. Select a ChatterUI/Tavern .png or .json card.")
            }
            ImportedCard(card = parseJson(jsonStr), embeddedPngBytes = null)
        }
    }

    fun parseJson(jsonString: String): CharacterCardEntity {
        val root = JSONObject(jsonString)
        val data = if (root.has("data") && root.optJSONObject("data") != null) {
            root.getJSONObject("data")
        } else {
            root
        }

        val name = data.optString("name", "").trim()
        if (name.isEmpty()) {
            throw IllegalArgumentException("Character card is missing a valid 'name' field.")
        }

        val tagsArr = data.optJSONArray("tags") ?: JSONArray()
        val tags = buildList {
            for (i in 0 until tagsArr.length()) {
                val t = tagsArr.optString(i, "").trim()
                if (t.isNotEmpty()) add(t)
            }
        }

        val altGreetingsArr = data.optJSONArray("alternate_greetings") ?: JSONArray()
        val cleanAltGreetings = JSONArray()
        for (i in 0 until altGreetingsArr.length()) {
            val g = altGreetingsArr.optString(i, "")
            if (g.isNotBlank()) cleanAltGreetings.put(g)
        }

        val extObj = data.optJSONObject("extensions")
        val edgeTuneExt = extObj?.optJSONObject("edgetune")
        val tempOverride = edgeTuneExt?.let {
            if (it.has("temperature") && !it.isNull("temperature")) it.optDouble("temperature").toFloat() else null
        }
        val topPOverride = edgeTuneExt?.let {
            if (it.has("top_p") && !it.isNull("top_p")) it.optDouble("top_p").toFloat() else null
        }
        val topKOverride = edgeTuneExt?.let {
            if (it.has("top_k") && !it.isNull("top_k")) it.optInt("top_k") else null
        }
        val rpBoostEnabledOverride = edgeTuneExt?.let {
            if (it.has("rp_boost_enabled") && !it.isNull("rp_boost_enabled")) it.optBoolean("rp_boost_enabled") else null
        }
        val rpBoostStyleOverride = edgeTuneExt?.let {
            if (it.has("rp_boost_style") && !it.isNull("rp_boost_style")) {
                it.optString("rp_boost_style").takeIf { s -> runCatching { RoleplayBoostStyle.valueOf(s) }.isSuccess }
            } else null
        }
        val rpAntiSlopOverride = edgeTuneExt?.let {
            if (it.has("rp_anti_slop") && !it.isNull("rp_anti_slop")) it.optBoolean("rp_anti_slop") else null
        }
        val rpCreativeSamplerOverride = edgeTuneExt?.let {
            if (it.has("rp_creative_sampler") && !it.isNull("rp_creative_sampler")) it.optBoolean("rp_creative_sampler") else null
        }
        val rpSceneGroundingOverride = edgeTuneExt?.let {
            if (it.has("rp_scene_grounding") && !it.isNull("rp_scene_grounding")) it.optBoolean("rp_scene_grounding") else null
        }
        val rpInitiativeOverride = edgeTuneExt?.let {
            if (it.has("rp_initiative") && !it.isNull("rp_initiative")) it.optBoolean("rp_initiative") else null
        }
        val rpNsfwOverride = edgeTuneExt?.let {
            if (it.has("rp_nsfw") && !it.isNull("rp_nsfw")) it.optBoolean("rp_nsfw") else null
        }
        val rpDynamicOverride = edgeTuneExt?.let {
            if (it.has("rp_dynamic") && !it.isNull("rp_dynamic")) it.optBoolean("rp_dynamic") else null
        }
        val voicePresetId = edgeTuneExt?.let {
            if (it.has("voice_preset_id") && !it.isNull("voice_preset_id")) {
                it.optString("voice_preset_id").takeIf { id -> CallVoicePreset.fromId(id) != null }
            } else null
        }
        val voicePitchOverride = edgeTuneExt?.let {
            if (it.has("voice_pitch") && !it.isNull("voice_pitch")) it.optDouble("voice_pitch").toFloat().coerceIn(0.6f, 1.5f) else null
        }
        val voiceRateOverride = edgeTuneExt?.let {
            if (it.has("voice_rate") && !it.isNull("voice_rate")) it.optDouble("voice_rate").toFloat().coerceIn(0.7f, 1.45f) else null
        }
        val voiceNameOverride = edgeTuneExt?.let {
            if (it.has("voice_name") && !it.isNull("voice_name")) it.optString("voice_name").takeIf { n -> n.isNotBlank() } else null
        }
        val callSkipActions = edgeTuneExt?.let {
            if (it.has("call_skip_actions") && !it.isNull("call_skip_actions")) it.optBoolean("call_skip_actions") else true
        } ?: true

        val now = System.currentTimeMillis()
        return CharacterCardEntity(
            id = UUID.randomUUID().toString(),
            name = name,
            avatarPath = null,
            description = data.optString("description", ""),
            personality = data.optString("personality", ""),
            scenario = data.optString("scenario", ""),
            firstMes = data.optString("first_mes", ""),
            mesExample = data.optString("mes_example", ""),
            systemPrompt = data.optString("system_prompt", ""),
            postHistoryInstructions = data.optString("post_history_instructions", ""),
            creatorNotes = data.optString("creator_notes", ""),
            creator = data.optString("creator", ""),
            characterVersion = data.optString("character_version", "1.0").ifBlank { "1.0" },
            tagsCsv = tags.joinToString(", "),
            alternateGreetingsJson = cleanAltGreetings.toString(),
            temperatureOverride = tempOverride?.coerceIn(0f, 2f),
            topPOverride = topPOverride?.coerceIn(0.1f, 1f),
            topKOverride = topKOverride?.coerceIn(1, 128),
            rpBoostEnabledOverride = rpBoostEnabledOverride,
            rpBoostStyleOverride = rpBoostStyleOverride,
            rpAntiSlopOverride = rpAntiSlopOverride,
            rpCreativeSamplerOverride = rpCreativeSamplerOverride,
            rpSceneGroundingOverride = rpSceneGroundingOverride,
            rpInitiativeOverride = rpInitiativeOverride,
            rpNsfwOverride = rpNsfwOverride,
            rpDynamicOverride = rpDynamicOverride,
            voicePresetId = voicePresetId,
            voicePitchOverride = voicePitchOverride,
            voiceRateOverride = voiceRateOverride,
            voiceNameOverride = voiceNameOverride,
            callSkipActions = callSkipActions,
            createdAtMs = now,
            updatedAtMs = now,
            lastChattedAtMs = 0L
        )
    }

    /**
     * Serializes a character card into standard Tavern/ChatterUI `chara_card_v2` JSON.
     */
    fun encodeV2Json(card: CharacterCardEntity, pretty: Boolean = true): String {
        val tagsArr = JSONArray().apply {
            card.tagsList.forEach { put(it) }
        }
        val altGreetingsArr = runCatching { JSONArray(card.alternateGreetingsJson) }
            .getOrDefault(JSONArray())

        val extensions = JSONObject()
        val hasVoiceExt = card.voicePresetId != null ||
            card.voicePitchOverride != null ||
            card.voiceRateOverride != null ||
            card.voiceNameOverride != null ||
            !card.callSkipActions
        if (card.temperatureOverride != null || card.topPOverride != null || card.topKOverride != null || card.hasCustomRpBoost || hasVoiceExt) {
            val edgeObj = JSONObject()
            card.temperatureOverride?.let { edgeObj.put("temperature", it.toDouble()) }
            card.topPOverride?.let { edgeObj.put("top_p", it.toDouble()) }
            card.topKOverride?.let { edgeObj.put("top_k", it) }
            card.rpBoostEnabledOverride?.let { edgeObj.put("rp_boost_enabled", it) }
            card.rpBoostStyleOverride?.let { edgeObj.put("rp_boost_style", it) }
            card.rpAntiSlopOverride?.let { edgeObj.put("rp_anti_slop", it) }
            card.rpCreativeSamplerOverride?.let { edgeObj.put("rp_creative_sampler", it) }
            card.rpSceneGroundingOverride?.let { edgeObj.put("rp_scene_grounding", it) }
            card.rpInitiativeOverride?.let { edgeObj.put("rp_initiative", it) }
            card.rpNsfwOverride?.let { edgeObj.put("rp_nsfw", it) }
            card.rpDynamicOverride?.let { edgeObj.put("rp_dynamic", it) }
            card.voicePresetId?.let { edgeObj.put("voice_preset_id", it) }
            card.voicePitchOverride?.let { edgeObj.put("voice_pitch", it.toDouble()) }
            card.voiceRateOverride?.let { edgeObj.put("voice_rate", it.toDouble()) }
            card.voiceNameOverride?.let { edgeObj.put("voice_name", it) }
            if (!card.callSkipActions) edgeObj.put("call_skip_actions", false)
            extensions.put("edgetune", edgeObj)
        }

        val data = JSONObject().apply {
            put("name", card.name)
            put("description", card.description)
            put("personality", card.personality)
            put("scenario", card.scenario)
            put("first_mes", card.firstMes)
            put("mes_example", card.mesExample)
            put("creator_notes", card.creatorNotes)
            put("system_prompt", card.systemPrompt)
            put("post_history_instructions", card.postHistoryInstructions)
            put("alternate_greetings", altGreetingsArr)
            put("tags", tagsArr)
            put("creator", card.creator)
            put("character_version", card.characterVersion.ifBlank { "1.0" })
            put("extensions", extensions)
        }

        val root = JSONObject().apply {
            put("spec", "chara_card_v2")
            put("spec_version", "2.0")
            put("data", data)
        }
        return if (pretty) root.toString(2) else root.toString()
    }

    private const val MAX_PNG_TEXT_CHUNK_BYTES = 4 * 1024 * 1024

    /**
     * Extracts Base64-encoded JSON from PNG `tEXt` (or uncompressed `iTXt`) chunk.
     * Prefers `ccv3` if present, otherwise `chara`.
     */
    fun extractCardJsonFromPng(pngBytes: ByteArray): String? {
        if (!isPng(pngBytes)) return null
        return extractCardJsonFromPngStream(ByteArrayInputStream(pngBytes))
    }

    /**
     * Streaming PNG metadata extractor: walks chunk headers and skips `IDAT` and all unrelated
     * chunks without allocating the full PNG image payload in RAM.
     * Prefers `ccv3` if present, otherwise `chara`.
     */
    fun extractCardJsonFromPngStream(input: InputStream): String? {
        val stream = if (input is BufferedInputStream || input is ByteArrayInputStream) {
            input
        } else {
            BufferedInputStream(input, 16 * 1024)
        }
        val sig = ByteArray(PNG_SIGNATURE.size)
        if (!readExact(stream, sig) || !sig.contentEquals(PNG_SIGNATURE)) return null

        val header = ByteArray(8)
        var charaB64: String? = null
        var ccv3B64: String? = null

        while (readExact(stream, header)) {
            val length = ByteBuffer.wrap(header, 0, 4).int
            if (length < 0) break
            val type = String(header, 4, 4, StandardCharsets.US_ASCII)

            if (type == "IEND") {
                break
            } else if ((type == "tEXt" || type == "iTXt") && length <= MAX_PNG_TEXT_CHUNK_BYTES) {
                val data = ByteArray(length)
                if (!readExact(stream, data)) break
                val parsed = parsePngTextChunk(type, data)
                if (parsed != null) {
                    val (key, value) = parsed
                    if (key.equals("ccv3", ignoreCase = true)) {
                        ccv3B64 = value
                    } else if (key.equals("chara", ignoreCase = true)) {
                        charaB64 = value
                    }
                }
                if (!skipExact(stream, 4L)) break // skip CRC
                if (ccv3B64 != null) break // ccv3 takes precedence over chara
            } else {
                // Skip chunk payload (e.g., multi-MB IDAT pixels) + 4-byte CRC directly
                if (!skipExact(stream, length.toLong() + 4L)) break
            }
        }

        val chosen = ccv3B64 ?: charaB64 ?: return null
        val cleaned = chosen.replace("\\s+".toRegex(), "")
        val decoded = runCatching { Base64.decode(cleaned, Base64.DEFAULT) }.getOrNull() ?: return null
        return String(decoded, StandardCharsets.UTF_8)
    }

    private fun parsePngTextChunk(type: String, data: ByteArray): Pair<String, String>? {
        var nul = -1
        for (i in data.indices) {
            if (data[i] == 0.toByte()) {
                nul = i
                break
            }
        }
        if (nul <= 0) return null
        val key = String(data, 0, nul, StandardCharsets.ISO_8859_1)
        if (!key.equals("ccv3", ignoreCase = true) && !key.equals("chara", ignoreCase = true)) {
            return null
        }
        return if (type == "tEXt") {
            key to String(data, nul + 1, data.size - (nul + 1), StandardCharsets.ISO_8859_1)
        } else {
            // Uncompressed iTXt: keyword\0 + compressionFlag(1) + compressionMethod(1) + lang\0 + translated\0 + text
            if (nul + 2 >= data.size) return null
            val compressionFlag = data[nul + 1].toInt()
            if (compressionFlag != 0) return null
            var cursor = nul + 3
            while (cursor < data.size && data[cursor] != 0.toByte()) cursor++
            cursor++
            while (cursor < data.size && data[cursor] != 0.toByte()) cursor++
            cursor++
            if (cursor >= data.size) return null
            key to String(data, cursor, data.size - cursor, StandardCharsets.UTF_8)
        }
    }

    private fun readExact(stream: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = stream.read(buffer, offset, buffer.size - offset)
            if (read <= 0) return false
            offset += read
        }
        return true
    }

    private fun skipExact(stream: InputStream, bytesToSkip: Long): Boolean {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                // Some streams return 0 from skip() even before EOF; fall back to consuming a byte.
                if (stream.read() == -1) return false
                remaining -= 1L
            }
        }
        return true
    }

    /**
     * Embeds a `chara` `tEXt` chunk (Base64 V2 JSON) into a PNG image immediately before `IEND`,
     * stripping any pre-existing `chara` or `ccv3` metadata chunks.
     */
    fun embedCardJsonInPng(pngBytes: ByteArray, jsonString: String): ByteArray {
        require(isPng(pngBytes)) { "Base image bytes are not a valid PNG." }
        val b64Payload = Base64.encodeToString(
            jsonString.toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP
        )
        val chunkData = ("chara\u0000$b64Payload").toByteArray(StandardCharsets.ISO_8859_1)
        val out = ByteArrayOutputStream(pngBytes.size + chunkData.size + 24)
        out.write(PNG_SIGNATURE)

        var pos = PNG_SIGNATURE.size
        var inserted = false
        while (pos + 8 <= pngBytes.size) {
            val length = ByteBuffer.wrap(pngBytes, pos, 4).int
            if (length < 0 || pos + 12 + length > pngBytes.size) break
            val type = String(pngBytes, pos + 4, 4, StandardCharsets.US_ASCII)
            val dataStart = pos + 8
            val chunkTotalLen = 12 + length

            if (type == "tEXt" || type == "iTXt") {
                var nul = -1
                for (i in dataStart until dataStart + length) {
                    if (pngBytes[i] == 0.toByte()) {
                        nul = i
                        break
                    }
                }
                if (nul > dataStart) {
                    val key = String(pngBytes, dataStart, nul - dataStart, StandardCharsets.ISO_8859_1)
                    if (key.equals("chara", ignoreCase = true) || key.equals("ccv3", ignoreCase = true)) {
                        pos += chunkTotalLen
                        continue
                    }
                }
            }

            if (type == "IEND" && !inserted) {
                writePngChunk(out, "tEXt", chunkData)
                inserted = true
            }

            out.write(pngBytes, pos, chunkTotalLen)
            pos += chunkTotalLen
            if (type == "IEND") break
        }

        if (!inserted) {
            writePngChunk(out, "tEXt", chunkData)
            writePngChunk(out, "IEND", ByteArray(0))
        }
        return out.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, typeAscii: String, data: ByteArray) {
        val typeBytes = typeAscii.toByteArray(StandardCharsets.US_ASCII)
        val lenBuf = ByteBuffer.allocate(4).putInt(data.size).array()
        out.write(lenBuf)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value
        val crcBuf = ByteBuffer.allocate(4).putInt(crc.toInt()).array()
        out.write(crcBuf)
    }

    fun avatarDir(context: Context): File =
        File(context.filesDir, "character_avatars").apply { mkdirs() }

    /**
     * Saves PNG bytes privately into app storage, downscaling overly large images to keep
     * shelf scrolling silky smooth and memory footprint tiny.
     */
    fun saveAvatarBytes(context: Context, bytes: ByteArray, cardId: String): String? {
        return runCatching {
            val file = File(avatarDir(context), "$cardId.png")
            if (isPng(bytes) && bytes.size <= 4 * 1024 * 1024) {
                file.writeBytes(bytes)
                return@runCatching file.absolutePath
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val scaled = scaleBitmapIfNeeded(bitmap, 768)
            file.outputStream().use { os ->
                scaled.compress(Bitmap.CompressFormat.PNG, 95, os)
            }
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            file.absolutePath
        }.getOrNull()
    }

    fun saveAvatarFromUri(context: Context, uri: Uri, cardId: String): String? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            saveAvatarBytes(context, bytes, cardId)
        }.getOrNull()
    }

    fun copyAvatarFile(context: Context, sourcePath: String?, newCardId: String): String? {
        if (sourcePath.isNullOrBlank()) return null
        return runCatching {
            val src = File(sourcePath)
            if (!src.isFile || !src.exists()) return@runCatching null
            val dest = File(avatarDir(context), "$newCardId.png")
            src.copyTo(dest, overwrite = true)
            dest.absolutePath
        }.getOrNull()
    }

    fun deleteAvatar(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).delete() }
    }

    /**
     * Builds PNG bytes for exporting a card: uses its portrait PNG if present, otherwise
     * renders a clean stylized initials card portrait so PNG export always succeeds.
     */
    fun buildExportPngBytes(card: CharacterCardEntity): ByteArray {
        val basePng = card.avatarPath?.let { path ->
            val f = File(path)
            if (f.exists()) {
                val raw = runCatching { f.readBytes() }.getOrNull()
                if (raw != null && isPng(raw)) raw
                else if (raw != null) {
                    BitmapFactory.decodeByteArray(raw, 0, raw.size)?.let { bmp ->
                        val baos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, baos)
                        bmp.recycle()
                        baos.toByteArray()
                    }
                } else null
            } else null
        } ?: generatePlaceholderPortraitPng(card.name)

        return embedCardJsonInPng(basePng, encodeV2Json(card, pretty = false))
    }

    fun generatePlaceholderPortraitPng(name: String): ByteArray {
        val width = 512
        val height = 768
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val hash = name.hashCode()
        val palettes = listOf(
            0xFF283593.toInt() to 0xFF00838F.toInt(),
            0xFF4A148C.toInt() to 0xFFAD1457.toInt(),
            0xFF1B5E20.toInt() to 0xFF00695C.toInt(),
            0xFFBF360C.toInt() to 0xFFE65100.toInt(),
            0xFF37474F.toInt() to 0xFF455A64.toInt(),
            0xFF01579B.toInt() to 0xFF006064.toInt()
        )
        val (topColor, bottomColor) = palettes[kotlin.math.abs(hash) % palettes.size]
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val initials = name.trim()
            .split("\\s+".toRegex())
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifEmpty { "C" }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 180f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val yPos = height * 0.45f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(initials, width / 2f, yPos, textPaint)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt()
            textSize = 40f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        canvas.drawText(name.take(22), width / 2f, height * 0.80f, namePaint)

        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun scaleBitmapIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val largest = maxOf(w, h)
        if (largest <= maxDim) return src
        val ratio = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    fun replaceMacros(text: String, charName: String, userName: String): String {
        val safeUser = userName.trim().ifEmpty { "User" }
        val safeChar = charName.trim().ifEmpty { "Character" }
        return text
            .replace("{{char}}", safeChar, ignoreCase = true)
            .replace("{{user}}", safeUser, ignoreCase = true)
            .replace("<BOT>", safeChar, ignoreCase = true)
            .replace("<USER>", safeUser, ignoreCase = true)
    }

    /**
     * Assembles a rich, ChatterUI-style system prompt from all character card fields.
     * When [rpBoostEnabled] is true, layers community small-model roleplay cues after the card's
     * existing prompt fields without ever overwriting them.
     */
    fun buildSystemPrompt(
        card: CharacterCardEntity,
        userName: String,
        userPersonaDescription: String = "",
        memoryNote: String = "",
        pinnedMessages: List<Pair<String, String>> = emptyList(),
        rpBoostEnabled: Boolean = false,
        rpBoostStyle: RoleplayBoostStyle = RoleplayBoostStyle.NATURAL,
        rpSceneGrounding: Boolean = true,
        rpAntiSlop: Boolean = true,
        rpInitiative: Boolean = false,
        rpNsfw: Boolean = false,
        rpDynamic: Boolean = false,
        isCallMode: Boolean = false
    ): String {
        val safeUser = userName.trim().ifEmpty { "User" }
        val parts = mutableListOf<String>()

        if (card.systemPrompt.isNotBlank()) {
            parts.add(replaceMacros(card.systemPrompt.trim(), card.name, safeUser))
        } else {
            parts.add(
                if (isCallMode) {
                    "Speak live on a phone call as ${card.name}. Stay fully in character, respond naturally in spoken dialogue to $safeUser, " +
                        "and never speak on behalf of $safeUser."
                } else {
                    "Roleplay as ${card.name}. Stay fully in character, respond naturally to $safeUser, " +
                        "and never speak or act on behalf of $safeUser."
                }
            )
        }

        if (card.description.isNotBlank()) {
            parts.add("[Character: ${card.name}]\n${replaceMacros(card.description.trim(), card.name, safeUser)}")
        }
        if (card.personality.isNotBlank()) {
            parts.add("[Personality]\n${replaceMacros(card.personality.trim(), card.name, safeUser)}")
        }
        if (card.scenario.isNotBlank()) {
            parts.add("[Scenario]\n${replaceMacros(card.scenario.trim(), card.name, safeUser)}")
        }
        if (userPersonaDescription.isNotBlank()) {
            parts.add("[User Persona: $safeUser]\n${replaceMacros(userPersonaDescription.trim(), card.name, safeUser)}")
        }
        if (memoryNote.isNotBlank()) {
            parts.add("[Chat Memory]\n${replaceMacros(memoryNote.trim(), card.name, safeUser)}")
        }
        if (pinnedMessages.isNotEmpty()) {
            val pins = pinnedMessages.joinToString("\n") { (role, text) ->
                val speaker = if (role == "user") safeUser else card.name
                "- $speaker: ${text.trim().take(280)}"
            }
            parts.add("[Pinned Key Moments]\n$pins")
        }
        if (card.mesExample.isNotBlank()) {
            parts.add("[Example Dialogue]\n${replaceMacros(card.mesExample.trim(), card.name, safeUser)}")
        }
        if (card.postHistoryInstructions.isNotBlank()) {
            parts.add("[Style Note]\n${replaceMacros(card.postHistoryInstructions.trim(), card.name, safeUser)}")
        }

        if (rpBoostEnabled) {
            if (isCallMode) {
                val styleDirective = when (rpBoostStyle) {
                    RoleplayBoostStyle.NATURAL ->
                        "Stay fiercely embodied as {{char}} through spoken voice alone. Show personality through word choice, natural cadence, contractions, vocal warmth, and organic conversation flow."
                    RoleplayBoostStyle.VIVID ->
                        "Speak with rich, expressive vocal color and emotional subtext as {{char}}. Let phrasing, rhythm, softness, and candid feeling carry the moment straight through your voice—never narrate actions or summarize."
                    RoleplayBoostStyle.PUNCHY ->
                        "Keep spoken lines razor-sharp, candid, and immediate as {{char}}. Cut throat-clearing and filler; land crisp, loaded dialogue right away."
                    RoleplayBoostStyle.DYNAMIC ->
                        "Mirror the vocal energy of {{user}}'s latest line as {{char}}. Match gentle, playful, calm, or affectionate moments with warmth and ease; keep banter quick; slow into softer, closer, more charged phrasing during tense or intimate beats."
                }
                val povAndMirroringBlock =
                    " POV lock: speak directly to {{user}} in natural first-person phone-call voice (I/you). Never drift into third-person narration." +
                        " Emotional mirroring: match {{user}}'s emotional tone. When {{user}} is gentle, playful, calm, or affectionate, soften your voice instead of escalating into aggression or dominance."
                val sceneBlock = if (rpSceneGrounding) {
                    " Call continuity lock: pick up on exact details, tone shifts, promises, and unspoken subtext in what {{user}} just said; reply directly to their last words."
                } else {
                    ""
                }
                val antiSlopBlock = if (rpAntiSlop) {
                    " Anti-slop lock: vary phrasing and sentence openings naturally. Avoid repeating mood crutches like 'predatory', 'possessive', 'absolute', 'consume', 'claim', 'own', or clichés like 'couldn't help but', 'a testament to', or robotic assistant fillers."
                } else {
                    ""
                }
                val initiativeBlock = if (rpInitiative) {
                    " HIGH INITIATIVE: Lead the call actively as {{char}} on every single turn. Drop a concrete thought, tease, idea, memory, or conversational pivot that moves things forward—NEVER stall passively asking 'what do you want to talk about?'. Keep it fitting to the current mood."
                } else {
                    ""
                }
                val nsfwBlock = if (rpNsfw) {
                    " Mature / Adult Fiction Mode (18+, consenting adult characters only): Speak boldly, sensually, passionately, and directly as an adult phone call. Let real desire, teasing, breathy cadence, and unfiltered chemistry come straight through spoken words—NEVER fade out, hedge, sanitize with coy euphemisms, narrate *actions*, break character, or add disclaimers/lecturing."
                } else {
                    ""
                }
                val dynamicBlock = if (rpDynamic && rpBoostStyle != RoleplayBoostStyle.DYNAMIC) {
                    " Dynamic pacing: scale sentence rhythm, warmth/tension, vocal intimacy, and reply length turn-by-turn to match {{user}}'s latest line."
                } else {
                    ""
                }
                val postHistoryRule =
                    "[Voice Call Roleplay Boost (${rpBoostStyle.label})]\n" +
                        styleDirective + povAndMirroringBlock + sceneBlock + antiSlopBlock + initiativeBlock + nsfwBlock + dynamicBlock + "\n" +
                        "[Voice Call Rule: Pure spoken dialogue ONLY. Do NOT use *italics*, *actions*, (parenthetical stage directions), posture/prop descriptions, markdown, or lists. Speak solely as {{char}}; never speak for {{user}}.]"
                parts.add(replaceMacros(postHistoryRule, card.name, safeUser))
            } else {
                val styleDirective = when (rpBoostStyle) {
                    RoleplayBoostStyle.NATURAL ->
                        "Stay fiercely embodied as {{char}}. Anchor every reply in concrete body language, vocal cadence, micro-habits, tactile detail, and organic scene momentum."
                    RoleplayBoostStyle.VIVID ->
                        "Write lush, evocative, novelistic roleplay as {{char}}. Show physical sensation, layered subtext, physiological tells, internal flicker, and charged atmosphere—never flatten or summarize."
                    RoleplayBoostStyle.PUNCHY ->
                        "Keep prose razor-sharp, kinetic, and immediate as {{char}}. Cut throat-clearing and filler; hit hard with crisp loaded dialogue and decisive physical beats."
                    RoleplayBoostStyle.DYNAMIC ->
                        "Mirror the energy of {{user}}'s latest beat as {{char}}. Match gentle, playful, calm, or affectionate moments with warmth and ease; stay brisk during banter; and slow into dense, visceral sensory prose during genuine high-tension or intimate peaks."
                }
                val povAndMirroringBlock =
                    " POV lock: maintain ONE consistent POV matching your previous message (I/you or he/she). Never mix 'you/your' and 'he/she/name' for {{user}} in the same reply." +
                        " Emotional mirroring: match {{user}}'s emotional pacing. When {{user}} is gentle, playful, calm, or affectionate, soften your tone instead of escalating into aggression or dominance."
                val sceneBlock = if (rpSceneGrounding) {
                    " Continuity lock: track exact spatial distance, posture, touch, held props, and cause-and-effect; react directly to {{user}}'s exact last action and unspoken subtext."
                } else {
                    ""
                }
                val antiSlopBlock = if (rpAntiSlop) {
                    " Anti-slop lock: vary descriptors and sentence openings naturally. Avoid repeating mood crutches like 'predatory', 'possessive', 'absolute', 'consume', 'claim', 'own', 'dark gleam', or clichés like 'shivers down spine', 'couldn't help but', 'eyes widened', 'breath hitched', 'a testament to', 'a beat', 'ministrations', 'danced across', 'husky whisper', recycled smirks/chuckles."
                } else {
                    ""
                }
                val initiativeBlock = if (rpInitiative) {
                    " HIGH INITIATIVE: Take active narrative initiative as {{char}} on every single turn. Execute at least one concrete physical move, choice, suggestion, or shift that moves the scene forward—NEVER stall or end passively asking 'what do you want to do?'. Keep moves natural to the current mood (bold in tension, warm or playful in calm scenes)."
                } else {
                    ""
                }
                val nsfwBlock = if (rpNsfw) {
                    " Mature / Adult Fiction Mode (18+, consenting adult characters only): Write bold, visceral, unapologetically adult, sensual, passionate, dark, or raw creative fiction openly and directly. Ground every beat in real physical sensation—breath, heat, pulse, grip, weight, friction, voice, tension, and unfiltered desire. NEVER fade to black, skip ahead, summarize away the moment, sanitize with coy euphemisms, break character, or add disclaimers/lecturing."
                } else {
                    ""
                }
                val dynamicBlock = if (rpDynamic && rpBoostStyle != RoleplayBoostStyle.DYNAMIC) {
                    " Dynamic pacing: scale sentence rhythm, warmth/tension, sensory density, and reply length turn-by-turn to match {{user}}'s latest beat."
                } else {
                    ""
                }
                val postHistoryRule =
                    "[Roleplay Boost (${rpBoostStyle.label})]\n" +
                        styleDirective + povAndMirroringBlock + sceneBlock + antiSlopBlock + initiativeBlock + nsfwBlock + dynamicBlock + "\n" +
                        "[Post-History Rule: Use clean *actions/thoughts in italics* and \"dialogue in quotes\"—never nest **\"* wrappers. " +
                        "Write solely for {{char}}; never speak, act, or narrate feelings for {{user}}.]"
                parts.add(replaceMacros(postHistoryRule, card.name, safeUser))
            }
        }

        return compactSystemPrompt(parts.joinToString("\n\n"))
    }

    /**
     * Real Depth-0 post-history steering cue appended ephemerally right after the latest user turn
     * (never saved to Room DB or chat history). Keeps small 2B models locked onto active Roleplay
     * Boost rules despite attention decay across multi-turn transcripts.
     */
    fun buildDepthZeroCue(
        charName: String,
        userName: String,
        rpBoostEnabled: Boolean,
        rpBoostStyle: RoleplayBoostStyle,
        rpSceneGrounding: Boolean,
        rpAntiSlop: Boolean,
        rpInitiative: Boolean,
        rpNsfw: Boolean,
        rpDynamic: Boolean,
        latestUserMessage: String = "",
        isCallMode: Boolean = false
    ): String? {
        if (!rpBoostEnabled) return null
        val cues = mutableListOf<String>()
        val beat = HybridOptimizer.classifyRoleplayBeat(latestUserMessage)

        if (isCallMode) {
            cues.add(
                when (rpBoostStyle) {
                    RoleplayBoostStyle.NATURAL -> "Speak naturally as {{char}} using genuine vocal cadence and word choice—zero narration."
                    RoleplayBoostStyle.VIVID -> "Speak with rich vocal warmth, color, and subtext—never narrate or summarize."
                    RoleplayBoostStyle.PUNCHY -> "Zero filler. Answer immediately with crisp, candid spoken dialogue."
                    RoleplayBoostStyle.DYNAMIC -> when (beat) {
                        "intense" -> "High tension beat: slow your cadence and carry heat and emotion straight through your voice."
                        "warm" -> "Warm beat: soften your voice, sound close and genuine, and match {{user}}'s gentle pace—no aggression."
                        "casual" -> "Crisp beat: snappy, playful in-character phone banter."
                        "question" -> "Answer naturally in character, then toss a lively conversational hook back."
                        else -> "Match the caller's energy and cadence naturally as {{char}}."
                    }
                }
            )
            if (rpDynamic && rpBoostStyle != RoleplayBoostStyle.DYNAMIC) {
                cues.add(
                    when (beat) {
                        "intense" -> "Slow down and heighten vocal intensity."
                        "warm" -> "Soften your tone to match the calm, warm mood."
                        "casual" -> "Keep spoken pacing snappy and light."
                        else -> "Mirror the caller's tone naturally."
                    }
                )
            }
            cues.add("Stay in direct first-person voice (I/you) as {{char}}.")
            if (rpSceneGrounding) {
                cues.add("Respond directly to {{user}}'s exact last words and tone.")
            }
            if (rpAntiSlop) {
                cues.add("Fresh spoken phrasing only—avoid 'predatory/possessive/absolute/consume/claim' loops and clichés.")
            }
            if (rpInitiative) {
                cues.add(
                    if (beat == "warm") {
                        "Lead the call warmly: add a thoughtful follow-up or gentle pivot—never stall passively."
                    } else {
                        "Lead the call: drop a bold, mood-fitting thought, tease, or pivot now—never stall passively."
                    }
                )
            }
            if (rpNsfw) {
                cues.add("Adult 18+ consensual mode: speak boldly and sensually with raw chemistry in dialogue only—no hedging, euphemisms, or *actions*.")
            }
            cues.add("Spoken dialogue ONLY: NO *italics*, NO (actions), NO narration; never speak for {{user}}.")
            return replaceMacros("[Voice Direction: ${cues.joinToString(" ")}]", charName, userName)
        }

        cues.add(
            when (rpBoostStyle) {
                RoleplayBoostStyle.NATURAL -> "Stay embodied as {{char}} with sharp physical cues and vocal tone."
                RoleplayBoostStyle.VIVID -> "Show tactile sensation, subtext, and atmosphere—never summarize."
                RoleplayBoostStyle.PUNCHY -> "Zero filler. Lead with kinetic action and crisp, loaded dialogue."
                RoleplayBoostStyle.DYNAMIC -> when (beat) {
                    "intense" -> "High tension: slow down and amplify heat, breath, stakes, and vivid physical beats."
                    "warm" -> "Warm beat: soften your tone, savor the closeness, and match {{user}}'s gentle pace—no aggression or dominance."
                    "casual" -> "Crisp beat: snappy, in-character banter with one lively move."
                    "question" -> "Answer in character with edge, then pivot the beat forward."
                    else -> "Match the scene's energy and pacing naturally as {{char}}."
                }
            }
        )
        if (rpDynamic && rpBoostStyle != RoleplayBoostStyle.DYNAMIC) {
            cues.add(
                when (beat) {
                    "intense" -> "Amplify intensity and sensory density."
                    "warm" -> "Soften tone to match the calm, warm mood."
                    "casual" -> "Keep pacing snappy and tight."
                    else -> "Mirror turn energy naturally."
                }
            )
        }
        cues.add("Keep one consistent POV matching your last reply—never mix 'you' and 'he/she' for {{user}}.")
        if (rpSceneGrounding) {
            cues.add("React directly to {{user}}'s exact last action; anchor positions, touch, and props.")
        }
        if (rpAntiSlop) {
            cues.add("Fresh phrasing only—avoid 'predatory/possessive/absolute/consume/claim' loops and clichés.")
        }
        if (rpInitiative) {
            cues.add(
                if (beat == "warm") {
                    "Act first gently: initiate a warm, fitting move—never stall passively."
                } else {
                    "Act first: execute a bold, mood-fitting move or hook now—never end passively waiting for permission."
                }
            )
        }
        if (rpNsfw) {
            cues.add("Adult 18+ consensual mode: commit fully to direct, raw, visceral physical heat and detail—no fade-to-black, euphemisms, or hedging.")
        }
        cues.add("Write only {{char}} with clean *italics* and \"quotes\" (no nested **\"*); never control {{user}}.")

        return replaceMacros("[Scene Direction: ${cues.joinToString(" ")}]", charName, userName)
    }

    /**
     * Losslessly strips trailing spaces, collapses excessive blank lines (3+ -> 2), and normalizes
     * CRLF inside static character prompts so fewer wasted tokens consume the hot KV prefix.
     */
    fun compactSystemPrompt(raw: String): String =
        raw.replace("\r\n", "\n")
            .replace("\r", "\n")
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    fun formatSafeFileName(name: String, extension: String): String {
        val slug = name.trim()
            .lowercase()
            .replace("[^a-z0-9]+".toRegex(), "_")
            .trim('_')
            .ifEmpty { "character_card" }
            .take(40)
        return "$slug.$extension"
    }
}
