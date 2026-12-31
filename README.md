# NatterLM

**A local-first Android chat client for the models you choose.** Bring your own: a model on the phone itself, Ollama on your laptop over trusted local Wi-Fi, or an online service you choose.

[![Android](https://img.shields.io/badge/platform-Android-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Release](https://img.shields.io/badge/release-0.1.0--alpha.1-orange)](https://github.com/ShreeshantXD/NatterLM/releases/tag/v0.1.0-alpha.1)
[![CI](https://github.com/ShreeshantXD/NatterLM/actions/workflows/ci.yml/badge.svg)](https://github.com/ShreeshantXD/NatterLM/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

> **Early preview:** NatterLM is under active development. The current APK is a debug-signed alpha build; expect rough edges and install it only if you are comfortable testing preview software.

## Get the Android preview

[Download NatterLM v0.1.0-alpha.1 (APK)](https://github.com/ShreeshantXD/NatterLM/releases/download/v0.1.0-alpha.1/NatterLM-v0.1.0-alpha.1-debug.apk) · [Release notes](https://github.com/ShreeshantXD/NatterLM/releases/tag/v0.1.0-alpha.1)

Android may ask you to allow installation from the app used to open the APK. The release page contains the current preview and its notes.

## What works today

- **Run models on the phone.** Pick a starter model, search Hugging Face, or add a `.gguf` or `.litertlm` file. Works without internet after the download.
- **Use free online models if you like.** Sign in with OpenRouter; only its free models are shown. The app says who receives your messages before the first one.
- **Group chats in projects** with shared instructions and an optional folder.
- **Chat with Ollama over your local network.** Discover Ollama on the current Wi-Fi or enter the laptop's private address, browse installed models, refresh the list, and receive streamed replies.
- **Keep conversations on your phone.** Chats remain available while the laptop is offline. Incognito chats are not saved and do not use saved memories.
- **Use compatible API services when you choose.** Add an OpenAI-compatible endpoint and optional key. NatterLM does not switch to a hosted service automatically.
- **Attach content.** Capture a photo, select photos, or attach PDF, Word, PowerPoint, Excel, text, code, and data files. Image understanding depends on the selected model and provider.
- **Read rich replies.** Markdown, code blocks, and wide tables are rendered for mobile screens.
- **Personalize the chat.** Choose Default, Light, or Dark appearance, adjust text size and spacing, and manage local memories and model thinking controls.
- **Search the web if you turn it on.** It is off by default, and search queries leave your phone.
- **Try NatterCode (beta).** A coding agent that runs on the phone and works in a folder you choose. It uses the same models as the chat: your Ollama server or your own API key. No model or key comes with the app. Your code and prompts go to the model provider you select.
- **Continue generation in the background.** Android shows progress and completion notifications for responses that continue outside the app.

Models on the phone, OpenRouter sign-in, projects, PDF and Word attachments, web search and NatterCode are newer than the v0.1.0-alpha.1 download, so [build from source](#build-from-source) to try them. See the [changelog](CHANGELOG.md).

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
- Plugins such as calendar, contacts and email are off until you turn them on. What they read is sent to the model you chat with, so with an online model it goes to that provider. The email app password is encrypted with Android Keystore.
- The local Ollama server does not require authentication. Use only a network you trust, keep its firewall scoped to that network, and never port-forward Ollama to the internet.

## Limitations

- Models that run on the phone itself are new and need a recent phone with enough memory. Larger models still need Ollama on a laptop or an API provider.
- Android does not let apps read the Clock app's alarms, so NatterLM only lists the ones it set. Outlook and Hotmail accounts cannot be connected for email.
- API support covers OpenAI-compatible `/models` and `/chat/completions` endpoints, not every vendor's proprietary API.
- Vision and reasoning depend on the chosen model and backend. Context token counts and compaction are currently Ollama-specific; compatible API providers may not expose the information needed for them.
- LAN discovery works on the phone's current Wi-Fi subnet. Guest Wi-Fi, client isolation, firewall settings, VPNs, or a sleeping laptop can prevent connection.
- This is an early project. Please report reproducible issues with device, Android version, provider, and relevant app logs, while removing private prompts, addresses, and API keys.

## Disclaimer

- **AI can make mistakes.** Check anything important, and don't rely on replies alone for medical, legal, financial or safety decisions.
- **NatterLM is the app, not the model.** Replies come from the model and provider you choose, under their terms, prices and privacy rules. NatterLM doesn't write or check them.
- **NatterCode can change files and run commands** in the project you open. Look at its changes, and keep a copy of work you can't lose.
- NatterLM is provided as is, without warranty, under the terms of the [Apache License 2.0](LICENSE).

## Build from source

### Requirements

- Android Studio with Android SDK 36
- JDK 17
- 64-bit ARM Android device running Android 8.0 (API 26) or newer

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

Issues and pull requests are welcome. Start with the [contributing guide](CONTRIBUTING.md), which also covers the extra step for building NatterCode. Report security problems privately, as described in the [security policy](SECURITY.md).

## License

NatterLM's first-party source code is licensed under the [Apache License 2.0](LICENSE). Third-party code and fonts keep their own licenses, listed in [third-party notices](THIRD_PARTY_NOTICES.md) and in the app under Settings, About. Model weights are governed by their own licenses.

NatterCode runs [OpenCode](https://github.com/anomalyco/opencode), which is MIT-licensed. NatterLM is an independent project. It is not made, reviewed or endorsed by OpenCode, Ollama or any model provider.
