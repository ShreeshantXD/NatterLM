# Work status

Active work branch: `feat/on-device-opencode` (based on `bc4ed7e`). This branch adds an embedded on-device OpenCode v2.3.2 runtime and a native Code agent screen. Do not merge it to `main` without an explicit request.

Baseline check: `./gradlew assembleDebug --console=plain` succeeded before changes.

Current pushed checkpoints on earlier branches: `dc9f116` shared tool runtime foundation; `70c74d0` best-effort DuckDuckGo provider; `7b7847a` streamed tool-call request/parsing support; `fc6175c` system prompt and bounded tool loop; `5fe615a` web_search + SSRF-safe web_fetch + system prompt UI; `bc4ed7e` agent plugins suite checkpoint.

Current work on `feat/on-device-opencode` (see `docs/OPENCODE_EMBEDDED.md`):
- Added the OpenCode v2.3.2 arm64 binary and bundled git/rg/bun runtime as gitignored jniLibs/assets, fetched via `scripts/fetch-opencode-runtime.ps1` with pinned SHA256 hashes.
- Added `OpencodeRuntime`, `OpencodeRuntimeService` (foreground service), `OpencodeClient` (REST + SSE), and `CodeActivity` (Compose Code screen), reachable from the drawer entry "Code agent · beta".
- Verified on a Realme P3 (Android 16 / API 36): runtime starts inside the app sandbox, sessions persist in an on-device SQLite DB, prompts run end-to-end with a free model (since removed), tool calls (write/shell) execute in the app workspace, streaming SSE updates the UI, session auto-scroll follows the newest output, and `permission.asked` cards allow/deny shell commands. Tested Stop/Start and activity recreation.
- Earlier uncommitted work from the prior branch is included in `bc4ed7e`.
- Follow-up implemented offline while the phone was disconnected (needs on-device verification): auto-start runtime driven by UI lifecycle; NatterCode system prompt asset wired into `agents.build.system`; model picker sheet + `/api/model` + `POST /api/session/{id}/model`; runtime-generated `providers` config for Ollama + `ApiProviderStore` API profiles (same models as Natter chat); SAF project system for `Documents/NatterLM` with per-project mirror + two-way sync (`NatterProjects.kt`, `androidx.documentfile`); idle watchdog in the foreground service that keeps runtime alive while `/api/session/active` is non-empty and stops it ~60 s after UI closes when idle. `assembleDebug` passes. Release readiness is tracked in `docs/RELEASE_CHECKLIST.md` (Play AAB currently ~175 MiB unsigned; `librg.so` is 4 KB-only and needs a 16 KB build; keystore/permissions/legal decisions pending).

Search research: DuckDuckGo's live HTML response was inspected; current selectors include `.result`, `a.result__a`, and `.result__snippet`. A challenge response is treated as a failure and never bypassed. DuckDuckGo terms say use must be authorized and may be suspended, but do not clearly resolve automated HTML-search use; keep this provider marked best-effort and revisit legal/provider suitability before broad release.

## Recent completed checkpoints

- `1db4872` — cleaned up thinking/reply status, themed shimmer and dots, model picker order, and word-paced native stream.
- `86771ee` — hide assistant Copy until completion.
- `ff77921` — make shimmer highlight white and more visible.
- `f7c218c` — slow visible stream pacing to 24 ms per chunk.
- `4ddc77b` — reduce auto-scroll polling and use icon-only Regenerate action.
- `7ad872a` — further calm stream and follow-latest cadence.
- `0172d8b` — use 55 ms word pacing only for the visible chat.
- `a27082d` — restore close follow-latest chasing (45 ms target cadence) while retaining manual-scroll cancellation.

The APK was installed on the connected device at the last code checkpoint. Do not assume the device remains connected.

## Whole-codebase bug pass (2026-12-25)

Checked on the Realme P3: rotation keeps an incognito chat and its running reply, a reply finishes while the app is in the background, a normal chat survives a force-stop, and NatterCode's runtime starts. Still to check on-device:
- Documents sync (`NatterProjects`): the newer file wins in both directions. A `<slug>.synced` list beside each project records what existed on both sides, and only listed, unmodified files are removed locally when they disappear from Documents. Agent deletions are still not propagated to Documents.
- NatterCode: event stream reconnects after a drop, and the busy state comes from `/api/session/active` when a session is opened or the stream reconnects.
- Chat: replies finished in the background are saved by `ReplyViewModel`; `MainActivity` now handles rotation and theme changes itself (`configChanges`).
- `lintDebug` still fails on the machine-local `local.properties` path escaping, which is not app code.

## Smoothness pass (2026-12-25)

Measured on the Realme P3 (Android 16, 120 Hz) with `dumpsys gfxinfo`, same scripted gestures, debug build before and release build after:

| | Before | After |
|---|---|---|
| Display rate | 60 Hz | 120 Hz |
| Cold start | 1.7 s | 0.7 s |
| Chat scroll, 95th percentile frame | 18 ms | 12 ms |
| Drawer, 95th percentile frame | 22 ms | 13 ms |

- Install with `scripts/install-phone.ps1`. After a plain `adb install` the app runs uncompiled (`status=verify`) until it has been opened once and then compiled, so timings taken straight after an install are about twice as slow.
- Use `assembleRelease` for daily use and for any performance check. The debug build is not optimised by Android and always feels slow. Release is R8-shrunk and signed with the debug key, so it updates a debug install in place and keeps its data.
- The phone holds the app at 60 Hz unless each window asks for more. Use `NatterBottomSheet` instead of `ModalBottomSheet`; alert dialogs still run at 60 Hz.
- Do not read `retainedReply` text or `messages` directly in the `NatterScreen` body: it rebuilds the whole screen for every streamed word. Use the derived values or `snapshotFlow`.
- Streaming a reply went from about 100% to 65% of one CPU core (release build, before and after the redraw fixes). Word pacing and the follow-latest cadence are unchanged.
- Not tested on the release build: PDF import, protected PDFs, camera, and a full NatterCode reply.

## UI cleanup (2026-12-25)

- Shared pieces: `NatterBottomSheet` draws every sheet's outline and handle, `natterSwitchColors()` covers every switch, and `natterColorScheme` sets the dialog colours.
- `NatterMenu` is the one pop-up panel for every menu; do not call `DropdownMenu` directly.
- Opening a chat starts at its last message and lays it out before the drawer moves.
- A saved chat keeps the model that last answered (`savedChatModel`), not the one currently selected.
- Incognito is a pill between the top buttons; the full explanation is on the empty incognito chat.
- "Worked for 8s" is not stored with the message, so a reopened chat shows "Finished" (or the tool count) instead.

## Reply animation (2026-12-26)

- `ReplyMotion.kt` drives both chats. The view model and `CodeActivity` pass text on as it arrives; `ReplyReveal` paces whole words, `GlyphFade` fades them in while drawing, and `followEnd` glides the list. Do not add delays to the stream itself again.
- NatterCode shows live text inside its own message (`withLiveText`, matched by `assistantMessageID`), so nothing moves when the saved message replaces it.
- In a rendered test with uneven bursts (60 frames per second, no phone), the largest one-frame scroll jump went from 37 dp to 2.5 dp in chat and from 59 dp to 2.5 dp in NatterCode.
- Still to check on the phone: frame times on the release build, touch-to-stop and jump-to-latest during a reply, and a full NatterCode reply with tools.

## Known pending work

1. **On-device search + Kotlin agent (active task):** continue through end-to-end integration. Search is opt-in, off by default, and its query leaves the phone. Incognito must never persist or reuse query/source/page cache. Add SSRF-safe page retrieval only after validating resolved addresses and redirect hops. Agent mode stays disabled unless explicitly enabled; no shell/command tool. Persist sources and agent sessions compatibly and test older chat records.

2. **Mono icon assets:** User chose the recommended option to use the actual `witalihirsch/Mono-icon-theme` artwork with GPL-3.0 notices. The repository is a GNOME/Linux icon theme, so select scalable symbolic SVGs that map well to Android controls, convert only those assets to Android-compatible resources, preserve attribution/license notices, and explicitly note unavailable icon mappings. A temporary checkout is under ignored `work/Mono-icon-theme`; verify it exists before relying on it. No converted app icons have been committed yet.
3. **Auto-scroll feel:** done, see "Reply animation". Manual touch must continue to cancel following.
4. **Future laptop pairing:** Safer phone pairing with firewall restricted to the phone is reserved future work. Current same-Wi-Fi setup is not paired-device firewall isolation.
5. **Long-term product plan:** Projects/library, personal data integrations, scheduled tasks, local on-device inference, and memory management remain roadmap items. Web and Windows clients are dropped.
6. **Embedded OpenCode follow-ups:** Verify on-device the offline work: generated `providers` (Ollama + `natter-*` API profiles) in `/api/model` and model switching; `agents.build.system` NatterCode prompt; SAF `Documents/NatterLM` project picker/sync + project switch restart; background idle watchdog; composer/model picker layout. Then: main-chat-style modal drawer/sidebar, landscape/tablet layout (CodeActivity is portrait-locked), session selection persistence, polish tool/result rendering (diffs, file viewer, syntax highlighting), reasoning/thinking-effort controls in Code, sync back agent deletions / conflict handling, and stale `running` tool parts after runtime kill. Runtime binaries are not in git, so run `scripts/fetch-opencode-runtime.ps1` before building on a fresh checkout.

## Next-step guidance

Before changing the current chat animation, read `ReplyMotion.kt` and its test, and keep touch cancelling `followEnd`. Do not add a second status indicator or put reply state in the composer. For the icon pass, inventory all icon call sites first and preserve fallbacks for missing Mono glyphs (for example, bulb-like thinking and some close/visibility actions may not have direct matches). For the embedded OpenCode SSE client, note that v2.3.2 sends only `data: {json}` frames with the event type at `data.type` (no `event:` line); prefer `payload.optString("type")` over the SSE event name default.

## Redesign, documents and memory (2026-12-26)

- **Redesign** (`3db2f33`): shared panels, menu, dialogs, empty chats and message field for Natter and NatterCode. Checked in the emulator in dark and light themes; installed on the Realme P3 before the last small fixes (suggestions focus the message field, one tap opens "Thought", dark status icons on light sheets).
- **Documents**: `create_document`, `read_document`, `edit_document`. Generated Word, Excel and PowerPoint files open in Microsoft Office without repair, and formulas recalculate. Creating, editing an attached `.docx`, and the PDF were checked in the emulator with a scripted model; `qwen3.5:4b` picked the right tools when given the same prompts over the Ollama API.
- **Memory**: the `memory` tool adds, updates and deletes. It asks first when the chat has attachments or a web page, repository or document was read in the same reply. It is not offered in incognito.
- **oppi rules** are in `TOOL_RULES`, `ToolInputRepair`, `ToolOutputBudget`, and the shorter NatterCode prompt.
- **Not checked**: anything after `3db2f33` on the phone; NatterCode with the new prompt (its runtime cannot run in the x86 emulator); attached Excel and PowerPoint editing on Android (unit tests and Office only); OpenAI-compatible services with `reasoning_content` replay.
- **Limits**: attached PDFs cannot be edited in place; made documents have no pictures; models without tool calling cannot use documents or memory.

## NatterCode commands, storage and start screen (2026-12-26)

- Code: `CodeCommands.kt`, `CodePanels.kt`, `OpencodeStorage.kt`, `assets/natter-tools`. Facts about the runtime are in `docs/OPENCODE_EMBEDDED.md`.
- Checked on the Realme P3: automatic session names, question card, undo, redo, diff, terminal, side question, context, timeline, fork, compact, plugins, storage, status, stats, start screen transition. Models used: `qwen3.5:4b` and `gemini-2.5-flash`.
- Switching from a 288-file Documents project went from about 75 s to under 10 s; file contents matched on both sides afterwards.
- **Not checked**: adding a real plugin or MCP server from the panel, deleting from the storage panel, the light theme of the new panels, editing a saved memory, AI chat clean-up with a real model, a deck with a chart on the phone.
- **Limit**: a file deleted by the agent or by undo stays in Documents and comes back when the project is opened again.

## Own models only, licences and disclaimers (2026-12-26, `feat/byo-models-and-licences`)

- OpenCode told us that apps can't offer its free models. They are gone from the picker, the defaults and the runtime (`OPENCODE_DISABLE_FREE_MODELS` and `policies`), and hidden and refused for any provider at `opencode.ai`, in both chats. OpenCode providers need a key.
- With no Ollama address and no provider, both chats show a setup screen. Old sessions with a free model stay readable, say so, and go on with the chosen model.
- Settings, About: disclaimers, licences, and the source code offer. A short note stands below the last reply.
- Scripts: `collect-licences.mjs`, `fetch-runtime-sources.mjs`. Where the runtime comes from, and options for building it: `docs/RUNTIME_PROVENANCE.md`.

## Models on the phone, phase 1 (2026-12-27, `feat/on-device-models`)

- LiteRT-LM 0.21.0 needs Kotlin 2.4, and that needs R8 9.1.29 or newer, set in `settings.gradle.kts` until AGP brings it.
- Unit tests cover the starter list, engine choice, allowed hosts, resume and file checks, the memory label, and trimming.
- **Not checked**: no model has run yet, on a phone or an emulator. Loading, chatting, stopping, tools, the graphics chip, background downloads and memory release all need a real phone.
- The next release is a pre-release, `v0.1.0-alpha.2`, not `v0.1.0`.

## Plugins, calendar, email, scheduled tasks and the file viewer (2026-12-27)

Branch `feat/plugins-and-files`, on top of `feat/on-device-models`.

- Plugins, Scheduled tasks and Files are rows in the chat settings; Plugins and the document shortcuts are also in the "+" menu.
- Checked: unit tests, and sample Office files in a desktop browser.
- **Not checked on a phone**: everything else. Most likely to need work: how ColorOS's Clock answers a request to turn off an alarm, calendar changes reaching Google, an email account with an app password, a scheduled task while the phone sleeps, and pinch zoom in PDFs.
