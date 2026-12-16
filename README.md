# Natter

An Android client for chatting with models that you run yourself. The first release connects to Ollama on a laptop over local Wi-Fi; later milestones add llama.cpp on-device inference and a hybrid mode.

## Download

[Download NatterLM v0.1.0-alpha.1 — LAN Chat Preview (APK)](https://github.com/ShreeshantXD/NatterLM/releases/download/v0.1.0-alpha.1/NatterLM-v0.1.0-alpha.1-debug.apk). This is an early, debug-signed preview build.

## Roadmap

1. **Mobile client:** Connect to Ollama on a laptop over the local network and chat with its installed models.
2. **On-device engine:** Run supported GGUF models on Android through llama.cpp.
3. **Hybrid app:** Let people choose a laptop-hosted or on-device model in the same app.

The current milestone is stage 1: find Ollama on the phone's current Wi-Fi subnet or enter the laptop's private-network address, load models already installed on its Ollama server, and stream chat replies over local Wi-Fi. Automatic discovery probes only the current Wi-Fi subnet on Ollama's default port. The Ollama path remains local and internet-free. Natter also offers an optional, manually configured OpenAI-compatible API path; it is used only after the user selects a saved provider and model. There is no account, analytics, or automatic cloud fallback.

Conversations are stored in a private database on the phone. A fresh app launch opens a new chat; if Android restores Natter from its existing background task, the open conversation is restored. Previously saved chats remain in the drawer. When Ollama was the last selected source, Natter reconnects to its saved endpoint and last model at launch, or searches the current Wi-Fi for Ollama if no endpoint has been saved. Saved API providers are not contacted automatically. The chat menu can create, reopen, rename, and delete conversations. Switching models keeps the current conversation context. After a reply, the context meter shows Ollama's prompt-token count against the context length reported for the running model.

Saved conversations remain available while Ollama is disconnected; the chat view shows an offline status and offers a tap through to connection settings.

The composer can attach up to four photos/screenshots or plain-text files. **Camera** opens the phone's camera and attaches the captured photo; **Photos** opens the image picker; **File** selects readable text, code, or data files. Tap an attached image preview to open it larger. Images are resized and kept in the app's private storage; when `BitmapFactory` cannot decode an image, Android 9+ falls back to `ImageDecoder` for formats supported by the device, including HEIF. Image understanding depends on the selected model and provider. Text files are read up to 200 KB each, with an 80,000-character total limit per message, and included as reference content. Attachments stay on the phone until sent to the selected inference provider. Incognito images use temporary storage and are cleared when leaving that chat. Assistant replies render Markdown headings, lists, emphasis, links, code with theme-aware syntax coloring, and horizontally scrollable tables.

Reply generation continues while Natter is in the background using an Android foreground service, with an ongoing progress notification and a completion notification. Android notification permission is requested when a reply starts. Natter does not apply a generation read timeout; Wi-Fi loss, laptop sleep, or the server stopping can still interrupt a local connection.

The left chat drawer lists recent conversations, supports searching by chat title or model, and keeps memory, theme, and model-source settings close at hand. **Default** is the X-inspired theme and follows the device's light or dark setting; **Light** and **Dark** force a simple color palette. Text size and compact or comfortable message spacing remain customizable. The floating top controls stay limited to the drawer and chat-options buttons; connection state is available inside the drawer. The jump-to-latest control is a down-arrow button. UI choices use a shared system informed by the [VoltAgent awesome-design-md collection](https://github.com/voltagent/awesome-design-md) and are documented in [DESIGN.md](DESIGN.md). Preferences are stored locally on the phone.

Memories are explicit and local: tap the bookmark below a user message or add a detail in the Memory panel. Natter includes up to 20 saved details (capped at 3,000 characters) in normal-chat requests when **Use saved memories** is on. Memories can be deleted individually or disabled. **Incognito chat** conversations are not stored in chat history and do not read or add memories. Deleting a regular chat removes its local conversation record.

The Ollama path needs local Wi-Fi between the phone and laptop, but does not need internet. The laptop must be on and running Ollama. An API provider instead needs network access to that provider; use it only when you want the selected conversation and attachments sent there.

## OpenAI-compatible API providers

Open the model picker from the composer, choose **Add API provider**, and enter a label, API base URL, and optional key. Natter loads models from `/models` and sends streaming chat requests to `/chat/completions` under the base URL. For OpenAI, use `https://api.openai.com/v1`; other hosted services and local servers work when they implement these OpenAI-compatible endpoints. A server on a private LAN may use HTTP; hosted endpoints must use HTTPS. Keys are encrypted at rest with an AES-GCM key held by Android Keystore. They are not included in chat history, logs, or source control.

This compatibility layer is not a native adapter for every vendor API. Services that use a different protocol (for example, a provider's proprietary Messages or GenerateContent API) need a dedicated adapter before they can be added. Context-window limits are not standardized by the compatible models endpoint, so Natter does not show a token count or offer context compaction for these providers. Image attachments are sent in the standard OpenAI image-content format, but the selected model must support vision.

The model picker also exposes thinking controls when the backend advertises them. For Ollama, Natter reads each model's `thinking.values` and default metadata from `/api/show`, sends the selected `think` value to `/api/chat`, and shows a collapsible thinking section only when the response includes `message.thinking`, following [Ollama's thinking API](https://github.com/ollama/ollama/blob/main/docs/capabilities/thinking.mdx). For API providers, enable **Provider accepts reasoning_effort** only when that service supports the [OpenAI-compatible field](https://developers.openai.com/api/reference/go/resources/chat/subresources/completions/methods/create); choosing a level then sends `reasoning_effort`, while **Default** omits it. Providers may support different levels per model, and many APIs do not return a separate thinking trace, so Natter does not fabricate one.

## Upcoming additions

These are planned follow-up milestones, not features in the current app:

- **Safer direct Wi-Fi mode:** let the laptop listen on its Wi-Fi address and scope its firewall rule to the phone's reserved DHCP address. This keeps the setup internet-free and limits which LAN device can reach Ollama. The user should get clear setup guidance because the phone's address can change unless the router reserves it.
- **NatterLM laptop companion with phone pairing:** keep Ollama bound to the laptop itself and run a small NatterLM companion service on the laptop. Pair the phone locally (for example, by scanning a one-time QR code), authorize only paired devices, and carry chat requests over the local network. Pairing, recovery, revocation, and firewall behavior need a documented design before implementation.
- **On-device inference:** add llama.cpp for supported Android devices and models.
- **Hybrid mode:** make laptop-hosted and on-device models available through one app experience.

### Longer-term product direction — rough sketch

The broader goal is to make local AI useful for everyday work across a range of hardware, including devices with limited VRAM. The three milestones above remain part of the plan; this is an exploratory direction beyond them, not a promise that these capabilities are already designed or implemented.

- **More clients:** explore a web client and a Windows desktop app that work with the same local models, chats, and laptop companion. Keep the Android app as the current product focus while the first three milestones are developed.
- **Everyday workspace features:** consider project-based workspaces, chat organization, user-controlled memory, and an extensible tools or plugins system, taking inspiration from familiar assistant apps while keeping NatterLM's local-first behavior.
- **Current-information tools:** explore optional web research and page extraction/scraping to help local models answer questions about newer information. Make the network use explicit, show source links, and keep ordinary local chat usable without internet. Any fetched content should be treated as reference material rather than trusted instructions.
- **Hardware-aware use:** investigate practical ways to make the best use of available hardware—such as model choice, quantization, context management, and choosing between phone and laptop inference—so useful workflows remain accessible without requiring high VRAM.

These ideas need product, privacy, security, and technical design before implementation. In particular, online research would be an optional capability and would not change the current stage-1 requirement that phone-to-laptop chat works over local Wi-Fi without internet.

### Future app experience and agent roadmap

The following is a preparation plan only. It does not describe features in the current app or authorize their implementation yet.

- **Provider-neutral product:** grow Natter from an Ollama client into a place to use local Ollama, laptop-hosted, on-device, and user-configured API models. Continue consolidating connection status and provider controls into a provider-neutral experience; keep the chat header free of provider-specific connection banners.
- **Continue the visual-design pass:** the first pass now defines [Natter's Android design system](DESIGN.md), renames the X-inspired look to **Default**, adds **Light** and **Dark** modes, refreshes the searchable left drawer, removes the persistent chat-header connection banner, and simplifies **Jump to latest** to an arrow. Continue reviewing remaining menus, sheets, pickers, and controls against the shared system as product areas grow.
- **Workspace categories:** explore distinct **Projects**, **Library**, **Customize**, **Plugins**, **Memory**, and **Personality** areas, plus optional connections for email, calendar, and contacts and a place to manage scheduled tasks. Let people turn each capability on or off individually.
- **Per-chat agent mode:** keep ordinary chat simple and let a user opt a specific chat into an agent or coding mode. Research OpenCode's harness as an architectural reference for tool registration, task planning, scoped access, previews, cancellation, and review; adapt suitable ideas rather than copying implementation or branding. Make the first plugin an optional GitHub integration for repository operations, with clear scopes and confirmation before changes that affect a repository.
- **Lite chat and context controls:** provide an explicitly minimal mode for smaller Ollama models and short context windows. In Lite mode, send only the conversation and the user's prompt; omit memory, tools, plugins, and extra system context. For other modes, explore per-feature context controls, context budgeting and compaction, user-approved memory generated from chats, a token-usage heat map, and concise summaries of errors.
- **Consistent clients:** carry the provider-neutral design and user-controlled capabilities into the planned web and Windows clients, while keeping Android development focused on the existing milestones first.

These items need separate design, compatibility, privacy, permission, and reliability decisions. They are not commitments to connect personal accounts or run tools automatically.

## Android local-network permission

The app currently targets Android SDK 36, where `INTERNET` permits local-network connections. Before raising `targetSdk` to 37 or higher, add Android 17's `ACCESS_LOCAL_NETWORK` runtime permission and explain why Natter needs LAN access before requesting it. See the [Android local network permission guide](https://developer.android.com/privacy-and-security/local-network-permission).

## Set up Ollama for Natter

Natter connects directly from the phone to Ollama on your laptop over the same Wi-Fi network. Ollama normally listens only on the laptop itself (`127.0.0.1:11434`), so the phone cannot reach it until Ollama is configured to listen on the network. Natter's **Find Ollama on this Wi-Fi** action scans the phone's current Wi-Fi subnet for Ollama on port `11434`; you can also enter the laptop's Wi-Fi address yourself. The [discovery code](app/src/main/kotlin/dev/natter/mobile/OllamaDiscovery.kt) checks Ollama's `/api/tags` endpoint, while chats stream directly through `/api/chat`.

### Windows quick setup

1. Install Ollama on the laptop and make sure it has at least one local model:

   ```powershell
   ollama list
   ```

2. From the NatterLM repository folder, open **PowerShell as Administrator**. Allow scripts for this PowerShell window only, then run the helper:

   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
   .\scripts\setup-ollama-wifi.ps1
   ```

   The helper sets the current Windows user's `OLLAMA_HOST` to `0.0.0.0:11434` and adds a Windows Firewall rule for TCP port `11434` from the local subnet on the **Private** network profile only. It does not change your router or start Ollama for you.

3. If your home Wi-Fi is marked **Public**, change it to **Private only if you trust that network**: Windows **Settings → Network & Internet → Wi-Fi → your connected network → Network profile type → Private**. Do not mark public, guest, school, or café Wi-Fi as Private just to make Natter connect.

4. Quit Ollama from its system-tray menu, then reopen Ollama from the Start menu so it reads the new environment variable. This restart is required after changing Ollama's environment.

5. Find the laptop's Wi-Fi IPv4 address with:

   ```powershell
   ipconfig
   ```

   Look under the connected **Wireless LAN adapter Wi-Fi** for an address such as `192.168.1.45`. Do not enter `localhost` or `0.0.0.0` in Natter; those are not the laptop's phone-reachable address.

6. Open Natter on the phone and tap **Find Ollama on this Wi-Fi**. If it finds more than one server, choose the laptop. If discovery cannot find it or says the Wi-Fi network is too large to scan, enter `http://192.168.1.45:11434` using the laptop's actual Wi-Fi IPv4 address, then tap **Test connection**.

You can check Ollama locally on the laptop before opening Natter:

```powershell
Invoke-RestMethod http://localhost:11434/api/tags | Select-Object -ExpandProperty models | Select-Object name
Get-NetTCPConnection -LocalPort 11434 -State Listen | Select-Object LocalAddress, LocalPort
```

The listener should include `0.0.0.0` or `::` after the restart. If Natter still cannot connect, confirm both devices are on the same non-guest Wi-Fi, the Wi-Fi allows devices to talk to each other, the Windows network is trusted and marked Private, and Ollama has been restarted. No router port-forwarding is needed.

To undo the helper's configuration, run this from an Administrator PowerShell in the repository:

```powershell
.\scripts\setup-ollama-wifi.ps1 -Remove
```

Then quit and reopen Ollama. The helper removes its own firewall rule and clears `OLLAMA_HOST` only if it still has the value the helper set.

### macOS and Linux

For the Ollama macOS app, set the server address and restart the app:

```sh
launchctl setenv OLLAMA_HOST "0.0.0.0:11434"
```

For Ollama installed as a Linux systemd service, run `sudo systemctl edit ollama.service`, add the following under `[Service]`, then reload and restart it:

```ini
[Service]
Environment="OLLAMA_HOST=0.0.0.0:11434"
```

```sh
sudo systemctl daemon-reload
sudo systemctl restart ollama
```

On either platform, allow inbound TCP `11434` only from your trusted local network in the machine's firewall. The Windows helper above does not configure macOS or Linux firewalls.

### Privacy and offline use

The local Ollama API does not require authentication. `OLLAMA_HOST=0.0.0.0:11434` makes the server listen on network interfaces, so keep the firewall scoped to your trusted local subnet, avoid guest or untrusted Wi-Fi, and never expose port `11434` to the public internet. Natter does not need an `OLLAMA_ORIGINS` change because it is a native Android app, not a browser page.

Chats between the phone and laptop do not need internet. The laptop must stay awake with Ollama running, and the model must already be installed. If you need a fully offline laptop setup, transfer the Ollama installer and a GGUF model file by USB or another local method. To import a transferred GGUF file, create a `Modelfile` beside it containing `FROM ./model.gguf`, then run `ollama create offline-model -f Modelfile`. See Ollama's [GGUF import guide](https://ollama.com/blog/improved-performance-and-model-support-with-gguf).

For the platform-specific Ollama setting, see the official [Ollama server configuration guide](https://github.com/ollama/ollama/blob/main/docs/faq.mdx). The Windows helper uses a Private-profile, local-subnet firewall rule; see Microsoft's [`New-NetFirewallRule` documentation](https://learn.microsoft.com/powershell/module/netsecurity/new-netfirewallrule).

## Build

Open this directory in Android Studio and let Gradle sync. The project uses Kotlin, Jetpack Compose, Android SDK 36, and JDK 17 bytecode. Run the `app` configuration on an Android phone or emulator.

## License

First-party source code in this repository is licensed under the Apache License 2.0; see [LICENSE](LICENSE). Third-party libraries and model weights retain their respective licenses.
