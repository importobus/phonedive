# jarvis-latency-kit

A small, pure-Kotlin kit with four latency and reliability features ported from **phonedive** (Swift, iOS)
for use in **Jarvis-OS** (Kotlin, Android). It has no Android dependencies, so it can be copied into the
Jarvis-OS source tree as-is.

**Status: written but NOT compiled or tested.** This sandbox has no JDK, and Maven repositories are not
on the allowed network list. Run `gradle test` in a project that has `kotlinx-coroutines-core` and
`kotlin-test` before you rely on it.

## Files

| File | What it does | phonedive source | Jarvis-OS target |
|---|---|---|---|
| `HedgedCall.kt` | `hedged(...)`: sends a duplicate idempotent request after 2.2 s and returns the first success. Losing attempts are cancelled. | `Planners.swift` → `PlannerHTTP.hedgedBytes` | `GeminiClient.postGenerateContentBody` (wraps the OkHttp call) |
| `ModelFallbackChain.kt` | Ordered model list. Falls back on 404/429/500/503 or IO errors, and remembers the model that worked. | `ContentView` backup menu, OpenRouter latency routing | `SecureVault.getModelName` → a chain of models |
| `InstantCommands.kt` | Whole-utterance matcher for stop/wait/resume/quiet/talk (EN + AR). Handled on-device with no model call. | `Commands.swift` → `QuickCommandMatcher` | Before the Gemini call in `CommandGrammar` / voice input. It should interrupt TTS and Live audio flushing. |
| `LatencyMetrics.kt` | `JARVIS_METRIC name=… ms=…` lines, plus `summarize` for p50/p95. | `tools/benchmark.py` + `PD_METRIC` | Wrap Gemini calls, Live first-audio, and TTS start |

## Deliberate choices

- **Hedging is only for idempotent calls.** A `generateContent` request is safe to repeat. Actions that
  change the phone (taps, sends, payments) must not be hedged.
- **Ambiguous phrases are excluded** from `InstantCommands` ("بس", "خلص", "خلاص", "ارجع"). They appear
  in normal sentences and would fire by accident.
- **Hedging is off for the Live (WebSocket) session.** A Live session is stateful, so duplicating it is wrong.

## Not included (on purpose)

- Set-of-Marks and screen-settle: Jarvis-OS already has `AppUiMapper`, `ScreenXRay`, and `ActionEngine`.
  They need a separate read of the existing code before porting.
- Claude bridge and warm-spare process pool: not relevant to a cloud Gemini app.
- Cross-provider memory: Jarvis-OS uses one provider, so the value is smaller. A character-based cap on
  `chatHistory` could be added later.
