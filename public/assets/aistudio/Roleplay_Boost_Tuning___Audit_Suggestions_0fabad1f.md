# Roleplay Boost — Audit & Tuning Suggestions

**Evaluated Logs:**
1. `conversation nsfw1 all settings dynamic.txt` (Kylar, 33 msgs — `DYNAMIC` + `High Initiative` + `Mature/NSFW`)
2. `conversation balance, no initiative.txt` (Kylar, 7 msgs — Balanced, `High Initiative` OFF)
3. `nsfw conversation all settings dynamich.txt` (Yuki, 41 msgs — `DYNAMIC` + `High Initiative` + `Mature/NSFW`)

**Model:** Gemma 4 E2B (4-bit `.litertlm`) in Agnite RT

---

## 1. What Is Working Well
* **Strong Character Voice Retention (Yuki):** Unlike Kylar, Yuki stayed completely in-character for all 41 messages (*tehee, doki doki, nyaa~, uwu*, cutesy surface vs. possessive edge). The upgraded Roleplay Boost gives E2B noticeably richer sensory detail and paragraph pacing.
* **Clear Initiative Separation:** Turning `High Initiative` OFF (`Kylar balanced`) cleanly left the next physical move to the user, whereas turning it ON (`Yuki` / `Kylar dynamic`) pushed the scene forward autonomously.
* **Context Shift Stability:** Both 33-message and 41-message logs held their core premise (`shrine`, `curry`, `locked room`) without crashing or breaking persona.

---

## 2. Issues Observed Across Both `DYNAMIC` Logs

| Issue | Observed Examples | Likely Root Cause |
| :--- | :--- | :--- |
| **1. Pronoun / POV Drift** | **Yuki:** Switches between *"you / your arm"* and *"him / his cheek / Nen"* mid-scene.<br>**Kylar:** Mixes *"her body"* and *"your body"* in the same sentence. | High dynamic temperature loosens E2B's POV tracking between paragraphs. |
| **2. Style / Keyword Loop ("Predatory / Possessive")** | Both Kylar and Yuki heavily reuse the exact same cluster: *predatory, possessive, absolute, consuming, claim, own, dark gleam*. | `High Initiative` + `DYNAMIC` over-rewards "escalate/dominate" phrasing and overrides softer emotional turns. |
| **3. Short-Term Memory / Scene Reset** | **Yuki (final turn):** After agreeing to go make curry while Nen waits, Yuki immediately acts like Nen *just walked in the door* (*"so excited when you came home!"*) and asks *"Are you sad?"* | Likely triggered by a Context Shift boundary or high-temp sampling losing track of the last 2 turns. |
| **4. Markdown & Punctuation Corruption** | **Kylar:** Stray `]*`, `)*`, `\"*`, nested `**"*Feel it,*"**`.<br>**Yuki:** Occasional dangling quotes/asterisks (`*Kyaa!* "*`). | `NoRepeatNgramConfig(4)` penalizes repeated formatting tokens (`*"`, `**`), forcing malformed substitutions. |
| **5. High-Temp Word Salad** | **Kylar:** *"his other face plunges into yours"*, *"Nen inscription scratched on his flesh"*, *"beneath his sweater"*. | Stacked `temperature` + `topK` + `repetitionPenalty` pushing a 2B model into noisy probability tails. |

---

## 3. Recommended Fixes (Highest Impact First)

### A. Sampler Adjustments (`HybridOptimizer.kt`)
* **Cap `DYNAMIC` Temperature:** Keep the ceiling around **`0.90–1.05`** during intense/emotional beats instead of spiking higher.
* **Gentle `RepetitionPenalty`:** Keep it in the **`1.05–1.08`** range so the model doesn't swap normal words (*hand/mouth*) for broken ones (*face*).
* **Loosen or Disable `NoRepeatNgramConfig(4)`:** Because 4-gram blocking hits Markdown wrappers (`*"`, `**`, `."`), lowering it or relying on `RepetitionPenalty` alone will immediately clean up stray brackets and broken italics.

### B. Compact System-Prompt Rules (`buildRoleplayBoosterSystemBlock()`)
Add these 3 short guardrails to the Roleplay Boost block:

1. **POV Lock:**
   > *"Maintain one consistent POV matching your previous message (`I/you` or `he/she`). Never mix `you` and `he/she` for the user in the same reply."*
2. **Emotional Mirroring (Softens `High Initiative`):**
   > *"Match the user's emotional pacing. When the user is gentle, playful, calm, or affectionate, soften your tone instead of escalating into aggression or dominance."*
3. **Anti-Loop / Grounding:**
   > *"Vary descriptors naturally—avoid repeating words like 'predatory', 'possessive', 'absolute', or 'consume'. React directly to the user's exact last action."*

### C. Context Shift Safety Check
* If the sudden *"welcome home"* reset at the end of Yuki's log happened right after a shift, ensure `n_keep` / recent-turn preservation keeps at least the **last 4–6 turns** untouched before discarding middle turns so active sub-scenes (like *"making curry"*) aren't cut off mid-beat.

---

## 4. Quick A/B Test Checklist
1. Re-run **Yuki** with `DYNAMIC` capped + `NoRepeatNgram` loosened.
2. Check if `"her/him/you"` mixing disappears over a 30+ message run.
3. Send a soft/calm line mid-scene (*"Let's just cuddle and eat curry"*) and verify the model **matches the calm tone** instead of snapping back to *"predatory / possessive"*.