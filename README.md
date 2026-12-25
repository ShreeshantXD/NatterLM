# NatterLM

**A local-first Android chat client for the models you choose.** Start with Ollama on your laptop over trusted local Wi-Fi; on-device inference and a hybrid experience are planned next.

[![Android](https://img.shields.io/badge/platform-Android-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Release](https://img.shields.io/badge/release-0.1.0--alpha.1-orange)](https://github.com/ShreeshantXD/NatterLM/releases/tag/v0.1.0-alpha.1)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

> **Early preview:** NatterLM is under active development. The current APK is a debug-signed alpha build; expect rough edges and install it only if you are comfortable testing preview software.

## Get the Android preview

[Download NatterLM v0.1.0-alpha.1 (APK)](https://github.com/ShreeshantXD/NatterLM/releases/download/v0.1.0-alpha.1/NatterLM-v0.1.0-alpha.1-debug.apk) · [Release notes](https://github.com/ShreeshantXD/NatterLM/releases/tag/v0.1.0-alpha.1)

Android may ask you to allow installation from the app used to open the APK. The release page contains the current preview and its notes.

## What works today

- **Chat with Ollama over your local network.** Discover Ollama on the current Wi-Fi or enter the laptop's private address, browse installed models, refresh the list, and receive streamed replies.
- **Keep conversations on your phone.** Chats remain available while the laptop is offline. Incognito chats are not saved and do not use saved memories.
- **Use compatible API services when you choose.** Add an OpenAI-compatible endpoint and optional key. NatterLM does not switch to a hosted service automatically.
- **Attach content.** Capture a photo, select photos, or attach readable text, code, and data files. Image understanding depends on the selected model and provider.
- **Read rich replies.** Markdown, code blocks, and wide tables are rendered for mobile screens.
- **Personalize the chat.** Choose Default, Light, or Dark appearance, adjust text size and spacing, and manage local memories and model thinking controls.
- **Continue generation in the background.** Android shows progress and completion notifications for responses that continue outside the app.

Some options depend on the model or provider. For example, vision, reasoning controls, and context information are not supported uniformly. See [current limitations](#limitations).

## Quick start: Ollama on your laptop

1. Install Ollama on the laptop and make sure at least one model is available (`ollama list`).
2. Connect the phone and laptop to the same **trusted, non-guest Wi-Fi** network.
3. Configure Ollama to accept connections from the phone. Follow the [Ollama network setup guide](docs/OLLAMA_SETUP.md); it includes Windows, macOS, and Linux steps.
4. Open NatterLM, find Ollama on Wi-Fi, or enter the laptop's private Wi-Fi address, such as `http://192.168.1.45:11434`.
5. Choose an installed model and start a chat.

The Ollama workflow needs no internet once the app and model are available locally. The laptop must stay awake and Ollama must be running. Do not expose Ollama's unauthenticated port to the public internet.

## Privacy and network behavior

- Ollama chats go from the phone directly to the Ollama server you configure. NatterLM has no account requirement, analytics, or automatic cloud fallback.
- Chat history, preferences, and memories are stored locally in the app. API keys for compatible providers are encrypted with Android Keystore.
- Adding an API provider is optional. When selected, the conversation and any attachments you send are transmitted to that provider; review its privacy and retention policies.
- The local Ollama server does not require authentication. Use only a network you trust, keep its firewall scoped to that network, and never port-forward Ollama to the internet.

## Limitations

- This alpha targets Android and the first milestone: a phone client for Ollama running on a laptop. It does not yet run models on the phone.
- API support covers OpenAI-compatible `/models` and `/chat/completions` endpoints, not every vendor's proprietary API.
- Vision and reasoning depend on the chosen model and backend. Context token counts and compaction are currently Ollama-specific; compatible API providers may not expose the information needed for them.
- LAN discovery works on the phone's current Wi-Fi subnet. Guest Wi-Fi, client isolation, firewall settings, VPNs, or a sleeping laptop can prevent connection.
- This is an early project. Please report reproducible issues with device, Android version, provider, and relevant app logs, while removing private prompts, addresses, and API keys.

## Roadmap

The project is planned in three milestones:

1. **Mobile client** — connect to models hosted on a laptop. This is the current alpha.
2. **On-device engine** — investigate llama.cpp and supported GGUF models on Android.
3. **Hybrid app** — bring laptop-hosted and on-device models into one experience.

A laptop companion with device pairing, web and Windows clients, agent tools, plugins, and optional web research are longer-term ideas. They are not implemented features or commitments. The project notes and handoff material are in [`docs/`](docs/) and [`DESIGN.md`](DESIGN.md).

## Build from source

### Requirements

- Android Studio with Android SDK 36
- JDK 17
- Android device or emulator running Android 8.0 (API 26) or newer

Open the repository in Android Studio and let Gradle sync, or build a debug APK from the repository root:

```bash
./gradlew assembleDebug
```

On Windows:

```powershell
.\gradlew.bat assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Debug builds are for development and are not release-signed. For everyday use on a phone, connect it and run `scripts/install-phone.ps1` instead: it installs the optimised build, which is much smoother.

## Contributing

Issues and pull requests are welcome. For a useful bug report, include steps to reproduce, the device and Android version, the selected model/provider, and sanitized logs. Never include API keys or private conversation contents. For larger changes, open an issue first so the approach can be discussed.

## License

NatterLM's first-party source code is licensed under the [Apache License 2.0](LICENSE). Third-party dependencies and model weights are governed by their own licenses.
