# Where the NatterCode runtime comes from

NatterCode runs OpenCode 2.3.2, which has no official Android build. `scripts/fetch-opencode-runtime.ps1` downloads builds made by other people and checks that they are the same files every time. That proves nothing changed since we chose them, not that they match the official source.

NatterLM is not made, reviewed or endorsed by the OpenCode project.

## What was checked (2026-12-26)

| File | Result |
|---|---|
| `libbun.so` | The same, byte for byte, as Bun 1.4.2 from Bun's own release (`bun-linux-aarch64-android.zip`) |
| `libopencode.so`, the engine | Bun 1.4.0 from Bun's own release. The only difference outside the embedded program is in the list of libraries to load: it also loads `libopencode-crhandler.so` |
| `libopencode.so`, the embedded program | **Not verified.** It holds the same images, grammars and WebAssembly files as the official Linux build, but the JavaScript was built separately (518 script files against 654), so the two can't be compared file by file |
| Native parts for Android inside it (OpenTUI, the terminal) | **Not verified.** They have no official Android build to compare with |
| `libopencode-crhandler.so` | **Not verified.** Its MIT source is in opencode-termux (`tools/shim`), but the file was not rebuilt from it. It answers system calls that older Android versions block |
| `libgit.so`, `git-runtime.zip` | Termux packages, by name, version and SHA-256 in opencode-android's `script/android/termux-manifest.json`. The files were not compared with those packages |
| `librg.so` | Reports ripgrep 15.1.0. Built by opencode-android from the official tag, not rebuilt here |

The runtime can read the open project and the API keys the user adds, so the unverified embedded program is the part that matters most.

## Options

1. **Keep the community build.** No work. We go on trusting one person's build; its own automatic builds are switched off, so there is no public build log.
2. **Build it ourselves from the official source (recommended).** OpenCode is compiled with `bun build --compile`, and Bun 1.4 has an official Android target, `bun-linux-arm64-android`. OpenCode's build script lists no Android target, so we would add one. The file watcher and file finder have Android packages. OpenTUI and the terminal library don't, but NatterCode only uses the server, so they could be left out or built with the Android NDK. The helper for older Android versions can be built from its source. This could run in GitHub Actions, with a public log. It has not been tried yet; the open question is how cleanly the server starts without those two parts.
3. **Rebuild the community version from its recipe and compare.** It would show whether the published file matches its recipe. The recipe has many steps, and the result may differ even when nothing is wrong.
4. **Ask OpenCode for an official Android build.** The best result, but not in our hands.

Nothing has been switched. Option 2 needs a trial build and a full test on a phone first.
