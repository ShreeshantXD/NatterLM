# Play Store release checklist

Status of NatterLM release readiness. Items marked **decision** need owner input before implementation.

## Build and signing

- [ ] **Decision: upload keystore.** Create/obtain Play upload keystore, add `keystore.properties` (ignored by git), configure `signingConfigs.release`, and enroll Play App Signing. Do not commit keystore or passwords.
- [ ] Bump `versionCode` / `versionName` for the first Play release (currently `3` / `0.1.0-alpha.3`).
- [x] Release build is shrunk by R8, with keep rules in `proguard-rules.pro`. Debug build stays unminified.
- [ ] Try the parts R8 could break on a release build: email (Jakarta Mail finds its classes by name), LiteRT-LM and PDF import.
- [ ] Build signed `bundleRelease` (AAB). The last measured AAB was 183,700,652 bytes, before phone models and email were added. The alpha.2 APK was about 191 MB, and llama.cpp adds about 16 MB. Measure the AAB again: Play's base module limit is 200 MB. If it is over, move the NatterCode runtime or one engine into a feature module.
- [ ] Verify 16 KB page-size support on a 16 KB device/emulator. Zip alignment passes `zipalign -c -P 16 4`; ELF LOAD alignment is 16 KB for `libopencode.so`, `libopencode-crhandler.so`, `libbun.so`, `libgit.so`, `libgit-remote-http.so`, but **`librg.so` is 4 KB-only** and should be replaced with a 16 KB-built ripgrep or dropped/patched. `zipalign` check command: `build-tools/36.1.0/zipalign.exe -c -P 16 4 app-debug.apk`.

## Manifest, policy, permissions

- [ ] Review `usesCleartextTraffic="true"`; keep for localhost + user-configured Ollama endpoints, or replace with a network security config and document.
- [ ] `READ_CONTACTS`, `READ_CALENDAR` and `WRITE_CALENDAR` power the Calendar and Contacts plugins, which are off until the user turns them on (not the Code agent). Play requires sensitive-permission declarations and prominent disclosure; **decision:** keep and declare, or gate/remove for first release.
- [ ] Email plugin: Play may ask how email content is used. It goes only to the model the user selected. Add this to Data safety and the privacy policy.
- [ ] Foreground services: `ModelDownloadService` uses `dataSync` for model downloads. `OpencodeRuntimeService` uses `specialUse|dataSync` with property "on-device coding agent runtime server". Prepare Play Console declaration/justification; `ReplyForegroundService` also uses `dataSync`. Confirm `POST_NOTIFICATIONS` runtime request flow and FGS notification behavior.
- [ ] Confirm runtime lifecycle policy: CodeActivity auto-starts the runtime when UI is visible; the FGS idle watchdog keeps it alive while `/api/session/active` has running sessions and stops it ~60 s after the UI closes when idle. Verify on device and align the Play FGS declaration with this behavior.
- [ ] Add Play Console forms: Data safety (prompts, file contents, and what plugins read leave the device only to the selected model provider; web searches go to DuckDuckGo; no analytics), privacy policy URL, content rating, ads declaration (none), app access instructions (no login), target audience, government/financial declarations (none).

## OpenCode runtime and standalone behavior

- [x] Everything except the model stays on the phone, and the model can too in Chat: runtime binaries, git/rg/bun, workspace, sessions in `files/opencode/home`. No laptop/remote harness.
- [x] **Workspace location decided and implemented offline (verify on device):** `Documents/NatterLM` via SAF folder picker; each immediate subfolder is a project mirrored under `files/opencode/home/projects/<slug>`, synced with Documents around turns and on Activity stop. Local workspace remains as fallback. Note: scoped storage prevents direct POSIX access, hence mirroring; generated dirs (`.git`, `node_modules`, `build`, etc.) stay on-device; files deleted on the phone are deleted in Documents too, unless they changed there since the last sync.
- [x] **Model/provider configuration decided and implemented offline (verify on device):** Code model picker sheet lists Ollama (from Natter's `endpoint` pref), and Natter API profiles from `ApiProviderStore` (keys decrypted from Android Keystore at config-generation time, never logged). Runtime config uses `providers` (`@opencode/ai/providers/openai-compatible`, `settings.baseURL`/`apiKey`, `discovery.format=openai`) and `providers.ollama.settings.baseURL`. New sessions default to Natter chat's selected model; last Code model is remembered.
- [x] **System prompt customization decided and implemented offline:** rebranded OpenCode v2.3.2 Build prompt lives in `app/src/main/assets/nattercode-system-prompt.md` and is written to `agents.build.system` before each runtime start (light edits only).
- [x] **Code UI integration decided and implemented offline:** separate `CodeActivity`, restyled with a NatterLM-style navigation drawer, composer with model pill, model picker bottom sheet, project pill/sheet, and auto-start (Stop/Resume/Retry remain). Still portrait-locked; verify layout and polish on device.

## Licensing and notices

- [x] Licence texts for OpenCode, its packages, Bun, Git, Git's libraries, ripgrep and the Android libraries, in the app under Settings, About (`scripts/collect-licences.mjs`).
- [ ] For every release with the runtime, run `node scripts/fetch-runtime-sources.mjs` and attach the files to the release, as in [third-party notices](../THIRD_PARTY_NOTICES.md). **Decision: the app promises the source for three years; legal review before publishing.**
- [ ] **Legal review:** most icons are GPL-3.0 artwork (Mono icon theme). Check that they may ship in one app with the EPL-2.0 mail library, or go back to Material Icons by changing the imports.
- [ ] Decide how to get a verified OpenCode build. See [runtime provenance](RUNTIME_PROVENANCE.md).
- [ ] Ensure Play Data safety matches actual behavior.
- [ ] Google Play asks apps with AI-generated content for a way to report offensive replies inside the app. "Report reply" is in both chats and opens a public GitHub issue. Confirm that this is where reports should go, and check the current policy.

## Testing before upload

- [ ] Install signed release build on arm64 device; test auto-start, first-run extraction, prompts, tools, permissions, Stop/Resume, notification Stop, app restart/session persistence, network loss, and runtime crash/restart.
- [ ] Verify the offline additions on device: generated `providers` in `/api/model`, model switching, `agents.build.system` prompt, SAF project picker + two-way sync + project switching restart, idle watchdog background behavior, drawer/sheets layout.
- [ ] Test a model on the phone, the Clock, calendar and email plugins, a scheduled task, and the file viewer. See [work status](agent-handoff/WORK_STATUS.md).
- [ ] Test with API provider key and Ollama endpoint; test with nothing set up (setup screen) and rate-limit/error states.
- [ ] Test small-screen portrait and tablet/landscape layouts; fix CodeActivity portrait lock if landscape is supported.
- [ ] Verify no secrets in logs (`opencode.log`, logcat), `allowBackup=false`, FileProvider scope, and no exported components beyond launcher.
- [ ] Replace the temporary debug signing key on the `release` build type with the upload key.
- [ ] Run `./gradlew test` and `assembleDebug`/`bundleRelease` before tagging.
