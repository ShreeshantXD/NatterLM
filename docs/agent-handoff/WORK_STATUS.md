# Work status

Last updated 2026-12-31. Check `git status`, the branches and the pull requests before relying on this.

## Where things stand

| Work | Branch | State |
|---|---|---|
| Own models only, licences, About, setup screen | `feat/byo-models-and-licences`, PR #2 | Already in `main`, so PR #2 has nothing left to add |
| Models on the phone, phase 1, and version 0.1.0-alpha.2 | `feat/on-device-models`, PR #3 into `main` | Open, CI passes, waiting for the user's phone test |
| Plugins, calendar, email, scheduled tasks, file viewer, NatterCode loading animation | `feat/plugins-and-files`, PR #4 on top of PR #3 | Open, CI passes, waiting for the user's phone test |
| GGUF models with llama.cpp | `feat/gguf-models`, PR #5 on top of PR #4 | Open, CI passes, runs on the emulator |
| Find models on Hugging Face, add your own files | `feat/find-models`, PR #6 on top of PR #5 | Open, CI passes, runs on the emulator |
| Free online models with OpenRouter, agreement per service, Report reply | `feat/online-models`, PR #7 on top of PR #6 | Open, CI passes, real sign-in not tried |
| Projects, usage, reply styles, Lite mode, Mono icons, version 0.1.0-alpha.3 | `feat/chat-projects`, PR #8 on top of PR #7 | Open, CI passes, runs on the emulator |

- The newest published release is `v0.1.0-alpha.1`. `0.1.0-alpha.3` is built, but publish only when the user says so.
- Never merge a pull request without the user.

## Next steps

1. Fix what the user's phone test of `0.1.0-alpha.3` finds. It contains PRs #3 to #8.
2. Merge in order, #3 first, when the user says so. Each pull request sits on the one before it.
3. Later: paired laptop access.

**Waiting for the user:** whether "Report reply" may open a public GitHub issue, as it does now, whether the GPL-3.0 licence of the Mono icons is fine for the Play Store, and whether to close PR #2 and delete old branches.

## Not tested on a phone

This is the honest list. Do not claim any of it works until it has been tried.

- **Models on the phone:** nothing on a real phone. Speed, heat and memory with models of 1 GB and more, tools with a phone model, `.litertlm` models and the graphics chip, on any device.
- **Online models:** a real OpenRouter sign-in, Groq and Z.ai with a real key, and the agreement dialog.
- **Adding a model file:** a file that works, picked from the phone's storage.
- **Projects:** the folder tools with a real folder. Changes the AI makes in a project's folder have no undo button.
- **Report reply:** sending one. In NatterCode it names the model selected now, which may not be the one that wrote the reply.
- **Alarms:** how the Clock app of ColorOS answers a request to turn off an alarm. Changing an alarm depends on it. This is the part most likely to need work.
- **Calendar:** whether added, changed and deleted events reach Google Calendar.
- **Email:** any real account with an app password.
- **Scheduled tasks:** running while the phone sleeps, after a restart, and with a model on the phone.
- **File viewer:** all of it, including pinch zoom in PDFs. Sample Office pages were only looked at in a desktop browser.
- **NatterCode:** the loading animation, adding a real plugin or MCP server, deleting from the storage panel, and the light theme of the newer panels.
- **Documents and memory:** editing attached Excel and PowerPoint files on Android, a deck with a chart, editing a saved memory, and AI chat clean-up with a real model.
- **Replies:** frame times of the reply animation on the release build, touch-to-stop and jump-to-latest during a reply.
- **Release build:** PDF import, protected PDFs and the camera.

## Tested on the emulator only

- **GGUF models:** chat, Stop keeps the partial reply, and the engine ends after leaving the app.
- **Find models:** search, a pasted link, the mobile data question, a download that was force-stopped and then continued, chatting with it, and refusing a broken file.
- **Projects and usage:** instructions reach the model, chats stay in their project, and usage counts a reply.
- **Release build:** first start and setup screen.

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

- The emulator needs `-gpu host`; the software renderer crashes it. It runs ARM code by translation, which drops `LD_LIBRARY_PATH`, so NatterCode stops there with `libopencode-crhandler.so not found`. Phones are not affected. To try NatterCode there, change the search path in a throwaway copy of `libopencode.so` from `$ORIGIN/../lib/opencode` to `$ORIGIN`.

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
- DuckDuckGo's terms do not clearly allow automated use of its result pages. Keep search marked best effort, and settle this before a wide release.
