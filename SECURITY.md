# Security policy

## Reporting a vulnerability

Please do not post the details in a public issue.

Open the repository's **Security** tab and choose **Report a vulnerability**. If that button is not available, open an issue that says only that you have a security report, and a private channel will be arranged.

Include the version or commit, the steps to reproduce, and what an attacker could do. Leave out real API keys and private chats.

NatterLM is an early preview maintained in spare time, so there is no guaranteed response time. Fixes go into the latest version only.

## Especially useful to report

- API keys or chats leaking to logs, other apps or the wrong server
- Web pages, files or model output making a tool act without approval
- NatterCode reaching files outside its workspace, or its local server being usable by another app

Ollama has no password by default. That is expected behaviour: use it only on a network you trust and never expose it to the internet.
