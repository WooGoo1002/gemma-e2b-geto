package com.example.model

import com.example.engine.KokoroPackVariant
import java.util.Locale

/**
 * Clean catalog of Kokoro-82M neural voices (all 54 speakers in multi-lang v1.0,
 * plus exact mapping for the 11-speaker English v0.19 pack) and a human-readable
 * formatter for cryptic Android System TTS voice IDs (like "en-us-x-sfg-local").
 */
data class NeuralVoiceOption(
    val id: String,
    val displayName: String,
    val group: String,
    val accentLabel: String,
    val gender: String,
    val vibe: String,
    val sidMultiLang: Int,
    val sidEnV019: Int? = null,
    val featuredPresetId: String? = null
) {
    fun speakerIdFor(variant: KokoroPackVariant): Int = when (variant) {
        KokoroPackVariant.KITTEN_NANO_V0_8 -> sidMultiLang.coerceIn(0, 7)
        KokoroPackVariant.MULTI_LANG_V1_0 -> sidMultiLang
        KokoroPackVariant.EN_V0_19 -> sidEnV019 ?: sidMultiLang.coerceIn(0, 10)
    }

    val sampleLine: String
        get() = when (group) {
            "Japanese" -> "Hello! I'm $displayName. Ready whenever you want to talk."
            "Mandarin" -> "Hi there, I'm $displayName. Let's have a great conversation."
            else -> "Hey, I'm $displayName. Ready to chat whenever you are."
        }
}

data class CleanSystemVoice(
    val rawName: String,
    val displayName: String,
    val groupLabel: String,
    val localeTag: String,
    val isOffline: Boolean,
    val isFemaleHint: Boolean
)

data class RawSystemVoiceInput(
    val name: String,
    val languageTag: String,
    val isNetworkRequired: Boolean
)

object VoiceCatalog {
    const val NEURAL_VOICE_PREFIX = "kokoro:"

    fun encodeNeuralVoice(sid: Int): String = "$NEURAL_VOICE_PREFIX$sid"

    fun isNeuralVoiceId(voiceName: String?): Boolean =
        !voiceName.isNullOrBlank() && voiceName.startsWith(NEURAL_VOICE_PREFIX)

    fun parseNeuralSid(voiceName: String?): Int? {
        if (!isNeuralVoiceId(voiceName)) return null
        return voiceName!!.removePrefix(NEURAL_VOICE_PREFIX).trim().toIntOrNull()
    }

    /**
     * All 54 verified speaker IDs from official Sherpa-ONNX Kokoro v1.0 generate_voices_bin.py.
     */
    val ALL_NEURAL_VOICES: List<NeuralVoiceOption> = listOf(
        // American English — Female (0..10)
        NeuralVoiceOption("af_alloy", "Alloy", "American", "US English", "Female", "Clear & balanced", 0),
        NeuralVoiceOption("af_aoede", "Aoede", "American", "US English", "Female", "Smooth & melodic", 1),
        NeuralVoiceOption("af_bella", "Bella", "American", "US English", "Female", "Bright & lively", 2, sidEnV019 = 1, featuredPresetId = "aria"),
        NeuralVoiceOption("af_heart", "Heart", "American", "US English", "Female", "Warm & expressive", 3, sidEnV019 = 0, featuredPresetId = "nova"),
        NeuralVoiceOption("af_jessica", "Jessica", "American", "US English", "Female", "Friendly & crisp", 4),
        NeuralVoiceOption("af_kore", "Kore", "American", "US English", "Female", "Steady & natural", 5),
        NeuralVoiceOption("af_nicole", "Nicole", "American", "US English", "Female", "Soft & whispery", 6, sidEnV019 = 2, featuredPresetId = "sora"),
        NeuralVoiceOption("af_nova", "Nova", "American", "US English", "Female", "Clean & upbeat", 7),
        NeuralVoiceOption("af_river", "River", "American", "US English", "Female", "Calm & relaxed", 8),
        NeuralVoiceOption("af_sarah", "Sarah", "American", "US English", "Female", "Gentle & steady", 9, sidEnV019 = 3),
        NeuralVoiceOption("af_sky", "Sky", "American", "US English", "Female", "Light & airy", 10, sidEnV019 = 4),

        // American English — Male (11..19)
        NeuralVoiceOption("am_adam", "Adam", "American", "US English", "Male", "Calm & grounded", 11, sidEnV019 = 5, featuredPresetId = "atlas"),
        NeuralVoiceOption("am_echo", "Echo", "American", "US English", "Male", "Smooth & mellow", 12),
        NeuralVoiceOption("am_eric", "Eric", "American", "US English", "Male", "Casual & warm", 13),
        NeuralVoiceOption("am_fenrir", "Fenrir", "American", "US English", "Male", "Bold & energetic", 14, featuredPresetId = "kael"),
        NeuralVoiceOption("am_liam", "Liam", "American", "US English", "Male", "Youthful & clear", 15),
        NeuralVoiceOption("am_michael", "Michael", "American", "US English", "Male", "Rich & narrator", 16, sidEnV019 = 6),
        NeuralVoiceOption("am_onyx", "Onyx", "American", "US English", "Male", "Deep & dramatic", 17),
        NeuralVoiceOption("am_puck", "Puck", "American", "US English", "Male", "Sharp & playful", 18, featuredPresetId = "vex"),
        NeuralVoiceOption("am_santa", "Santa", "American", "US English", "Male", "Jolly & booming", 19),

        // British English — Female (20..23)
        NeuralVoiceOption("bf_alice", "Alice", "British", "UK English", "Female", "Polite & crisp", 20),
        NeuralVoiceOption("bf_emma", "Emma", "British", "UK English", "Female", "Soft & poised", 21, sidEnV019 = 7, featuredPresetId = "lyra"),
        NeuralVoiceOption("bf_isabella", "Isabella", "British", "UK English", "Female", "Refined & gentle", 22, sidEnV019 = 8),
        NeuralVoiceOption("bf_lily", "Lily", "British", "UK English", "Female", "Bright & playful", 23),

        // British English — Male (24..27)
        NeuralVoiceOption("bm_daniel", "Daniel", "British", "UK English", "Male", "Measured & smart", 24),
        NeuralVoiceOption("bm_fable", "Fable", "British", "UK English", "Male", "Storyteller tone", 25),
        NeuralVoiceOption("bm_george", "George", "British", "UK English", "Male", "Deep & cultured", 26, sidEnV019 = 9, featuredPresetId = "orion"),
        NeuralVoiceOption("bm_lewis", "Lewis", "British", "UK English", "Male", "Warm & classic", 27, sidEnV019 = 10),

        // Spanish (28, 29, 53)
        NeuralVoiceOption("ef_dora", "Dora", "European", "Spanish", "Female", "Warm & clear", 28),
        NeuralVoiceOption("em_alex", "Alex", "European", "Spanish", "Male", "Natural & calm", 29),
        NeuralVoiceOption("em_santa", "Mateo", "European", "Spanish", "Male", "Deep & warm", 53),

        // French (30)
        NeuralVoiceOption("ff_siwis", "Siwis", "European", "French", "Female", "Soft & articulate", 30),

        // Hindi (31..34)
        NeuralVoiceOption("hf_alpha", "Ananya", "European", "Hindi", "Female", "Clear & steady", 31),
        NeuralVoiceOption("hf_beta", "Meera", "European", "Hindi", "Female", "Warm & lively", 32),
        NeuralVoiceOption("hm_omega", "Rohan", "European", "Hindi", "Male", "Calm & clear", 33),
        NeuralVoiceOption("hm_psi", "Arjun", "European", "Hindi", "Male", "Confident & deep", 34),

        // Italian (35..36)
        NeuralVoiceOption("if_sara", "Sara", "European", "Italian", "Female", "Expressive & warm", 35),
        NeuralVoiceOption("im_nicola", "Nicola", "European", "Italian", "Male", "Smooth & rich", 36),

        // Japanese (37..41)
        NeuralVoiceOption("jf_alpha", "Aoi", "Japanese", "Japanese", "Female", "Bright & gentle", 37),
        NeuralVoiceOption("jf_gongitsune", "Hana", "Japanese", "Japanese", "Female", "Soft storyteller", 38),
        NeuralVoiceOption("jf_nezumi", "Mio", "Japanese", "Japanese", "Female", "Sweet & light", 39),
        NeuralVoiceOption("jf_tebukuro", "Yui", "Japanese", "Japanese", "Female", "Calm & delicate", 40),
        NeuralVoiceOption("jm_kumo", "Ren", "Japanese", "Japanese", "Male", "Quiet & grounded", 41),

        // Portuguese (42..44)
        NeuralVoiceOption("pf_dora", "Camila", "European", "Portuguese", "Female", "Warm & smooth", 42),
        NeuralVoiceOption("pm_alex", "Lucas", "European", "Portuguese", "Male", "Easygoing & clear", 43),
        NeuralVoiceOption("pm_santa", "Bruno", "European", "Portuguese", "Male", "Rich & mellow", 44),

        // Mandarin (45..52)
        NeuralVoiceOption("zf_xiaobei", "Xiaobei", "Mandarin", "Chinese", "Female", "Bright & friendly", 45),
        NeuralVoiceOption("zf_xiaoni", "Xiaoni", "Mandarin", "Chinese", "Female", "Gentle & light", 46),
        NeuralVoiceOption("zf_xiaoxiao", "Xiaoxiao", "Mandarin", "Chinese", "Female", "Warm & natural", 47),
        NeuralVoiceOption("zf_xiaoyi", "Xiaoyi", "Mandarin", "Chinese", "Female", "Clear & lively", 48),
        NeuralVoiceOption("zm_yunjian", "Yunjian", "Mandarin", "Chinese", "Male", "Strong & clear", 49),
        NeuralVoiceOption("zm_yunxi", "Yunxi", "Mandarin", "Chinese", "Male", "Smooth & upbeat", 50),
        NeuralVoiceOption("zm_yunxia", "Yunxia", "Mandarin", "Chinese", "Male", "Soft & calm", 51),
        NeuralVoiceOption("zm_yunyang", "Yunyang", "Mandarin", "Chinese", "Male", "Steady & poised", 52),
    )

    /**
     * 8 standout curated character voices shown front-and-center in the Neural picker.
     * Mapped cleanly to legacy CallVoicePreset IDs so existing Room DB cards keep working.
     */
    val CURATED_CHARACTER_VOICES: List<NeuralVoiceOption> = listOf(
        "nova", "atlas", "aria", "orion", "lyra", "kael", "sora", "vex"
    ).mapNotNull { pid ->
        ALL_NEURAL_VOICES.firstOrNull { it.featuredPresetId == pid }
    }

    /**
     * Verified 8-speaker KittenTTS Nano v0.8 INT8 catalog (generate_voices_bin.py order):
     * 0=expr-voice-2-m, 1=expr-voice-2-f, 2=expr-voice-3-m, 3=expr-voice-3-f,
     * 4=expr-voice-4-m, 5=expr-voice-4-f, 6=expr-voice-5-m, 7=expr-voice-5-f.
     */
    val KITTEN_NANO_VOICES: List<NeuralVoiceOption> = listOf(
        NeuralVoiceOption("expr-voice-2-f", "Bella", "American", "US English", "Female", "Warm & expressive", 1, featuredPresetId = "nova"),
        NeuralVoiceOption("expr-voice-2-m", "Jasper", "American", "US English", "Male", "Calm & grounded", 0, featuredPresetId = "atlas"),
        NeuralVoiceOption("expr-voice-3-f", "Luna", "American", "US English", "Female", "Bright & lively", 3, featuredPresetId = "aria"),
        NeuralVoiceOption("expr-voice-3-m", "Bruno", "American", "US English", "Male", "Deep & steady", 2, featuredPresetId = "orion"),
        NeuralVoiceOption("expr-voice-4-f", "Rosie", "American", "US English", "Female", "Soft & poised", 5, featuredPresetId = "lyra"),
        NeuralVoiceOption("expr-voice-4-m", "Hugo", "American", "US English", "Male", "Bold & energetic", 4, featuredPresetId = "kael"),
        NeuralVoiceOption("expr-voice-5-f", "Kiki", "American", "US English", "Female", "Gentle & light", 7, featuredPresetId = "sora"),
        NeuralVoiceOption("expr-voice-5-m", "Leo", "American", "US English", "Male", "Sharp & playful", 6, featuredPresetId = "vex")
    )

    val NEURAL_GROUP_ORDER = listOf("American", "British", "Japanese", "Mandarin", "European")

    fun featuredFor(variant: KokoroPackVariant): List<NeuralVoiceOption> = when (variant) {
        KokoroPackVariant.KITTEN_NANO_V0_8 -> KITTEN_NANO_VOICES
        else -> CURATED_CHARACTER_VOICES
    }

    fun availableFor(variant: KokoroPackVariant): List<NeuralVoiceOption> = when (variant) {
        KokoroPackVariant.KITTEN_NANO_V0_8 -> KITTEN_NANO_VOICES
        KokoroPackVariant.MULTI_LANG_V1_0 -> ALL_NEURAL_VOICES
        KokoroPackVariant.EN_V0_19 -> ALL_NEURAL_VOICES.filter { it.sidEnV019 != null }
    }

    fun findByPresetId(
        presetId: String?,
        variant: KokoroPackVariant = KokoroPackVariant.MULTI_LANG_V1_0
    ): NeuralVoiceOption {
        val pool = featuredFor(variant)
        if (!presetId.isNullOrBlank()) {
            pool.firstOrNull { it.featuredPresetId.equals(presetId, ignoreCase = true) }
                ?.let { return it }
        }
        return pool.first()
    }

    fun findBySpeakerId(sid: Int, variant: KokoroPackVariant = KokoroPackVariant.MULTI_LANG_V1_0): NeuralVoiceOption? =
        when (variant) {
            KokoroPackVariant.KITTEN_NANO_V0_8 -> KITTEN_NANO_VOICES.firstOrNull { it.sidMultiLang == sid }
            KokoroPackVariant.MULTI_LANG_V1_0 -> ALL_NEURAL_VOICES.firstOrNull { it.sidMultiLang == sid }
            KokoroPackVariant.EN_V0_19 -> ALL_NEURAL_VOICES.firstOrNull { it.sidEnV019 == sid }
        }

    fun resolveNeuralSpeakerId(
        settings: CallVoiceSettings,
        variant: KokoroPackVariant
    ): Int {
        parseNeuralSid(settings.voiceName)?.let { explicitSid ->
            val maxSid = when (variant) {
                KokoroPackVariant.KITTEN_NANO_V0_8 -> 7
                KokoroPackVariant.EN_V0_19 -> 10
                KokoroPackVariant.MULTI_LANG_V1_0 -> 53
            }
            return explicitSid.coerceIn(0, maxSid)
        }
        val option = findByPresetId(settings.preset?.id, variant)
        return option.speakerIdFor(variant)
    }

    fun resolveNeuralDisplayName(
        settings: CallVoiceSettings,
        variant: KokoroPackVariant
    ): String {
        val sid = resolveNeuralSpeakerId(settings, variant)
        return findBySpeakerId(sid, variant)?.displayName
            ?: if (variant == KokoroPackVariant.KITTEN_NANO_V0_8) "Bella" else "Heart"
    }
}

/**
 * Turns cryptic Android TTS engine voice IDs ("en-us-x-tpd-local", "en-gb-x-gba-network",
 * "en-US-language") into clean, deduplicated, grouped labels ("English (US) • Voice 1")
 * sorted with Offline + user-locale voices first so users never have to guess.
 */
object SystemVoiceFormatter {

    fun format(
        rawVoices: List<RawSystemVoiceInput>,
        preferredLocale: Locale = Locale.getDefault()
    ): List<CleanSystemVoice> {
        if (rawVoices.isEmpty()) return emptyList()

        val prefLang = preferredLocale.language.lowercase(Locale.US).ifBlank { "en" }
        val filtered = rawVoices
            .filter { it.name.isNotBlank() && it.languageTag.isNotBlank() }
            .distinctBy { it.name }

        // Keep user's language + English voices when available so the list stays uncluttered
        val sameOrEnglish = filtered.filter { v ->
            val lang = v.languageTag.substringBefore('-').lowercase(Locale.US)
            lang == prefLang || lang == "en"
        }
        val pool = if (sameOrEnglish.isNotEmpty()) sameOrEnglish else filtered

        val prefTag = preferredLocale.toLanguageTag().replace('_', '-').lowercase(Locale.US)
        val sorted = pool.sortedWith(
            compareBy<RawSystemVoiceInput>(
                { it.isNetworkRequired }, // Offline first
                { !it.languageTag.replace('_', '-').equals(prefTag, ignoreCase = true) }, // Exact locale (e.g. en-US) first
                { !it.languageTag.substringBefore('-').equals(prefLang, ignoreCase = true) }, // Same language next
                { humanGroupLabel(it.languageTag) },
                { it.name }
            )
        )

        // Number voices cleanly inside each (group, offline/online) bucket so no ugly codes leak out
        val counters = mutableMapOf<String, Int>()
        return sorted.map { raw ->
            val group = humanGroupLabel(raw.languageTag)
            val key = "$group|${raw.isNetworkRequired}"
            val num = (counters[key] ?: 0) + 1
            counters[key] = num
            val femaleHint = isLikelyFemale(raw.name)
            val toneTag = if (femaleHint) "F" else "M"
            val modeTag = if (raw.isNetworkRequired) "Online" else "Offline"
            CleanSystemVoice(
                rawName = raw.name,
                displayName = "$group • Voice $num ($toneTag)",
                groupLabel = "$group ($modeTag)",
                localeTag = raw.languageTag,
                isOffline = !raw.isNetworkRequired,
                isFemaleHint = femaleHint
            )
        }
    }

    fun humanGroupLabel(languageTag: String): String {
        val parts = languageTag.replace('_', '-').split('-').filter { it.isNotBlank() }
        val lang = parts.getOrNull(0)?.lowercase(Locale.US) ?: "en"
        val region = parts.getOrNull(1)?.uppercase(Locale.US).orEmpty()
        return when (lang) {
            "en" -> when (region) {
                "US" -> "English (US)"
                "GB", "UK" -> "English (UK)"
                "AU" -> "English (AU)"
                "IN" -> "English (IN)"
                "CA" -> "English (CA)"
                "IE" -> "English (IE)"
                "NZ" -> "English (NZ)"
                "SG" -> "English (SG)"
                "ZA" -> "English (ZA)"
                else -> "English"
            }
            "id", "in" -> "Indonesian"
            "ja" -> "Japanese"
            "zh" -> if (region == "TW" || region == "HK") "Chinese (Trad)" else "Chinese"
            "es" -> if (region == "ES") "Spanish (ES)" else "Spanish"
            "fr" -> "French"
            "de" -> "German"
            "it" -> "Italian"
            "pt" -> if (region == "BR") "Portuguese (BR)" else "Portuguese"
            "ko" -> "Korean"
            "hi" -> "Hindi"
            else -> runCatching {
                val loc = Locale.forLanguageTag(languageTag)
                val name = loc.getDisplayLanguage(Locale.ENGLISH).ifBlank { lang.uppercase(Locale.US) }
                if (region.length == 2) "$name ($region)" else name
            }.getOrDefault(languageTag)
        }
    }

    fun isLikelyFemale(name: String): Boolean {
        val n = name.lowercase(Locale.US)
        return n.contains("female") || n.contains("-sfg") || n.contains("-tpd") ||
            n.contains("-iob") || n.contains("-iol") || n.contains("-fis") ||
            n.contains("-rjs") || n.contains("-tpf") || n.contains("wavenet-f") ||
            n.contains("wavenet-c") || n.contains("wavenet-a") || n.contains("samantha") ||
            n.contains("karen") || n.contains("serena") || n.contains("emma") ||
            n.contains("aria") || n.contains("jenny")
    }
}
