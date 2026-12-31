# Mobile Agentic Coding — Constraints and What Natter Does

Research notes (Dec 2026) on running a coding/document agent from an Android phone, what mainstream mobile chat assistants do, and how NatterLM maps onto those constraints.

## What Claude and ChatGPT do in mobile chat

| Capability | Claude mobile (Android/iOS) | ChatGPT mobile (Android/iOS) | NatterLM |
|---|---|---|---|
| Read a sent PDF | Reads/analyses PDFs attached to chat | Reads/analyses PDFs attached to chat | `importPdfAttachment` extracts text with PdfBox-Android and passes it to the model; the PDF is copied into app storage and opens inside the app. Word, PowerPoint and Excel files work the same way |
| Create documents | Artifacts: Docs/PDF export, Slides deck (PowerPoint/PDF), designs, HTML pages | Apps/Canvas: generate documents & PDFs (often via PDF apps), code/text artifacts, copy or export | `create_document`, `read_document` and `edit_document` make and change PDF, Word, PowerPoint, Excel, Markdown, HTML, CSV and text files on the phone, save them to `files/documents`, and mirror them to `Downloads/Natter` (API 29+) |
| Timers / alarms / reminders | Android: set alarms & timers via Clock app; iOS: Reminders lists (no alarm on iPhone) | Tasks/scheduled tasks with notifications; reminders live inside ChatGPT unless connected apps allow device actions | `set_timer` (`ACTION_SET_TIMER`, label = message) `set_alarm` (`ACTION_SET_ALARM`, also changes an alarm), `cancel_alarm` (`ACTION_DISMISS_ALARM`) and `list_alarms`, with confirmation; `calendar_create_event` for dated reminders; `schedule_task` lets the model do something at a set time |
| Device/connected apps | Android: Clock, Calendar, Messages/Mail, Maps integrations (free tier); iOS Reminders/Siri | Connected apps / tasks | `contacts_search`, `calendar_upcoming`, `calendar_create_event`, `calendar_change_event`, `email_search`, `email_read`, `email_send`, and GitHub, each behind a switch on the Plugins screen |
| Mobile file access | Files live in app/project storage; preview inside app | Files in app storage; share to other apps | `DocumentViewer` shows PDF, Office files, web pages and text full screen, from attachments, made files and NatterCode steps; a **Files** screen lists what chats made; NatterCode has a file browser for its project |

Notes:
- Claude Android can set alarms/timers through the Clock app, while iPhone cannot set alarms (Reminders only). Claude artifacts (Docs/Slides/Design) are available on every plan including Free as of Sep 2026; generated files export as PDF/Word/PowerPoint. Artifacts consume the plan's usage limits like normal messages.
- ChatGPT Tasks are supported on Web, iOS, Android, and macOS (Windows planned). Device-level actions depend on connected apps; third-party reviews note ChatGPT's timer/alarm actions have been unreliable compared with Claude on Android.
- Neither assistant gives the phone a shared "desktop" coding workspace by default; long-running coding tasks effectively need an always-on machine.

Sources: Claude Help Center (artifacts, Docs, mobile availability), claudekit.ai / contextbolt.com (artifact templates & limits, 2026), chatai.guide / OpenAI community (ChatGPT Tasks), sovune.com.au (Claude alarms on Android vs iPhone, Nov 2026), Android Police / Yahoo Tech (assistant phone-action comparisons, 2026).

## Hard constraints of agentic coding on a phone

1. **Background execution**
   - Doze + App Standby throttle CPU/network; background services are blocked since Android 8. Long work needs a **foreground service** with a persistent notification.
   - Android 12+ restricts starting foreground services from the background; Android 14+ requires a declared `foregroundServiceType` and matching permissions; Android 15 caps `dataSync`/`mediaProcessing` at ~6 hours/day.
   - Vendor battery managers (Xiaomi/MIUI, Oppo, Samsung) kill processes even with a wake lock. Keep the runtime resumable and checkpoint state.
   - Natter: `OpencodeRuntimeService` is a `specialUse|dataSync` foreground service with an idle watchdog; `ReplyForegroundService` (`dataSync`) keeps chat replies alive.
2. **CPU/RAM/thermal**
   - Phone RAM is shared with the OS and camera/UI; local model inference competes with the agent process. Long builds/tests heat the phone and trigger thermal throttling.
   - Models can run on the phone with LiteRT-LM. One is in memory at a time, and it is freed when the app is away or memory runs low. Larger models still need Ollama on the LAN or a provider with the user's own key.
3. **Storage & package format**
   - Runtime binaries are arm64-only (`libopencode.so`, `libgit*`, `librg.so`, `libbun.so`) plus a ~30 MB SQLite DB; debug APK with all binaries is ~200 MB. 16 KB page-size devices need 16 KB-aligned native libraries.
   - Google Play limits APK size; an embedded runtime should be trimmed, split by ABI, or downloaded via Play Asset Delivery.
4. **Sandbox limits**
   - App-private `filesDir` is `noexec`; native binaries must be shipped as `lib*.so` in `jniLibs` and extracted, with tool symlinks created in a bin dir on `PATH`.
   - No root, no Linux namespace/container; `proot`/Termux setups are slower (ptrace on every syscall) and have no systemd, no `/proc/net` extras, and are killed when the Termux session ends.
   - The app UID cannot bind privileged ports or read other apps' files. SAF (Storage Access Framework) is the supported route to `Documents/`, and persisting a tree URI requires `takePersistableUriPermission`.
5. **Networking**
   - Loopback HTTP (`127.0.0.1`, random port, Basic auth password) is the clean bridge between the Android UI and a native harness such as OpenCode `serve`.
   - Clear-text traffic is allowed in-app (`usesCleartextTraffic=true`) but any remote endpoint should use HTTPS; custom provider URLs are validated (HTTPS, or HTTP only for private LAN hosts).
6. **Quota / billing separation**
   - API providers meter usage per API key/account, not per device. If the same key is entered on the phone and the laptop, both draw from the same quota and the phone's requests can rate-limit the laptop and vice versa.
   - Phone keys therefore live only in `ApiProviderStore` (Android-Keystore-encrypted shared prefs, app-private). `OpencodeConfig` writes them only into `files/opencode/home/.config/opencode/opencode.json`, never into the SAF-synced project tree (`Documents/NatterLM`). Use a **separate API key/profile for the phone** so phone usage has its own limit.
   - Project sync skips `.env*`, `auth.json`, `opencode.json`, `.npmrc`, `.netrc`, `.pypirc`, `*.pem`, `*.key`, `*.p12`, `id_rsa*`, `id_ed25519*` so laptop credentials in a project folder are not mirrored onto the phone (and phone-generated secrets stay on the phone).
   - OpenCode's free models are blocked, because OpenCode does not allow apps to offer them. Every model comes from the user's own Ollama server or API key.
7. **Tool safety**
   - Phone tools touch real device state (alarms, calendar, contacts, email). Natter gates mutations behind `ToolPermission.ASK` with a confirmation card (`describeApproval`), validates arguments, and bounds outputs.
   - Files edited by the agent can be opened from the tool row (the in-app viewer; HTML runs in a WebView, Office files are shown without scripts or network, and another app can open them via FileProvider). The **Workspace** browser lists the active project's files without exposing private app storage paths.

## Gaps / follow-ups

- An attached PDF cannot be edited in place; the model reads it and makes a new one. Pictures cannot be put into made documents yet, and Excel dates are read as day numbers.
- `create_document` publishes to `Downloads/Natter` only on API 29+; on older devices, use the Files screen.
- OpenCode edited-file Open buttons resolve only files inside the active workspace (path traversal and outside paths are ignored) and only for finalized `write`/`edit` tool calls.
- Reminders on a specific future date go through `calendar_create_event`, which adds the event itself after a confirmation.
- Per-profile phone usage counters (requests/tokens) are not tracked; provider dashboards remain the source of truth.
- What still has to be tried on a phone is listed in [work status](agent-handoff/WORK_STATUS.md).
