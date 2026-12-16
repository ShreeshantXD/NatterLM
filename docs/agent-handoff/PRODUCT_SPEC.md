# NatterLM product spec

## Product goal

NatterLM is a practical local-first AI client. The first usable path is an Android phone chatting with models hosted by Ollama on a laptop over the same local Wi-Fi. The long-term goal is to make local AI useful for everyday work across different hardware capabilities, with Android, web, and Windows clients considered over time.

The project is intended as a personal highlight and open-source project. Usefulness is the primary goal; monetization is undecided.

## Product principles

- Keep local chat usable without internet when the phone can reach the laptop on the LAN.
- Keep conversation history on the phone so it can be read while the laptop is disconnected; show connection state clearly.
- Treat the model host as a source/provider. Ollama is the first source, with custom OpenAI-compatible endpoints also supported.
- Keep model/provider differences visible and handle unsupported capabilities gracefully.
- Make context use understandable and avoid injecting unnecessary prompts or tools into lightweight chats.
- Use a polished, restrained chat UI inspired by familiar assistants. Keep model choice, tools, attachments, and chat actions in predictable places.
- Preserve manual reading position: auto-follow the newest response while the user is following the bottom, and stop following when the user touches or scrolls upward.

## Product stages

The three approaches from the planning reference remain part of the long-term direction:

1. **Mobile client:** phone connects to Ollama or another host/provider on the LAN. This is the initial product stage.
2. **On-device engine:** run compact local models on the phone for offline use without a host computer.
3. **Hybrid app:** choose between local host, on-device inference, and remote APIs according to the task and user settings.

The user wants all three stages eventually; current development is not a commitment to stay Ollama-only.

## Current product behavior

- Native Android app built with Kotlin and Jetpack Compose.
- Ollama connection/discovery and model listing; model list refresh is available.
- Saved local conversations, model switching, context window settings/usage, and manual/automatic compaction.
- Streaming assistant replies with a native Kotlin adaptation of AI SDK `smoothStream`: word-boundary buffering, visible-chat pacing, and faster completion when the chat is in the background.
- Assistant reasoning disclosure, thinking effort controls where the provider/model supports them, and a thinking-mode toggle where supported.
- Markdown rendering including code blocks and phone-width tables with horizontal scroll when needed.
- Image and text-file attachments, camera capture, image preview, and per-model/provider multimodal capability errors.
- Custom OpenAI-compatible provider profiles; API keys are stored encrypted on device.
- Background replies can continue across chats; notifications are intended for background or non-visible-chat completion.

Check source before relying on this list; it summarizes behavior, not a test report.

## UX requirements and latest choices

- Theme choices: default theme, simple light, simple dark; default should follow system unless the user has selected otherwise.
- Floating top controls rather than a full-width top bar.
- Composer remains visually calm, with a theme-colored action button and no animated blue border.
- While waiting/reasoning, show one `Thinking...` shimmer in the assistant's chat area. The highlight is white; the breathing dot and shimmer must not duplicate status text.
- Do not show `Waiting for response…` or `Replying…` inside the composer.
- Replace the down-arrow control with a themed three-dot assistant typing indicator only when the visible chat is generating and the user has scrolled above the latest content. Tapping it jumps to latest.
- Auto-scroll should chase the latest line while follow mode is active; touching or scrolling upward disables follow mode.
- Assistant Copy is hidden while generation is in progress. Completed replies use an icon-only regenerate action; failed/stopped replies retain Retry text.
- Model picker order: models first, sources/providers below.
- User asked for Mono icon theme assets. They approved bundling converted Mono artwork with its GPL-3.0 notices. The work is not implemented yet; do not treat this as complete.

## Planned product areas (not implemented unless source confirms)

- Agent mode that can be enabled/disabled per chat, with controlled tool calling and permission handling.
- GitHub integration as an early plugin/tool integration.
- Projects, library, customization, plugins, memory, personality, contacts/email/calendar, and scheduled tasks.
- Lite mode with minimal context overhead; more context controls and memory generation/management.
- Token/context usage visualization, summarized errors, and future web/search access for current information.
- Safer direct Wi-Fi pairing with laptop companion and firewall limited to the paired phone. This is a reserved future addition, not current networking behavior.

## Non-goals for the immediate mobile milestone

- Do not claim that arbitrary Ollama models support image input, reasoning controls, or tool calls. Query or handle provider capability and show clear fallbacks.
- Do not expose Ollama publicly by default. The current design targets local networking; secure pairing is future work.
- Do not silently turn this into a cloud-only assistant. Internet-hosted custom APIs are opt-in provider choices and are separate from offline/LAN use.
