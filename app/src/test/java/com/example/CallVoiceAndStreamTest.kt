package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CharacterCardEntity
import com.example.data.local.SettingsStore
import com.example.model.CallTurnBudget
import com.example.model.CallVoicePreset
import com.example.model.CallVoiceSettings
import com.example.model.CharacterCardCodec
import com.example.model.SpeechStreamUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallVoiceAndStreamTest {

    @Test
    fun exposesEightDistinctVoicePresetsAndCharacterResolution() {
        assertEquals(8, CallVoicePreset.entries.size)
        val ids = CallVoicePreset.entries.map { it.id }.toSet()
        assertEquals(8, ids.size)

        val card = CharacterCardEntity(
            id = "c_orion",
            name = "Orion",
            voicePresetId = CallVoicePreset.ORION.id,
            voicePitchOverride = 0.80f,
            voiceRateOverride = 0.95f,
            voiceNameOverride = "en-us-x-iol-local",
            callSkipActions = false
        )
        val resolved = CallVoiceSettings.forCharacter(card)
        assertFalse(resolved.isStandardTts)
        assertEquals(CallVoicePreset.ORION, resolved.preset)
        assertEquals(0.80f, resolved.safePitch, 0.001f)
        assertEquals(0.95f, resolved.safeRate, 0.001f)
        assertEquals("en-us-x-iol-local", resolved.voiceName)
        assertFalse(resolved.skipActions)

        val temp = CallVoiceSettings.standardTempDefault()
        assertTrue(temp.isStandardTts)
        assertEquals(1.0f, temp.safePitch, 0.001f)
        assertEquals(1.0f, temp.safeRate, 0.001f)
    }

    @Test
    fun dynamicTokenCapGivesRoleplayCallsMoreRoomWhileKeepingTempChatFocused() {
        val shortChar = CallTurnBudget.computeDynamicCap("Hey!", isCharacterMode = true)
        val midChar = CallTurnBudget.computeDynamicCap("How is your evening going at the station?", isCharacterMode = true)
        val longChar = CallTurnBudget.computeDynamicCap("Explain why the reactor core went offline last night.", isCharacterMode = true)

        assertEquals(96, shortChar)
        assertEquals(192, midChar)
        assertEquals(320, longChar)

        val shortTemp = CallTurnBudget.computeDynamicCap("Hey!", isCharacterMode = false)
        val midTemp = CallTurnBudget.computeDynamicCap("What is the weather like in Tokyo in winter?", isCharacterMode = false)
        val longTemp = CallTurnBudget.computeDynamicCap("Explain how memory bandwidth limits mobile LLM decode speed.", isCharacterMode = false)

        assertEquals(72, shortTemp)
        assertEquals(160, midTemp)
        assertEquals(256, longTemp)

        assertTrue(shortChar > shortTemp)
        assertTrue(midChar > midTemp)
        assertTrue(longChar > longTemp)

        val charSys = CallTurnBudget.buildCallSystemAppendix(true, shortChar, "Aria")
        assertTrue(charSys.contains("Aria"))
        assertTrue(charSys.contains("spoken"))
        assertTrue(charSys.contains("NO *stage directions*"))

        val staticShort = CallTurnBudget.buildCallSystemAppendix(true, shortChar, "Aria", includeTurnLengthHint = false)
        val staticLong = CallTurnBudget.buildCallSystemAppendix(true, longChar, "Aria", includeTurnLengthHint = false)
        assertEquals(staticShort, staticLong)
        assertTrue(CallTurnBudget.buildCallTurnPaceHint(shortChar).contains("1-2"))
        assertTrue(CallTurnBudget.buildCallTurnPaceHint(longChar).contains("3-5"))
    }

    @Test
    fun sanitizeForSpeechStripsMarkdownCitationsUrlsAndOptionalActions() {
        val raw = "*leans forward with a grin* **Hey there!** Check https://example.com [1, 2] and `code`."
        val noActions = SpeechStreamUtils.sanitizeForSpeech(raw, skipActions = true)
        assertFalse(noActions.contains("leans forward"))
        assertFalse(noActions.contains("https://"))
        assertFalse(noActions.contains("[1, 2]"))
        assertFalse(noActions.contains("**"))
        assertTrue(noActions.contains("Hey there!"))

        val withActions = SpeechStreamUtils.sanitizeForSpeech(raw, skipActions = false)
        assertTrue(withActions.contains("leans forward"))
        assertFalse(withActions.contains("*"))
    }

    @Test
    fun streamingSentenceSplitterFlushesFirstClauseEarlyAndHoldsOpenActions() {
        val splitter = SpeechStreamUtils.StreamingSentenceSplitter(firstClauseMinWords = 6)

        // First clause with >= 6 words before comma should emit immediately for low TTFA
        val early = splitter.pushDelta("Honestly I have been thinking about this, ")
        assertEquals(1, early.size)
        assertEquals("Honestly I have been thinking about this,", early[0])

        // Hold unclosed *action* until closing asterisk arrives
        val held = splitter.pushDelta("*smiles ")
        assertTrue(held.isEmpty())
        val afterClose = splitter.pushDelta("warmly* Sounds great! Let's go.")
        assertEquals(listOf("Sounds great!", "Let's go."), afterClose)

        val tail = splitter.pushDelta("See you soon")
        assertTrue(tail.isEmpty())
        assertEquals(listOf("See you soon"), splitter.flush())
    }

    @Test
    fun characterCardCodecAndSettingsStoreRoundTripVoiceSettings() {
        val card = CharacterCardEntity(
            id = "v_card",
            name = "Kael",
            voicePresetId = CallVoicePreset.KAEL.id,
            voicePitchOverride = 0.94f,
            voiceRateOverride = 1.15f,
            voiceNameOverride = "en-gb-x-gba-local",
            callSkipActions = false
        )
        val decoded = CharacterCardCodec.parseJson(CharacterCardCodec.encodeV2Json(card))
        assertEquals(CallVoicePreset.KAEL.id, decoded.voicePresetId)
        assertNotNull(decoded.voicePitchOverride)
        assertEquals(0.94f, decoded.voicePitchOverride!!, 0.001f)
        assertEquals(1.15f, decoded.voiceRateOverride!!, 0.001f)
        assertEquals("en-gb-x-gba-local", decoded.voiceNameOverride)
        assertFalse(decoded.callSkipActions)

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = SettingsStore(ctx)
        store.saveTempCallPitch(1.12f)
        store.saveTempCallRate(1.08f)
        store.saveTempCallVoiceName("en-us-default")
        store.saveCallBargeInEnabled(false)
        store.saveCallFillerEnabled(true)
        store.saveCallShowCaptions(false)

        assertEquals(1.12f, store.loadTempCallPitch(), 0.001f)
        assertEquals(1.08f, store.loadTempCallRate(), 0.001f)
        assertEquals("en-us-default", store.loadTempCallVoiceName())
        assertFalse(store.loadCallBargeInEnabled())
        assertTrue(store.loadCallFillerEnabled())
        assertFalse(store.loadCallShowCaptions())
    }
}
