# Third-party notices

NatterLM's own code is licensed under the [Apache License 2.0](LICENSE). It also uses the work below, which keeps its own licence.

## Libraries in the app

| Project | Licence |
|---|---|
| AndroidX, Jetpack Compose and Material Icons | Apache-2.0 |
| Kotlin and kotlinx.coroutines | Apache-2.0 |
| [OkHttp](https://github.com/square/okhttp) | Apache-2.0 |
| [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) | Apache-2.0 |
| [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) 0.21.0 and [LiteRT](https://github.com/google-ai-edge/LiteRT) 2.5.0, with the parts listed in `litert.txt` | Apache-2.0, parts under several licences |
| [llama.cpp](https://github.com/ggml-org/llama.cpp) b13865 with ggml, and the parts listed in `llama.txt` | MIT, parts under several licences |
| [Gson](https://github.com/google/gson) | Apache-2.0 |
| [jsoup](https://github.com/jhy/jsoup) | MIT |
| [Jakarta Mail and Jakarta Activation](https://github.com/eclipse-ee4j/mail) 1.6.8 for Android | EPL-2.0 (also offered under GPL-2.0 with the Classpath Exception) |
| [Bouncy Castle](https://www.bouncycastle.org/) 1.72, used by PdfBox-Android | MIT |
| Okio, kotlinx.serialization, Guava ListenableFuture, JSpecify, JetBrains annotations | Apache-2.0 |

llama.cpp is not stored in this repository. `scripts/fetch-llama-runtime.mjs` downloads the project's own Android build, checks its SHA-256, removes the debugging data and makes the program look for its libraries in its own folder.

Most icons are converted from the [Mono icon theme](https://github.com/witalihirsch/Mono-icon-theme) at commit 5c69fc5, licensed under GPL-3.0. `scripts/convert-mono-icons.mjs` makes the files in `app/src/main/kotlin/dev/natter/mobile/icons/`; those files are GPL-3.0, not Apache-2.0. Icons without a match are Google's Material Icons (Apache-2.0).

The rules for how models use tools follow [oppi](https://github.com/huggingface/oppi) (Apache-2.0) and are written separately in Kotlin.

The word-by-word reply pacing follows the idea of `smoothStream` in the [AI SDK](https://github.com/vercel/ai) and is written separately in Kotlin.

## Models

The app contains no models. People download them from Hugging Face, each under its own licence. The app shows that licence before the download. The starter list is in `app/src/main/assets/starter-models.json`.

## Fonts

DM Sans, Geist, Hanken Grotesk, Inter, Manrope and Plus Jakarta Sans use the SIL Open Font License 1.1. Their licence texts are in [`app/src/main/assets/font_licenses/`](app/src/main/assets/font_licenses/).

## NatterCode runtime

These programs are not stored in this repository. `scripts/fetch-opencode-runtime.ps1` downloads them, and any APK built afterwards contains them. What we could and couldn't check about these files is in [runtime provenance](docs/RUNTIME_PROVENANCE.md).

| Project | Licence | Source of the binary |
|---|---|---|
| [OpenCode](https://github.com/anomalyco/opencode) 2.3.2, with the npm packages it bundles | MIT, packages under several licences | [opencode-termux](https://github.com/Hope2333/opencode-termux) |
| [Bun](https://github.com/oven-sh/bun) 1.4.0 (inside OpenCode) and 1.4.2 | MIT, with JavaScriptCore/WebKit (LGPL-2.0), TinyCC (LGPL-2.1) and others | opencode-termux and [opencode-android](https://github.com/hi77x/opencode-android) 0.1.1 |
| `libopencode-crhandler` | MIT | opencode-termux |
| [Git](https://git-scm.com/) 2.55.0 | GPL-2.0-only, parts LGPL-2.1 | [Termux](https://github.com/termux/termux-packages), through opencode-android 0.1.1 |
| [libiconv and libcharset](https://www.gnu.org/software/libiconv/) 1.19 | LGPL-2.1 | the same |
| [OpenSSL](https://www.openssl.org/) 3.6.3 | Apache-2.0 | the same |
| [curl](https://curl.se/) 8.22.0 | curl | the same |
| [Expat](https://libexpat.github.io/) 2.8.4, [nghttp2](https://nghttp2.org/) 1.70.0, nghttp3 1.18.0, ngtcp2 1.25.0 | MIT | the same |
| [PCRE2](https://www.pcre.org/) 10.47, [libssh2](https://libssh2.org/) 1.11.1 | BSD-3-Clause | the same |
| [zlib](https://zlib.net/) 1.3.2 | Zlib | the same |
| Mozilla's certificate list | MPL-2.0 | the same |
| [ripgrep](https://github.com/BurntSushi/ripgrep) 15.1.0 | MIT or Unlicense | opencode-android 0.1.1 |

OpenCode's name is used only to say which program this is. The OpenCode project did not make, review or endorse NatterLM.

## Giving out an APK

The full licence texts are in [`app/src/main/assets/licences/`](app/src/main/assets/licences/) and in the app under Settings, About. `node scripts/collect-licences.mjs` collects them again from the pinned versions.

An APK that contains the runtime must come with the source code of its GPL and LGPL parts. For every such release:

1. Run `node scripts/fetch-runtime-sources.mjs`.
2. Attach everything in `outputs/runtime-sources/` to the same GitHub release as the APK: Git, libiconv, the Termux build scripts and patches, Bun, its WebKit folders and TinyCC.
3. Keep those files for at least three years after the last time that version was given out. The app contains a [written offer](app/src/main/assets/licences/source-code.txt) that promises this, which is also what covers other places such as Google Play.
4. When a runtime version changes, update the versions in both scripts, in `source-code.txt` and in the table above.

This is our reading of the licences, not legal advice.

## OpenCode licence

The [NatterCode system prompt](app/src/main/assets/nattercode-system-prompt.md) is adapted from OpenCode:

```text
MIT License

Copyright (c) 2025 opencode

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
