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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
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

    /**
     * Extracts Base64-encoded JSON from PNG `tEXt` (or uncompressed `iTXt`) chunk.
     * Prefers `ccv3` if present, otherwise `chara`.
     */
    fun extractCardJsonFromPng(pngBytes: ByteArray): String? {
        if (!isPng(pngBytes)) return null
        var pos = PNG_SIGNATURE.size
        var charaB64: String? = null
        var ccv3B64: String? = null

        while (pos + 8 <= pngBytes.size) {
            val length = ByteBuffer.wrap(pngBytes, pos, 4).int
            if (length < 0 || pos + 12 + length > pngBytes.size) break
            val type = String(pngBytes, pos + 4, 4, StandardCharsets.US_ASCII)
            val dataStart = pos + 8
            val dataEnd = dataStart + length

            if (type == "tEXt") {
                var nul = -1
                for (i in dataStart until dataEnd) {
                    if (pngBytes[i] == 0.toByte()) {
                        nul = i
                        break
                    }
                }
                if (nul > dataStart) {
                    val key = String(pngBytes, dataStart, nul - dataStart, StandardCharsets.ISO_8859_1)
                    val value = String(pngBytes, nul + 1, dataEnd - (nul + 1), StandardCharsets.ISO_8859_1)
                    if (key.equals("ccv3", ignoreCase = true)) {
                        ccv3B64 = value
                    } else if (key.equals("chara", ignoreCase = true)) {
                        charaB64 = value
                    }
                }
            } else if (type == "iTXt") {
                var nul = -1
                for (i in dataStart until dataEnd) {
                    if (pngBytes[i] == 0.toByte()) {
                        nul = i
                        break
                    }
                }
                if (nul > dataStart && nul + 2 < dataEnd) {
                    val key = String(pngBytes, dataStart, nul - dataStart, StandardCharsets.ISO_8859_1)
                    val compressionFlag = pngBytes[nul + 1].toInt()
                    if (compressionFlag == 0) {
                        var cursor = nul + 3 // skip compressionFlag + compressionMethod
                        // skip languageTag null-terminated
                        while (cursor < dataEnd && pngBytes[cursor] != 0.toByte()) cursor++
                        cursor++
                        // skip translatedKeyword null-terminated
                        while (cursor < dataEnd && pngBytes[cursor] != 0.toByte()) cursor++
                        cursor++
                        if (cursor < dataEnd) {
                            val value = String(pngBytes, cursor, dataEnd - cursor, StandardCharsets.UTF_8)
                            if (key.equals("ccv3", ignoreCase = true)) {
                                ccv3B64 = value
                            } else if (key.equals("chara", ignoreCase = true)) {
                                charaB64 = value
                            }
                        }
                    }
                }
            } else if (type == "IEND") {
                break
            }

            pos = dataEnd + 4 // skip CRC
        }

        val chosen = ccv3B64 ?: charaB64 ?: return null
        val cleaned = chosen.replace("\\s+".toRegex(), "")
        val decoded = Base64.decode(cleaned, Base64.DEFAULT)
        return String(decoded, StandardCharsets.UTF_8)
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
        rpAntiSlop: Boolean = true
    ): String {
        val safeUser = userName.trim().ifEmpty { "User" }
        val parts = mutableListOf<String>()

        if (card.systemPrompt.isNotBlank()) {
            parts.add(replaceMacros(card.systemPrompt.trim(), card.name, safeUser))
        } else {
            parts.add(
                "Roleplay as ${card.name}. Stay fully in character, respond naturally to $safeUser, " +
                    "and never speak or act on behalf of $safeUser."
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
            val styleDirective = when (rpBoostStyle) {
                RoleplayBoostStyle.NATURAL ->
                    "Stay deeply embodied as {{char}}. Drive the scene forward with concrete sensory cues, body language, vocal tone, and distinct quirks."
                RoleplayBoostStyle.VIVID ->
                    "Write evocative, novelistic roleplay as {{char}}. Layer emotional subtext, internal reactions, micro-expressions, and tactile atmosphere while progressing the scene."
                RoleplayBoostStyle.PUNCHY ->
                    "Keep prose brisk, sharp, and grounded as {{char}}. Favor crisp dialogue, decisive physical action, and immediate stakes over filler."
            }
            val sceneBlock = if (rpSceneGrounding) {
                " Track spatial positions, held items, and cause-and-effect continuity; read {{user}}'s subtext and introduce organic reactions or complications."
            } else {
                ""
            }
            val antiSlopBlock = if (rpAntiSlop) {
                " Vary sentence openings and avoid recycled stock clichés ('shivers down spine', 'couldn't help but', 'a testament to', 'a beat')."
            } else {
                ""
            }
            val postHistoryRule =
                "[Roleplay Boost (${rpBoostStyle.label})]\n" +
                    styleDirective + sceneBlock + antiSlopBlock + "\n" +
                    "[Post-History Rule: Output *actions/thoughts in italics* and \"dialogue in quotes\". " +
                    "Write solely for {{char}}; never speak, act, or narrate feelings for {{user}}.]"
            parts.add(replaceMacros(postHistoryRule, card.name, safeUser))
        }

        return compactSystemPrompt(parts.joinToString("\n\n"))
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
