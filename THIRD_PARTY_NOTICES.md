# Third-party notices

NatterLM's own code is licensed under the [Apache License 2.0](LICENSE). It also uses the work below, which keeps its own licence.

## Libraries in the app

| Project | Licence |
|---|---|
| AndroidX, Jetpack Compose and Material Icons | Apache-2.0 |
| Kotlin and kotlinx.coroutines | Apache-2.0 |
| [OkHttp](https://github.com/square/okhttp) | Apache-2.0 |
| [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) | Apache-2.0 |
| [jsoup](https://github.com/jhy/jsoup) | MIT |

The rules for how models use tools follow [oppi](https://github.com/huggingface/oppi) (Apache-2.0) and are written separately in Kotlin.

The word-by-word reply pacing follows the idea of `smoothStream` in the [AI SDK](https://github.com/vercel/ai) and is written separately in Kotlin.

## Fonts

DM Sans, Geist, Hanken Grotesk, Inter, Manrope and Plus Jakarta Sans use the SIL Open Font License 1.1. Their licence texts are in [`app/src/main/assets/font_licenses/`](app/src/main/assets/font_licenses/).

## NatterCode runtime

These programs are not stored in this repository. `scripts/fetch-opencode-runtime.ps1` downloads them, and any APK built afterwards contains them.

| Project | Licence | Source of the binary |
|---|---|---|
| [OpenCode](https://github.com/anomalyco/opencode) 2.3.2 | MIT | [opencode-termux](https://github.com/Hope2333/opencode-termux) |
| [Git](https://git-scm.com/) | GPL-2.0-only | [opencode-android](https://github.com/hi77x/opencode-android) 0.1.1 |
| [ripgrep](https://github.com/BurntSushi/ripgrep) | MIT or Unlicense | opencode-android 0.1.1 |
| [Bun](https://github.com/oven-sh/bun) | MIT, with parts under other licences including LGPL | opencode-android 0.1.1 |

Anyone who distributes an APK containing Git must also meet the GPL's terms, including making the matching source code available.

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
