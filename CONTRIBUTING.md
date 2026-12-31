# Contributing to NatterLM

Bug reports, fixes and ideas are welcome. For anything larger than a small fix, open an issue first so we can agree on the approach.

## Set up

You need Android Studio with Android SDK 36, JDK 17, and an arm64 phone running Android 8.0 or newer.

```bash
git clone https://github.com/ShreeshantXD/NatterLM.git
cd NatterLM
./gradlew assembleDebug
```

On Windows use `.\gradlew.bat`. Chat works with nothing else installed.

**NatterCode only:** the on-device coding agent needs runtime binaries that are too large for git. On Windows, run `scripts/fetch-opencode-runtime.ps1` before building. It downloads pinned versions and checks their SHA-256 hashes.

**GGUF models on the phone only:** run `node scripts/fetch-llama-runtime.mjs` before building. Without it the app builds and works, but doesn't offer `.gguf` models.

**Checking speed:** debug builds are always slow. On Windows, `scripts/install-phone.ps1` installs the optimised build on a connected phone.

## Find your way around

- [Architecture](docs/ARCHITECTURE.md): where things live and how a reply flows through the app
- [Design system](DESIGN.md): colours, type and interaction rules
- [NatterCode runtime](docs/OPENCODE_EMBEDDED.md): how the coding agent is embedded

## Before you open a pull request

1. Run `./gradlew testDebugUnitTest lintDebug assembleDebug`. The same checks run on every pull request.
2. Try the change on a phone if a user can see it, and add a screenshot.
3. Add a small test for new logic such as parsing, storage or permissions.
4. Keep each pull request to one topic. Commit messages look like `fix(chat): keep replies after rotation`.

## Ground rules

- **Privacy:** nothing leaves the phone unless the user chose it. No analytics or automatic cloud fallback.
- **Safety:** treat web pages, files and tool output as untrusted. Tools that change something must ask first.
- **Dependencies:** explain why a new one is needed. Its licence must allow commercial use and redistribution.
- **Secrets:** never commit API keys, signing keys or private conversations.

Contributions are licensed under the [Apache License 2.0](LICENSE), the same as the project.
