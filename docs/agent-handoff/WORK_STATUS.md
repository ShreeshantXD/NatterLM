# Work status

Last documented checkpoint: `a27082d` (`ui: follow latest reply line during streaming`). Verify Git before using this as current state.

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

1. **Mono icon assets:** User chose the recommended option to use the actual `witalihirsch/Mono-icon-theme` artwork with GPL-3.0 notices. The repository is a GNOME/Linux icon theme, so select scalable symbolic SVGs that map well to Android controls, convert only those assets to Android-compatible resources, preserve attribution/license notices, and explicitly note unavailable icon mappings. A temporary checkout is under ignored `work/Mono-icon-theme`; verify it exists before relying on it. No converted app icons have been committed yet.
2. **Auto-scroll feel:** Latest user asked to chase the newest reply line. Current code uses a 45 ms follow loop and `animateScrollToItem`; re-evaluate carefully if the user reports visible snapping. Manual touch/scroll must continue to cancel following.
3. **Future laptop pairing:** Safer phone pairing with firewall restricted to the phone is reserved future work. Current same-Wi-Fi setup is not paired-device firewall isolation.
4. **Long-term feature plan:** Agent/tool execution, plugins, GitHub, projects/library, personal data integrations, scheduled tasks, local on-device inference, web search, memory management, and cross-platform clients remain roadmap items.

## Next-step guidance

Before changing the current chat animation, observe how `SmoothStream.shouldDelay` depends on app visibility and visible chat ID, and how `startAutoScrollIfNeeded` is cancelled by user input. Do not add a second status indicator or put reply state in the composer. For the icon pass, inventory all icon call sites first and preserve fallbacks for missing Mono glyphs (for example, bulb-like thinking and some close/visibility actions may not have direct matches).
