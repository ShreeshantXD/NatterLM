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
- `app/src/main/kotlin/dev/natter/mobile/integrations/MemoryTool.kt` — lets the model save, update, and forget facts, and picks the ones to send.
- `app/src/main/kotlin/dev/natter/mobile/agent/ToolCallingLoop.kt` and `tools/ToolRuntime.kt` — the tool loop, its rules (`TOOL_RULES`), input repair, and output limits, following oppi.
- `app/src/main/kotlin/dev/natter/mobile/ReplyForegroundService.kt` — foreground service used to keep an active reply alive in the background.
- `scripts/setup-ollama-wifi.ps1` — laptop-side helper for LAN access to Ollama.

## Reply flow

`MainActivity` starts a request through the selected `InferenceBackend`. `ReplyViewModel.start` owns the long-lived coroutine and publishes a `ReplyProgress` state flow keyed by chat and message. Provider text and reasoning are published as they arrive. On screen, `ReplyReveal` paces the text word by word and `followEnd` glides to the end while the user remains in follow mode.

When changing stream pacing, keep stop/flush behavior intact: pending text must be flushed on success, failure, cancellation, and stop. Avoid delaying work for chats the user is not viewing.

## Persistence and providers

- Chats and memories are stored on the phone by `ChatStore`.
- Ollama is accessed over HTTP on the user's LAN; discovery is separate from generation.
- Custom API providers are separate profiles using the OpenAI-compatible backend. Their network/internet requirements depend on the configured endpoint.
- Per-model Ollama context size and provider-specific reasoning settings should remain isolated by model/provider identity.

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
- `search/WebFetch.kt` checks every resolved address and redirect target before connecting. Keep that check on any new code that fetches a URL.

## Build and install

See [Contributing](../CONTRIBUTING.md) for building, testing and installing the app.
