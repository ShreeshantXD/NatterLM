# Work status

Last updated 2026-12-31. Check `git status`, the branches and the pull requests before relying on this.

## Where things stand

| Work | Branch | State |
|---|---|---|
| Own models only, licences, About, setup screen | `feat/byo-models-and-licences`, PR #2 | Already in `main`, so PR #2 has nothing left to add |
| Models on the phone, phase 1, and version 0.1.0-alpha.2 | `feat/on-device-models`, PR #3 into `main` | Open, CI passes, waiting for the user's phone test |
| Plugins, calendar, email, scheduled tasks, file viewer, NatterCode loading animation | `feat/plugins-and-files`, PR #4 on top of PR #3 | Open, CI passes, waiting for the user's phone test |

- The newest published release is `v0.1.0-alpha.1`. `v0.1.0-alpha.2` is ready to prepare, but publish only when the user says so.
- Never merge a pull request without the user.

## Next steps

1. Fix what the user's phone test of PR #3 and PR #4 finds.
2. After the user's go-ahead: phase 2, GGUF models. Phases 3 and 4 follow, one pull request each. Requirements are in the [product spec](PRODUCT_SPEC.md#plan).
3. Decide what happens to the code without a screen: projects, library, token heatmap, Lite mode, personality, and the folder tools for normal chat.
4. Later: Mono icons and paired laptop access.

**Waiting for the user:** where "Report reply" should send reports, and whether to close PR #2 and delete old branches.

## Not tested on a phone

This is the honest list. Do not claim any of it works until it has been tried.

- **Models on the phone:** no model has run yet, on a phone or an emulator. Loading, chatting, stopping, tools, the graphics chip, background downloads and freeing memory.
- **Alarms:** how the Clock app of ColorOS answers a request to turn off an alarm. Changing an alarm depends on it. This is the part most likely to need work.
- **Calendar:** whether added, changed and deleted events reach Google Calendar.
- **Email:** any real account with an app password.
- **Scheduled tasks:** running while the phone sleeps, after a restart, and with a model on the phone.
- **File viewer:** all of it, including pinch zoom in PDFs. Sample Office pages were only looked at in a desktop browser.
- **NatterCode:** the loading animation, adding a real plugin or MCP server, deleting from the storage panel, and the light theme of the newer panels.
- **Documents and memory:** editing attached Excel and PowerPoint files on Android, a deck with a chart, editing a saved memory, and AI chat clean-up with a real model.
- **Replies:** frame times of the reply animation on the release build, touch-to-stop and jump-to-latest during a reply.
- **Release build:** PDF import, protected PDFs and the camera.

## Tested on the Realme P3 (Android 16)

- **Chat:** rotation keeps an incognito chat and its running reply, replies finish in the background, and chats survive a force-stop.
- **NatterCode:** the runtime starts, files and shell commands work, permission cards, sessions after a restart, automatic names, question card, undo, redo, diff, terminal, side question, context, timeline, fork, compact, plugins list, storage, status, stats and the start screen transition. Models: `qwen3.5:4b` and `gemini-2.5-flash`.
- **Project switching:** leaving a 288-file Documents project went from about 75 s to under 10 s, with the same file contents on both sides.
- **Speed**, same scripted gestures, debug build before and release build after:

| | Before | After |
|---|---|---|
| Display rate | 60 Hz | 120 Hz |
| Cold start | 1.7 s | 0.7 s |
| Chat scroll, 95th percentile frame | 18 ms | 12 ms |
| Side menu, 95th percentile frame | 22 ms | 13 ms |

## Things to know before changing code

**Building and installing**
- Runtime binaries are not in Git. Run `scripts/fetch-opencode-runtime.ps1` on a fresh checkout. An APK without `git-runtime.zip` builds without an error but NatterCode's Git is missing, so check the file is there.
- Use the release build for daily use and speed checks. Debug builds always feel slow. `scripts/install-phone.ps1` also compiles the app after its first start; straight after a plain `adb install`, timings are about twice as slow.
- LiteRT-LM 0.21.0 needs Kotlin 2.4, and that needs R8 9.1.29 or newer, set in `settings.gradle.kts` until the Android Gradle plugin brings it.
- `lintDebug` fails on a Windows machine whose `local.properties` has unescaped paths. That is not app code; CI runs it.

**Screens**
- Do not read `retainedReply` text or `messages` directly in the `NatterScreen` body. It rebuilds the whole screen for every streamed word. Use the derived values or `snapshotFlow`.
- Use the shared pieces `NatterPanel` and `NatterDialog` (`NatterPanels.kt`) and `NatterMenu` (`MainActivity.kt`), not Material's sheets, dialogs and menus. Windows run at 60 Hz unless they ask for more, and these do.
- Reply animation lives in `ReplyMotion.kt`. Do not add delays to the stream itself, and keep a touch cancelling `followEnd`.
- NatterCode shows live text inside its own message (`withLiveText`), so nothing moves when the saved message replaces it.
- A chat keeps the model that last answered (`savedChatModel`), not the one selected now.

**Tools and data**
- `pluginTools` in `PluginsPanel.kt` is the one place that decides which plugin tools a chat gets.
- The memory tool asks first when the chat has attachments, or when a web page, repository or document was read in the same reply.
- Documents sync: the newer file wins, in both directions. A `<slug>.synced` list records what existed on both sides, and only listed, unmodified files are removed locally when they disappear from Documents.
- **Known gap:** a file deleted by the agent or by undo stays in Documents, and comes back when the project is opened again.
- DuckDuckGo's terms do not clearly allow automated use of its result pages. Keep search marked best effort, and settle this before a wide release.
