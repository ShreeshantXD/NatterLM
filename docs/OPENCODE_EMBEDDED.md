# Embedded OpenCode on-device

NatterLM embeds the real OpenCode v2.3.2 harness as a native arm64 Android process running as the app's own UID. No Linux container, Termux/proot, or remote server is involved. The Kotlin app talks to the harness over a loopback-only, password-protected HTTP + SSE API.

## Layout

- `app/src/main/kotlin/dev/natter/mobile/opencode/OpencodeRuntime.kt` — singleton runtime controller: picks a random loopback port and password, extracts the git runtime, prepares tool symlinks, launches the bundled `libopencode.so` binary (`serve --hostname=127.0.0.1 --port=<port>`), polls `/api/info` until healthy, and exposes state as a `StateFlow`.
- `OpencodeRuntimeService.kt` — foreground service (`specialUse` on API 34+, `dataSync` on Q–33) with Stop notification action, exit broadcast receiver, and an idle watchdog: when no UI is visible and `/api/session/active` reports no running sessions, the runtime is stopped after a 60-second grace period. Active sessions keep it alive in the background.
- `OpencodeClient.kt` — OkHttp JSON client (`/api/info`, agents, models, sessions, messages, prompt, interrupt, permissions) plus an SSE `Flow` for `/api/event`.
- `OpencodeConfig.kt` — regenerates `opencode.json` before each runtime start: wires the rebranded NatterCode system prompt into `agents.build.system`, the Ollama provider from Natter's `endpoint` preference (`providers.ollama.settings.baseURL`, `/v1` appended; Ollama models are discovered natively by v2.3.2), and every Natter API provider profile from `ApiProviderStore` as `providers.natter-<id>` (`@opencode/ai/providers/openai-compatible`, `settings.baseURL`/`apiKey`, plus explicit `models` from the cache). Existing unrelated config keys are preserved.
- `OpencodeModelCatalog.kt` — fetches and caches each API provider's OpenAI-compatible `/models` list in `natter_opencode_models` prefs (keyed by endpoint + API key signature). OpenCode 2.3.2 does not implement `discovery.format` for custom providers, so explicit models are required. `OpencodeRuntime.start()` lazily fetches missing lists, and the model picker's refresh button re-fetches every provider, rewrites the config, and calls `/api/location/reload`.
- `CodeCommands.kt` — the app's own slash commands and the pure helpers behind them. Runtime commands such as `/init` are added after them; terminal-only commands answer with what to do instead.
- `CodePanels.kt` — Tools panel (`CODE_TOOLS`, commands under plain names), question card, context, timeline, plugins/MCP/skills, storage and session clean-up panels.
- `OpencodeStorage.kt` — sizes and deletion. It never follows links, and a Documents project is synced up before its copy is removed.
- `app/src/main/assets/natter-tools/` — runtime plugin that repairs the tool calls of small models (wrong field names, lists sent as text, flat questions). Check it with `node scripts/check-natter-tools.mjs`.
- `NatterProjects.kt` — project/workspace manager. Keeps a local workspace plus a SAF-picked `Documents/NatterLM` tree; each immediate subfolder is a project mirrored under `files/opencode/home/projects/<slug>`. Syncs SAF → mirror when opening a project, and mirror → SAF after tool completions, execution end, project switch, and Activity stop. Generated dirs (`.git`, `node_modules`, `build`, `.gradle`, `.idea`, `.cxx`, `__pycache__`, `.dart_tool`, `target`, `.venv`, `venv`) stay on-device and are not synced. Sync is capped at 5,000 files / 250 MB per pass. Deletions in Documents propagate to the mirror; agent deletions are not yet propagated back to Documents.
- `CodeActivity.kt` — self-contained Compose screen launched from the drawer entry "Code agent · beta". It auto-starts the runtime when UI is visible and stopped (Stop/Cancel, Resume after manual stop, Retry on error, no Start button), has a NatterLM-style navigation drawer (New session, Projects, Back to chat, Recent sessions), a project pill + project sheet (choose `Documents/NatterLM`, create/switch project), a model pill + bottom sheet (Ollama, Natter API providers), logs, agent chips, session chips, message/tool/reasoning cards, live streaming text, and permission cards. New sessions default to the same model selected in Natter chat when available, and remember the last Code model in `natter_code` prefs. It is portrait-locked for now.
- `app/src/main/assets/nattercode-system-prompt.md` — OpenCode v2.3.2 Build prompt extracted from the binary and lightly rebranded to NatterCode/NatterLM chat UI.
- `scripts/fetch-opencode-runtime.ps1` — downloads the pinned arm64 package and companion APK, verifies SHA256 hashes, and stages binaries into `app/src/main/jniLibs/arm64-v8a/` and `app/src/main/assets/git-runtime.zip`. Those staged files are gitignored.

## Runtime binaries

Staged by the fetch script (verified on device, arm64-v8a):

- `libopencode.so` — OpenCode 2.3.2 server binary (renamed `.so` so it is packaged as an extractable native lib).
- `libopencode-crhandler.so` — answers system calls that older Android versions block; `libopencode.so` loads it. See [runtime provenance](RUNTIME_PROVENANCE.md).
- `librg.so`, `libgit.so`, `libgit-remote-http.so`, `libbun.so` — ripgrep, git, and Bun/node helper runtimes from the companion APK.
- `assets/git-runtime.zip` — git runtime tree extracted on first start into `files/opencode/usr`.

Environment set for the child process: random 48-hex-char `OPENCODE_PASSWORD` (Basic auth user `opencode`), `OPENCODE_DISABLE_FFF=true`, `OPENCODE_DISABLE_AUTOUPDATE=true`, `OPENCODE_DISABLE_FREE_MODELS=1`, `HOME=<app files>/opencode/home`, workspace `<HOME>/workspace`, user runtime `<app files>/opencode/usr`, PATH with `<app files>/opencode/bin` symlinks (`rg`, `git`, `bun`, `node`), and `GIT_SSL_CAINFO` pointing at the extracted CA bundle.

On-device data under `files/opencode/home/`:

- `workspace/` — the local coding workspace (labeled "Local workspace" in the project picker).
- `projects/<slug>/` — on-device mirrors of SAF projects from `Documents/NatterLM`.
- `.config/opencode/opencode.json` — generated/managed by `OpencodeConfig` (schema, shell, `agents.build.system`, `providers` with Ollama/Natter API profiles and explicit provider `models`). Any extra keys already present are preserved.
- `.local/share/opencode/opencode.db` — SQLite state (sessions, messages, parts); first-run DB is roughly 30 MB with WAL.
- `.local/share/opencode/log/opencode.log` — server log (harmless watcher `EACCES` errors for `/`, `/data`, `/data/data`).

## API and events

Key v2 routes used by the app:

- `GET /api/info`
- `GET /api/agent`, `GET /api/model`, `GET /api/model/default`
- `POST /api/session` (optional `agent` and `model {id, providerID}`), `GET /api/session?limit=50&order=desc&directory=<abs path>`
- `POST /api/session/{id}/model` with `{"model":{"id":"...","providerID":"..."}}`, `POST /api/session/{id}/agent`
- `GET /api/session/active` — map of running sessions, used by the background idle watchdog
- `POST /api/session/{id}/prompt` with `{"text": "..."}`
- `GET /api/session/{id}/message?order=asc&limit=200`
- `POST /api/session/{id}/interrupt`
- `GET /api/session/{id}/permission`, `POST /api/session/{id}/permission/{requestID}/reply` with `{"decision":"once"|"always"|"reject"}`
- `GET /api/event` — SSE
- `PATCH`/`DELETE /api/session/{id}`, `POST .../fork {before}`, `POST .../compact`, `POST .../generate {prompt}` (side question), `POST .../shell {command}`, `GET .../diff`
- `POST /api/session/{id}/revert/stage {messageID}` hides that message and later ones; the next prompt commits it and `DELETE .../revert` takes it back. The messages stay in the list until then, so the app hides them
- `POST /api/location/reload` — reads config, models, plugins and MCP servers again without a restart

Things that are easy to break:

- `agents.title.disabled` must stay on. The runtime otherwise asks the model for a title before it answers; `qwen3.5:4b` spent 134 seconds on that. The app names sessions with `PATCH`.
- Undo restores files, and `/diff` works, only in a Git repository. The app makes one in its own copy of a project (`POST /api/vcs/init`) and keeps generated folders and keys out of it. `.git` is never synced to Documents.
- Form events (`form.created` and so on) carry the session id at `data.form.sessionID`, not at `data.sessionID`.
- `NatterProjects.listDocs` reads a whole Documents folder with one query. `DocumentFile` asks Android again for every name, size and date; with it, saving 288 files took over a minute.
- Ollama's `/v1` API ignores the context length, so the app writes the length Ollama really loaded into the config.
- A local plugin has to be a folder with a `package.json`. A single file is ignored.

Important SSE detail: v2.3.2 sends only `data: {json}` frames (plus `: heartbeat` comments); there is no `event:` line. The event type is at the top-level JSON field `type` and the payload is under `data`, with the session id at `data.sessionID`. `CodeActivity` therefore resolves the type as `event.data.optString("type").ifBlank { event.event }`. Relevant types include `session.execution.started/succeeded/failed/interrupted`, `session.text.started/delta/ended`, `session.reasoning.*`, `session.tool.called/success/failed`, `session.created/renamed`, `permission.asked/replied`.

## Verified behavior (Realme P3, Android 16 / API 36)

- Runtime starts from the app sandbox and reports version 2.3.2 on loopback.
- OpenCode's free models are off. Without a key the runtime offers nine of them by itself, so the app sets `OPENCODE_DISABLE_FREE_MODELS=1` and `policies` in `opencode.json` that allow only `ollama` and `natter-*`. Tested on the real 2.3.2 binary: each one alone removes them, and a session saved with `opencode/big-pickle` fails with "Model unavailable" instead of using another model.
- File writes and shell commands execute in the workspace; sessions persist in `opencode.db` and reload after app restart.
- Live SSE updates render streaming text, completion, auto-rename, and tool results; the chat auto-follows the newest item unless the user scrolls up.
- With `"permission":{"bash":"ask"}` in `opencode.json`, a shell command raises a permission card (Allow once / Always / Reject); Allow once resumes execution.
- Stop from the header stops the runtime; notification Stop also works.
- Runtime-generated `providers` config: Ollama models are discovered natively by v2.3.2 (`/api/tags`), and `natter-*` models appear in `/api/model` and the Code model picker from the explicit `models` written by `OpencodeConfig`. `POST /api/session/{id}/model` switches models on an existing session.
- Reloading models in the picker re-fetches each API provider's `/models` list, rewrites `opencode.json`, reloads the runtime, and keeps the selected source/model (falling back to the source's first model only when the previous model disappeared).

## Pending on-device verification (implemented offline, phone was disconnected)

- Whether `agents.build.system` overrides the Build prompt in v2.3.2 (asset length 7,646 chars; includes tool-usage and formatting sections).
- SAF flow: choose `Documents/NatterLM`, create a project, confirm two-way sync (file edits by agent appear in Documents; Documents changes appear in mirror on next open), and that switching projects restarts the runtime with the new working directory and shows only that project's sessions.
- Background lifecycle: with UI closed and no active session the runtime should stop after ~60 s; with an agent execution running it should stay alive until the execution finishes plus the grace period; reopening the UI should auto-start it.
- Scanner/Play checks after the new dependency (`androidx.documentfile:1.0.1`) and runtime config changes.

## Limitations / next steps

- OpenCode's built-in UI model picker is replaced by a compact sheet. Thinking levels appear only for models that report them.
- The navigation drawer is a lightweight NatterLM-style sidebar (new session, projects, back to chat, recent sessions) rather than full chat-drawer parity; settings/profile/search and incognito are not present in Code.
- Agent file deletions are not synced back to SQLite/Documents projects; only creations/modifications are pushed. No conflict resolution when a file changes both in Documents and in the mirror between syncs.
- All projects share one OpenCode server/DB; the server restarts on project switch, which interrupts any running execution. Switching is therefore disabled while `projectSwitching` but not yet blocked while `busy`.
- Tool output is plain text; diff/file previews and syntax highlighting are future work.
- A runtime kill mid-tool can leave a stale `running` tool part in the UI until the next turn.
- The 207 MB debug APK carries all runtime binaries; prune unused libs or use per-ABI splits for release.
