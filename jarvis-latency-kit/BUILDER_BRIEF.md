# Builder brief: phonedive-inspired improvements for JARVIS OS

**Target:** `importobus/Jarvis-OS` (Android, Kotlin, Gradle). **Audience:** the build agent.
**Source references:** `jarvis-latency-kit/` in `importobus/phonedive` (branch `arena/d7506e1d-phonedive`).
The kit is pure Kotlin. Use it as a reference and adapt it to the Jarvis code. Do not copy the phonedive
Swift code, and do not replace Jarvis modules wholesale.

---

## 0. Ground rules (read first)

1. **Keep the Clean Core contract.** UI code calls `JarvisFacade` only. Do not add direct calls from UI to
   `GeminiClient`, `JarvisDb`, or `ActionEngine` (see `UI_HANDOFF_MAP.md` §3).
2. **Core7 stays intact.** Visual changes go through the existing Organism pipeline
   (`OrganismStateBus`, `Cp07OrganismBridge`, `Cp07OrganismState`). Do not fork the renderer.
3. **Security does not regress.** API keys live only in `SecureVault`. Nothing secret goes in source, logs,
   or the repo. Keep the existing privacy and audit paths.
4. **No hedging or retry for actions that change the phone** (taps, sends, payments, deletes, calls).
   Hedging is allowed only for idempotent text generation.
5. **No repo bloat.** Do not commit the release zip, `master/` archives, or evidence logs. Keep PRs small.
6. **Do not claim success without evidence.** Report each item as Verified (test or measurement attached),
   Built (compiles, not measured), or Not verified (needs a device). Never mark a device test as passed
   unless it ran on a device.

---

## 1. Design principles to adopt (from phonedive)

Adopt the principle. Do not copy the implementation.

| # | Principle | What it means in Jarvis |
|---|---|---|
| P1 | **Instant path first** | Known commands (stop, wait, resume, quiet, talk) are handled on-device before any model call. |
| P2 | **Events over fixed delays** | Wait on a signal (settled screen, first audio chunk, turn complete). Do not use `sleep` guesses. |
| P3 | **Feedback in ~100 ms** | Every user action shows a visible or haptic acknowledgment immediately, before the network answers. |
| P4 | **Provider-agnostic core** | One `LlmProvider` interface. Routing, hedging, and failover are invisible to the UI. |
| P5 | **Bounded context** | Conversation memory is capped by characters and by recent detailed turns, not only by turn count. |
| P6 | **Measure before claiming** | Every latency change has a `JARVIS_METRIC` before/after number. |
| P7 | **Local-first privacy** | Keys encrypted at rest, microphone off unless the user is speaking, and local services bind to loopback only. |

---

## 2. Work items (in order)

Each item lists **Acceptance criteria (AC)**. Finish and verify one item before starting the next.

### T1. Provider layer (foundation)
- Add package `jarvis.llm` with `LlmProvider`, `LlmRequest`, `ChatTurn`, `OpenAiCompatibleProvider`,
  `GeminiProvider`, and `ProviderRouter` from `jarvis-latency-kit/src/main/kotlin/com/jarvis/latency/`.
- Make `GeminiClient.postGenerateContentBody` the implementation behind `GeminiProvider`. Keep its existing
  retry rules for 429/503 and its daily-quota handling.
- Replace the hard-coded model names in error strings (for example, `GeminiClient.kt` lines ~319, ~841,
  ~956) with the active model from the chain.
- Keys: read through `SecureVault` only.
- **AC:** no UI file references `GeminiClient` directly. Existing tests pass. Unit tests for the parsers
  (OpenAI-shape and Gemini-shape responses) pass.

### T2. Hedged requests and latency-ordered routing (text turns only)
- Use `ProviderRouter.ask` for text turns. Hedge after 2200 ms, max 2 parallel attempts.
- Keep the 2200 ms number as a constant in one place, so it can be tuned.
- Do not apply this to Gemini Live (the WebSocket session) or to any action.
- **AC:** a test with a stalled fake provider returns the fast provider's answer. A test with a failing
  provider ranks it last. `JARVIS_METRIC name=llm_call` is emitted for each turn.

### T3. Instant on-device commands
- Add `InstantCommands` (from the kit) and call it before `CommandGrammar` and before any model call.
- Commands: STOP, WAIT, RESUME, QUIET, TALK. Use the Arabic and English phrases in the kit. Do not add
  ambiguous words such as "بس", "خلص", "خلاص", or "ارجع".
- Effects: STOP and QUIET flush the TTS and Gemini Live audio (reuse the existing barge-in flush in
  `GeminiLiveClient`). WAIT pauses. RESUME continues. TALK re-enables voice output.
- **AC:** these phrases make zero network calls (test with a provider that fails the test if called).
  Whole-sentence matching only, so "stop the music and open maps" is not an instant command.

### T4. Latency metrics
- Add `LatencyMetrics` from the kit. Emit `JARVIS_METRIC` lines for: text turn (`llm_call`), voice
  first-audio, TTS start, and action dispatch.
- Add a small script (or a Kotlin test utility) that reads a captured log and prints p50/p95 per metric.
  Reuse the `summarize` logic from the kit.
- **AC:** a baseline run is recorded before T2 and after T2, with the numbers in the status file.

### T5. Bounded conversation memory
- Replace the current 6-turn `chatHistory` cap with: last 4 turns in full, older turns trimmed to a
  total cap of about 2400 characters. Keep the 30-minute TTL.
- **AC:** unit test shows the prompt never exceeds the cap, and that the most recent 4 turns are full.

### T6. Core7 feedback for routing and instant commands (design integration)
- Publish provider and routing states to `OrganismStateBus`: `ROUTING`, `HEDGED`, `FALLBACK`,
  `INSTANT_ACK`, `IDLE`. Map them through `Cp07OrganismState` and `Cp07OrganismBridge`.
- Visual intent per state, implemented with existing tokens in `OrganismThemeTokens`:
  - `INSTANT_ACK`: a short pulse in the bottom orb (`Cp07BottomOrbController`), under 100 ms, plus a light
    haptic from `OrganismHaptics`.
  - `HEDGED` or `FALLBACK`: a subtle change in the liquid core tint, not a spinner. Spring physics via
    `Cp07SpringPhysics`.
  - `ROUTING`: the existing thinking animation, unchanged.
- Keep the frame budget. Check `Cp07FramePacer` and do not add per-frame allocation in the renderer.
- **AC:** each state is reachable in a unit test of the bridge. No new per-frame allocations (review
  `Cp07LiquidCoreRenderer`). Device check is listed as Not verified unless run on hardware.

### T7. Structure cleanup (separate PR, after T1 to T6 are merged)
- Group files by package only, with no behavior change: `voice/`, `reminders/`, `whatsapp/`,
  `skills/`, `workvault/`, `ambient/`, `ui/`, `llm/`.
- Rename version-tagged files by function: `V234CoreFoundations.kt` to `CoreFoundations.kt`,
  `V260Policies.kt` to `Policies.kt`, `Stage1AndScheduler.kt` to `Scheduler.kt`. Keep the git history.
- **AC:** the same test count passes before and after. No public API changes.

---

## 3. Out of scope for this brief

- Set-of-Marks and screen-settle changes. Review `ActionEngine` and `AppUiMapper` in a separate brief first.
- Claude bridge or warm-spare process pool (not relevant to a cloud app).
- Streaming first-token output. This is the next speed step after T2 and needs its own design (a streaming
  method on `LlmProvider` plus UI streaming). Track it as a follow-up.
- Changes to the release signing workflow.

---

## 4. Verification commands

```
gradle testDebugUnitTest
gradle assembleDebug
```

Attach test XML results and the `JARVIS_METRIC` summary to the status file. Device tests (TalkBack,
rotation, voice barge-in, Live audio echo, latency on a real phone) go in a checklist marked Not verified
until they are run.

## 5. Reporting

Write `docs/BUILD_STATUS.md` in the Jarvis repo with one row per work item (T1 to T7):
`Item | Status (Verified / Built / Not verified) | Evidence (path) | Notes`.
Keep it factual. List what changed, what was measured, and what still needs a device.
