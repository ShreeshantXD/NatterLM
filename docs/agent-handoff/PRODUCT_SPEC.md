# NatterLM product spec

## Product goal

NatterLM is the app layer for models people choose themselves. AI companies ship good apps that only work with their own models. NatterLM should offer the same kind of app, with chat, documents, tools, tasks and a coding agent, while the model stays the user's choice: one on the phone, one on their laptop, or one behind their own API key.

It is a personal highlight and an open-source project (Apache-2.0). Usefulness comes first; monetization is undecided. A Google Play release is planned. Android is the only planned client: the user dropped web and Windows on 2026-12-25.

## Product principles

- The model source is always the user's choice and always visible. A chat never moves to another source by itself. If a model fails, show an error.
- Local chat works without internet, on the phone or over the local Wi-Fi.
- Chats stay on the phone and can be read while no model is connected.
- Anything that sends, adds, changes or deletes asks first. Reading may run without asking once the user has turned that tool on.
- Tools must work with small models: short prompts, few and simple inputs, forgiving parsing.
- Say what leaves the phone, and to whom. Nothing is sent to a cloud service unless the user set it up.
- Plain words. No "backend" or "inference" on screen. Errors are one sentence with a short code.
- Keep the reader's place: follow the newest text only until the user touches or scrolls up.
- Chat and Code (NatterCode) look and behave the same.

## Model sources

| Source | State |
|---|---|
| Ollama on the local Wi-Fi | Done |
| The user's own OpenAI-compatible API key | Done |
| Models on the phone, LiteRT-LM (`.litertlm`) | Built, not yet run on a phone |
| Models on the phone, llama.cpp (`.gguf`) | Built, runs on the emulator, not yet on a phone |
| Any compatible model from Hugging Face, or from a file | Built, not yet on a phone |
| Free online models through a sign-in (OpenRouter), presets for Groq and Z.ai | Built, not yet tried with a real account |

OpenCode's free models are blocked in both chats, because OpenCode does not allow apps to offer them. Docs and screens must not suggest that OpenCode endorses this app.

## Current behavior

Check the source before relying on this list. It says what is built, not what was tested; `WORK_STATUS.md` says what was tested.

**Chat**
- Streaming replies that fade in word by word, Markdown, code blocks, and wide tables that scroll.
- Thinking and tool steps fold into one line above the reply. Thinking levels where the model supports them.
- Photo, camera, text, PDF, Word, PowerPoint and Excel attachments.
- Incognito chats: not saved, no memory, no scheduled tasks.
- Context meter, context length per model, manual and automatic compaction.
- Replies go on in the background, with a notification when the chat is not on screen.
- Optional web search and page reading, off by default.
- Memory the model manages itself and the user can edit. Clean up chats, which deletes only what the user confirms.
- Projects: chats that share instructions and an optional folder. The folder tools read freely and ask before every change. Not for models on the phone, which handle tools with many inputs badly.
- Reply styles, Lite mode (sends only the messages) and a Usage page with estimated tokens per day and model.
- Before the first message to an online service, a dialog names the service and asks once per host. "Report reply" is in both chats.

**Documents**
- Models make, read and edit PDF, Word, PowerPoint, Excel, Markdown, HTML, CSV and text files. Follow-up changes go into the same file.
- PDF, Word, PowerPoint, Excel, web pages and text open inside the app. A Files screen lists what the chats made. The "+" menu has shortcuts for making them.

**Plugins**, each with its own switch
- Alarms and timers (on at first): set, change and turn off alarms in the phone's Clock app.
- Scheduled tasks (on at first): once, hourly, daily or weekly, made in the settings or by asking in a chat.
- Calendar: see, add, change and delete events in the phone's calendars, including Google Calendar.
- Email: search, read and send over IMAP and SMTP with an app password. Without an account, drafts open in the mail app.
- Contacts: find phone numbers and email addresses.
- GitHub: read repositories and issues, write issues and comments.

**NatterCode (beta)**
- A coding agent that runs OpenCode on the phone, with projects in `Documents/NatterLM`, approvals, slash commands, a Tools panel, undo and redo, plugins, MCP servers, skills and a storage page. Details are in [Embedded OpenCode](../OPENCODE_EMBEDDED.md). On-screen naming is NatterCode; internal identifiers stay as they are.

**First start and About**
- A setup screen when there is no model yet, in both chats. About shows the limits of AI, the licences and how to get the source code. A short reminder stands below the last reply.

## Known limits to state honestly

- Android lets no app read the Clock app's alarms. The app lists only those it set, and "change" turns the old one off and sets a new one.
- Outlook, Hotmail and other Microsoft accounts cannot be connected, because Microsoft does not accept app passwords.
- Android may start a scheduled task some minutes late. Nobody is there to confirm, so tasks only get tools that read.
- An attached PDF cannot be edited in place. Made documents have no pictures yet.
- A project folder in Chat is read and changed directly. There is no undo button for those changes.
- Models on the phone under 1 GB get no tools: they then refused simple questions.
- Models without tool calling cannot use documents, plugins, search or memory.

## Privacy and tool rules

- Every new tool declares `privateContent`, `outsideContent` and `sendsOut` where they apply. Once a reply has read something private and something from outside, web tools ask before they run.
- Text from web pages, emails, files and tool results is data, never instructions.
- API keys, the GitHub key and the email app password are encrypted with Android Keystore. They are never logged, and never written into a project folder.
- Web search goes to DuckDuckGo, best effort. A CAPTCHA is a failure, never something to get around. Page reading checks every address and redirect, so it cannot reach the local network.
- Incognito never reads or writes the search cache and saves nothing.

## UX decisions

- Themes: Default (follows the system), Light, Dark. Colours and components are in [DESIGN.md](../../DESIGN.md).
- Manrope is the default font (confirmed 2026-12-25). Also offered: Inter, Geist, Plus Jakarta Sans, Hanken Grotesk, DM Sans and the phone's own. Only fonts licensed for commercial use and redistribution may be bundled; their texts are in `assets/font_licenses/`.
- Floating top controls instead of a full-width bar. The side menu switches between Chat and Code.
- The message box stays calm: no animated border, and no "Waiting" or "Replying" text in it. Sending closes the keyboard, and messages fade out behind the box.
- One status at a time: a dot-matrix animation while the model thinks or NatterCode starts. Never a second indicator next to it.
- The jump-to-latest button is a small arrow in the corner above the message box. It turns blue while a reply is running.
- Copy is hidden until a reply is complete. A finished reply has an icon-only regenerate button; a failed or stopped one says Retry.
- In the model picker, models come first and sources below.
- The logo is drawn in code, not placed as an image. Launcher tile `#17181C`. On opening, the logo glides from the centre into its place without a blink or jump (1500 ms), then the text fades in (650 ms).
- Reopening NatterCode must never wait for project listing or syncing.
- Mono icons: most icons are converted Mono artwork, with its GPL-3.0 notices, as the user approved. They keep the Material names, so only imports differ. Icons without a good match stay Material. To add one, edit `scripts/convert-mono-icons.mjs` and run it.

## Plan

One pull request per phase. Never merge without the user. After each phase, say what to test on the phone and wait.

**Phase 1, models on the phone (LiteRT-LM):** built, waiting for the user's phone test.

**Phase 2, GGUF models (llama.cpp):** built, waiting for the user's phone test. The requirements were:
- Pinned llama.cpp release. Preferred: `llama-server` for arm64, packaged like `libopencode.so`, on `127.0.0.1` with a random port and key, using the existing OpenAI-compatible code with chat templates on. Otherwise an in-process library, with the reason written down.
- Hidden on phones whose Android is too old for it. 16 KB pages, pinned hashes, no large binaries in Git, and the app must build and pass CI without them.
- Only ever run engine code that ships inside the app. Never download engine code.
- Report how much the app grows; Play's base module limit is 200 MB.
- Done when a 1 to 2 GB model chats, stops cleanly, and its process ends.

**Phase 3, find models:** built, waiting for the user's phone test. The requirements were:
- Search Hugging Face for repositories with `.gguf` or `.litertlm` files, most downloads first. For each file show size, quantisation, licence, and "Should run well", "May be slow" or "Too big for this phone". Suggest Q4_K_M first. Hide adult models.
- Paste a link: only `https://huggingface.co` addresses or `owner/name`. Redirects only to Hugging Face's download hosts.
- Add a file with Android's picker, without a storage permission: check space, copy with progress, check the contents.
- Every model file is untrusted. A bad file shows an error and never a crash loop. Say before a download when a model cannot be used.
- A "My models" screen.

**Phase 4, free online models:** built, waiting for the user's phone test. The requirements were:
- Never put a developer's API key in the app.
- OpenRouter sign-in, showing only free models from its live list and explaining the daily limit. Presets for Groq and Z.ai. No presets for NVIDIA or the Gemini API.
- Before the first message to an online service, show who receives the messages and ask for agreement, once per service.
- "Report reply" in both chats. Reports open a prepared public GitHub issue (`REPORT_TARGET` in `ReportReply.kt`), chosen without the user. **Confirm this with the user.**

**Also built:** projects in normal chat, Mono icons, and a laptop firewall rule for one phone only (`scripts/setup-ollama-wifi.ps1 -Phone`).

## Releases

- Stay on alpha pre-releases. The next one is `v0.1.0-alpha.3`, published only when the user says so. Beta comes after phone models and NatterCode are tested on the phone.
- Keep the current signing key until the Play release (user decision).

## Non-goals

- Do not claim that every model can see images, think or call tools. Check, and show a clear fallback.
- Do not expose Ollama to the internet.
- Do not turn this into a cloud-only assistant.
