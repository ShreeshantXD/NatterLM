# Connect NatterLM to Ollama

This guide configures a laptop to accept Ollama requests from NatterLM over the same trusted local Wi-Fi network. It does not use router port forwarding. Ollama's local API has no built-in authentication, so follow the network-safety notes before enabling LAN access.

## Before you start

- Install Ollama on the laptop and download at least one model.
- Connect the phone and laptop to the same trusted Wi-Fi. Guest networks and networks with client isolation often block device-to-device connections.
- Keep the laptop awake and Ollama running while chatting.
- Do not use this setup on public, hostel, school, or guest Wi-Fi unless you control the network and have deliberately restricted access. Never expose port `11434` to the public internet.

NatterLM can scan the phone's current Wi-Fi subnet for Ollama on its default port, `11434`, or you can enter the laptop's private Wi-Fi IP address manually. Use an address such as `http://192.168.1.45:11434`; `localhost` and `0.0.0.0` are not reachable laptop addresses from the phone.

## Windows

### Configure Ollama

1. Confirm Ollama has a model:

   ```powershell
   ollama list
   ```

2. In the repository folder, open **PowerShell as Administrator**. Run the helper for the current Windows user and allow its script for this PowerShell window only:

   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
   .\scripts\setup-ollama-wifi.ps1
   ```

   To let in only your phone, add its address, which the app shows under **Settings → Ollama**:

   ```powershell
   .\scripts\setup-ollama-wifi.ps1 -Phone 192.168.1.23
   ```

   Routers can give the phone a new address later. If it stops connecting, look the address up again and repeat the command, or reserve the address in the router.

   The helper sets the current user's `OLLAMA_HOST` to `0.0.0.0:11434` and creates a TCP firewall rule limited to that phone, or to the local subnet when you give no address, and to the **Private** network profile. It does not change router settings or start Ollama.

3. Only if this is a network you trust, set its Windows network profile to **Private**: **Settings → Network & Internet → Wi-Fi → your connected network → Network profile type → Private**. Do not change a public, guest, school, or café network to Private to make the app connect.

4. Quit Ollama from its system-tray menu, then reopen it from the Start menu so it reads the new environment variable.

5. Find the laptop's Wi-Fi IPv4 address:

   ```powershell
   ipconfig
   ```

   Look under the connected **Wireless LAN adapter Wi-Fi**. You can also let NatterLM search the current Wi-Fi network.

6. In NatterLM, choose **Find Ollama on this Wi-Fi**. If discovery does not find the laptop, enter `http://<laptop-wifi-ip>:11434` and select **Test connection**.

### Verify or remove the setup

Check that Ollama responds locally and is listening on a network interface:

```powershell
Invoke-RestMethod http://localhost:11434/api/tags | Select-Object -ExpandProperty models | Select-Object name
Get-NetTCPConnection -LocalPort 11434 -State Listen | Select-Object LocalAddress, LocalPort
```

The listener should include `0.0.0.0` or `::`. If the phone still cannot connect, check that both devices are on the same non-guest Wi-Fi, the access point permits devices to communicate, the Windows network is trusted and marked Private, and Ollama was restarted after configuration.

To remove the helper's firewall rule and clear `OLLAMA_HOST` when it still has the value set by the helper, run from an Administrator PowerShell in the repository folder:

```powershell
.\scripts\setup-ollama-wifi.ps1 -Remove
```

Quit and reopen Ollama afterward.

## macOS

For the Ollama macOS app, set the server address and restart the app:

```sh
launchctl setenv OLLAMA_HOST "0.0.0.0:11434"
```

Allow inbound TCP port `11434` in the macOS firewall only from your trusted local network. The command configures the environment for processes launched from the user's session; restart Ollama after applying it.

## Linux

For Ollama installed as a systemd service, run `sudo systemctl edit ollama.service` and add:

```ini
[Service]
Environment="OLLAMA_HOST=0.0.0.0:11434"
```

Then reload systemd and restart Ollama:

```sh
sudo systemctl daemon-reload
sudo systemctl restart ollama
```

Allow inbound TCP port `11434` in the machine's firewall only from your trusted local network.

## Privacy and offline use

Ollama's local API does not require authentication. Binding to `0.0.0.0` makes it listen on network interfaces; the firewall is what limits which devices can reach it. Keep access restricted to a trusted local subnet, do not use router port forwarding, and never expose port `11434` to the public internet. NatterLM is a native Android app and does not need an `OLLAMA_ORIGINS` browser setting.

Phone-to-laptop chat works without internet when both devices can communicate over the local network and the model is already installed. For a fully offline laptop setup, transfer the Ollama installer and model by USB or another local method. To import a transferred GGUF file, create a `Modelfile` beside it containing `FROM ./model.gguf`, then run:

```sh
ollama create offline-model -f Modelfile
```

For more details, see Ollama's [server configuration guide](https://github.com/ollama/ollama/blob/main/docs/faq.mdx), Microsoft's [`New-NetFirewallRule` documentation](https://learn.microsoft.com/powershell/module/netsecurity/new-netfirewallrule), and Ollama's [GGUF import guide](https://ollama.com/blog/improved-performance-and-model-support-with-gguf).
