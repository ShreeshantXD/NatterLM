# Natter

An Android client for chatting with models that you run yourself. The first release connects to Ollama on a laptop over local Wi-Fi; later milestones add llama.cpp on-device inference and a hybrid mode.

## Roadmap

1. **Mobile client:** Connect to Ollama on a laptop over the local network and chat with its installed models.
2. **On-device engine:** Run supported GGUF models on Android through llama.cpp.
3. **Hybrid app:** Let people choose a laptop-hosted or on-device model in the same app.

The current milestone is stage 1: find Ollama on the phone's current Wi-Fi subnet or enter the laptop's private-network address, load models already installed on its Ollama server, and stream chat replies over local Wi-Fi. Automatic discovery probes only the current Wi-Fi subnet on Ollama's default port. The app rejects public internet hosts in its client and has no account, cloud endpoint, analytics, or automatic cloud fallback.

Conversations are stored in a private database on the phone. The chat menu can create, reopen, rename, and delete conversations. Switching models keeps the current conversation context. After a reply, the context meter shows Ollama's prompt-token count against the context length reported for the running model.

Chats need local Wi-Fi between the phone and laptop, but do not need internet. The laptop must be on and running Ollama.

## Android local-network permission

The app currently targets Android SDK 36, where `INTERNET` permits local-network connections. Before raising `targetSdk` to 37 or higher, add Android 17's `ACCESS_LOCAL_NETWORK` runtime permission and explain why Natter needs LAN access before requesting it. See the [Android local network permission guide](https://developer.android.com/privacy-and-security/local-network-permission).

## Laptop setup

1. Install Ollama and make sure at least one model is available on the laptop. For a fully offline setup, transfer the Ollama installer and a GGUF model file to the laptop using USB or another local method.
2. Configure Ollama to listen on the laptop's LAN interface at port `11434` (for example, `OLLAMA_HOST=0.0.0.0:11434`).
3. Keep the firewall limited to your trusted private network. The local Ollama API has no authentication by default; do not expose it to the public internet.
4. Find the laptop's private Wi-Fi IP address and enter `http://<address>:11434` in Natter.

To import a transferred GGUF file into Ollama, create a `Modelfile` beside it containing `FROM ./model.gguf`, then run `ollama create offline-model -f Modelfile`. This uses a local model file rather than a cloud model download. See Ollama's [GGUF import guide](https://ollama.com/blog/improved-performance-and-model-support-with-gguf).

## Build

Open this directory in Android Studio and let Gradle sync. The project uses Kotlin, Jetpack Compose, Android SDK 36, and JDK 17 bytecode. Run the `app` configuration on an Android phone or emulator.

## License

First-party source code in this repository is licensed under the Apache License 2.0; see [LICENSE](LICENSE). Third-party libraries and model weights retain their respective licenses.
