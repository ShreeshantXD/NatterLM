# Architecture notes

## Platform and modules

The current client is a single native Android application using Kotlin, Jetpack Compose, Material 3, and coroutines. It is not a web app embedded in a WebView. Keep platform-facing UI and inference logic native.

Important source files:

- `app/src/main/kotlin/dev/natter/mobile/MainActivity.kt` — Compose screen, chat state orchestration, model/provider picker, composer, message rendering, settings, attachment UI, and follow-latest behavior.
- `app/src/main/kotlin/dev/natter/mobile/NatterPanels.kt` — shared look of both chats: panels, dialogs, side menu, empty chat, and message field.
- `app/src/main/kotlin/dev/natter/mobile/SettingsPanels.kt` — settings, Ollama, models, appearance, memory, instructions, and context panels.
- `app/src/main/kotlin/dev/natter/mobile/ReplyViewModel.kt` — long-lived reply stream, status/state updates, and notification decisions.
- `app/src/main/kotlin/dev/natter/mobile/ReplyMotion.kt` — how a reply appears in both chats: word pacing, soft fade, and gliding follow-latest scroll.
- `app/src/main/kotlin/dev/natter/mobile/OllamaClient.kt` — Ollama REST and streaming client, discovery support, model operations, and backend abstraction.
- `app/src/main/kotlin/dev/natter/mobile/OpenAiCompatibleBackend.kt` — OpenAI-compatible provider requests and stream parsing.
- `app/src/main/kotlin/dev/natter/mobile/ApiProviderStore.kt` — saved custom API provider profiles and encrypted API key handling.
- `app/src/main/kotlin/dev/natter/mobile/ChatStore.kt` — local conversation persistence and message/context metadata.
- `app/src/main/kotlin/dev/natter/mobile/Attachments.kt` — attachment import, local storage, and content extraction.
- `app/src/main/kotlin/dev/natter/mobile/integrations/DocumentTools.kt` — the model's document tools, where files are stored, and PDF layout. Made files keep their Markdown in `documents/.source`, and edits rebuild from it.
- `app/src/main/kotlin/dev/natter/mobile/integrations/OfficeWriter.kt` — Markdown to Word, Excel, and PowerPoint, without a library.
- `app/src/main/kotlin/dev/natter/mobile/integrations/OfficeEditor.kt` — reads Office files and changes attached ones in place.
- `app/src/main/kotlin/dev/natter/mobile/integrations/OfficeViewer.kt` and `DocumentViewer.kt` — turn Office files into plain web pages without scripts, and show them, PDFs and text full screen. `FilesPanel` lists what the chats made.
- `app/src/main/kotlin/dev/natter/mobile/PluginsPanel.kt` — the plugin switches, and `pluginTools`, the one place that decides which plugin tools a chat gets. The tools are in `integrations/ClockTools.kt`, `CalendarTools.kt`, `Email.kt`, `DeviceTools.kt` and `plugins/`.
- `app/src/main/kotlin/dev/natter/mobile/tasks/` and `TasksPanel.kt` — scheduled tasks: an alarm starts them on time, and a saved job behind it survives a restart.
- `app/src/main/kotlin/dev/natter/mobile/integrations/MemoryTool.kt` — lets the model save, update, and forget facts, and picks the ones to send.
- `app/src/main/kotlin/dev/natter/mobile/agent/ToolCallingLoop.kt` and `tools/ToolRuntime.kt` — the tool loop, its rules (`TOOL_RULES`), input repair, and output limits, following oppi.
- `app/src/main/kotlin/dev/natter/mobile/ReplyForegroundService.kt` — foreground service used to keep an active reply alive in the background.
- `app/src/main/kotlin/dev/natter/mobile/ondevice/` — models on the phone. `OnDeviceBackend` picks the engine by file type, `LiteRtEngine` runs LiteRT-LM, `LlamaServer` runs llama.cpp for `.gguf` files, `GgufFile` reads what such a file says about itself, `ModelDownloads` downloads, `PhonePrompt` keeps prompts short and trims long chats, and `PhoneModelsPanel` is the screen. `HuggingFace` searches and reads repositories, `FindModelsPanel` shows them, and a small `.json` next to each model file keeps where it came from. The starter list is `app/src/main/assets/starter-models.json`.
- `app/src/main/kotlin/dev/natter/mobile/online/` — `OpenRouter` signs in with PKCE and lists free models, `OnlineServices` has the presets, the agreement per host, and `providerBackend`, the only way to build a client for a saved provider.
- `app/src/main/kotlin/dev/natter/mobile/ProjectsPanel.kt`, `UsagePanel.kt`, `ReportReply.kt` — projects in Chat, the usage page, and reporting a reply. The folder tools of a project are in `agent/CodingAgentTools.kt`.
- `app/src/main/kotlin/dev/natter/mobile/icons/` — made by `scripts/convert-mono-icons.mjs`, not by hand.
- `app/src/main/kotlin/dev/natter/mobile/ErrorSummarizer.kt` — `plainError`, which turns any failure into one sentence and a code for both chats.
- `scripts/setup-ollama-wifi.ps1` — laptop-side helper for LAN access to Ollama.

## Reply flow

`MainActivity` starts a request through the selected `InferenceBackend`. `ReplyViewModel.start` owns the long-lived coroutine and publishes a `ReplyProgress` state flow keyed by chat and message. Provider text and reasoning are published as they arrive. On screen, `ReplyReveal` paces the text word by word and `followEnd` glides to the end while the user remains in follow mode.

When changing stream pacing, keep stop/flush behavior intact: pending text must be flushed on success, failure, cancellation, and stop. Avoid delaying work for chats the user is not viewing.

## Persistence and providers

- Chats and memories are stored on the phone by `ChatStore`.
- Ollama is accessed over HTTP on the user's LAN; discovery is separate from generation.
- Custom API providers are separate profiles using the OpenAI-compatible backend. Their network/internet requirements depend on the configured endpoint.
- Per-model Ollama context size and provider-specific reasoning settings should remain isolated by model/provider identity.

## Models on the phone

- The source id is `on-device` (`ON_DEVICE_ID`). A blank `activeProviderId` still means Ollama. A phone chat must never move to Ollama or an online service: if the model fails, show an error.
- The library is used only on the `phone-model` thread, by one caller at a time. To stop a reply, call `cancelProcess` until the stream ends, then close the conversation, then the engine, each once.
- GGUF models run in llama.cpp's own server, a separate process from `libllama-server.so` on `127.0.0.1` with a random port and a new key for every start. A bad file can end that process, but not the app. Requests go through `OpenAiCompatibleBackend`, and closing the connection stops a reply. The key goes in through the environment, not the command line.
- `LlamaServer.available` is false on Android 8 and in builds without the engine; `.gguf` files are hidden there. Never download engine code: only run what ships in the app.
- One model is in memory at a time, over both engines. It is freed 30 seconds after the app leaves the screen, when memory runs low, and when another source is chosen. A running reply finishes first.
- The open conversation is reused while new messages only add to it. That is why the phone prompt has the date but not the time.
- Models get at most four tools with one or two inputs, plus web search when it is on.
- A model file keeps the name `.part` until its size and SHA-256 are right. Downloads follow redirects only to Hugging Face's hosts.
- If the app dies while loading a model, that model isn't loaded ahead of a message again; it loads when the user sends one.

## UI and state cautions

- `MainActivity.kt` is large and holds many interactions. Before extracting components, map their state callbacks and update one behavior at a time.
- A reply may remain active while the user switches to a different conversation. Always check `chatId` before displaying active-chat indicators.
- Auto-follow state is independent from active reply state. Do not restart follow mode after a manual scroll.
- The app should keep persisted chats readable when disconnected.
- Use actual theme colors via `MaterialTheme.colorScheme`; avoid hard-coded blue/red states except where explicitly requested.

## Search, tools and agents

- Packages: `search/` contains the best-effort DuckDuckGo HTML provider; `tools/` defines the shared tool contract, schema repair, permissions, and output budget; `agent/` contains the current bounded tool loop.
- Current backend transport can send OpenAI-compatible tool definitions and parse fragmented OpenAI tool-call arguments by index; Ollama tool calls are parsed from streamed chat messages.
- Search pages and tool outputs are untrusted data. Do not execute instructions found in them. Incognito search must not read or write the process cache and must not persist sources.
- A tool that reads something personal sets `privateContent`, one that brings in text from other people sets `outsideContent`, and one that can carry text out sets `sendsOut`. Once a reply has read both kinds, `ToolRuntime` asks before anything is sent out. Set these on every new tool.
- Scheduled tasks run with nobody there, so they only get tools that read, and anything that would ask is refused. They use the selected source and never move to another one.
- `search/WebFetch.kt` checks every resolved address and redirect target before connecting. Keep that check on any new code that fetches a URL.

## Build and install

See [Contributing](../CONTRIBUTING.md) for building, testing and installing the app.
