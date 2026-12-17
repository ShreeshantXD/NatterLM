# Work status

Active work branch: `codex/on-device-search-agent` (branched from `03dcc2f`). This branch is reserved for the on-device search and Kotlin agent task; do not merge it to `main` without an explicit request.

Baseline check: `./gradlew assembleDebug --console=plain` succeeded before changes.

Current pushed checkpoints: `dc9f116` shared tool runtime foundation; `70c74d0` best-effort DuckDuckGo provider; `7b7847a` streamed tool-call request/parsing support; `fc6175c` system prompt and bounded tool loop.

Current uncommitted work:
- Added SSRF-safe `SafeWebFetcher` and `WebFetchTool` (`search/WebFetch.kt`) with private/reserved IP blocking, DNS pinning, manual redirect validation (max 5 hops), 1 MB download cap, challenge detection without CAPTCHA bypass, and 15-minute in-memory cache skipped in incognito.
- Updated `ToolCallingLoop.kt` for live token streaming, `buildChatSystemPrompt` (date/time + smart `web_search`/`web_fetch` guidance + custom user instructions; omitted when web access is off and custom prompt is blank), and `ToolsNotSupportedException` detection.
- Wired `ReplyViewModel.kt` and `MainActivity.kt` for normal-chat model-directed `web_search` + `web_fetch`, automatic search-then-answer fallback when a model/provider does not support tool calling, first-use web disclosure dialog, live tool status, clickable source chips, and `SystemPromptSheet` editor.
- Added `WebToolsTest.kt` unit tests. Separate Agent mode/SAF workspace screen remains unimplemented.

Search research: DuckDuckGo's live HTML response was inspected; current selectors include `.result`, `a.result__a`, and `.result__snippet`. A challenge response is treated as a failure and never bypassed. DuckDuckGo terms say use must be authorized and may be suspended, but do not clearly resolve automated HTML-search use; keep this provider marked best-effort and revisit legal/provider suitability before broad release. A local shallow OpenCode clone was attempted in the OS temp directory but stalled before checkout; no OpenCode source has been copied into the app.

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

## Known pending work

1. **On-device search + Kotlin agent (active task):** continue through end-to-end integration. Search is opt-in, off by default, and its query leaves the phone. Incognito must never persist or reuse query/source/page cache. Add SSRF-safe page retrieval only after validating resolved addresses and redirect hops. Agent mode stays disabled unless explicitly enabled; no shell/command tool. Persist sources and agent sessions compatibly and test older chat records.

2. **Mono icon assets:** User chose the recommended option to use the actual `witalihirsch/Mono-icon-theme` artwork with GPL-3.0 notices. The repository is a GNOME/Linux icon theme, so select scalable symbolic SVGs that map well to Android controls, convert only those assets to Android-compatible resources, preserve attribution/license notices, and explicitly note unavailable icon mappings. A temporary checkout is under ignored `work/Mono-icon-theme`; verify it exists before relying on it. No converted app icons have been committed yet.
3. **Auto-scroll feel:** Latest user asked to chase the newest reply line. Current code uses a 45 ms follow loop and `animateScrollToItem`; re-evaluate carefully if the user reports visible snapping. Manual touch/scroll must continue to cancel following.
4. **Future laptop pairing:** Safer phone pairing with firewall restricted to the phone is reserved future work. Current same-Wi-Fi setup is not paired-device firewall isolation.
5. **Long-term product plan:** Projects/library, personal data integrations, scheduled tasks, local on-device inference, memory management, and cross-platform clients remain roadmap items.

## Next-step guidance

Before changing the current chat animation, observe how `SmoothStream.shouldDelay` depends on app visibility and visible chat ID, and how `startAutoScrollIfNeeded` is cancelled by user input. Do not add a second status indicator or put reply state in the composer. For the icon pass, inventory all icon call sites first and preserve fallbacks for missing Mono glyphs (for example, bulb-like thinking and some close/visibility actions may not have direct matches).
