<div align="center">

<img src="Logo.svg" width="128" height="128" alt="Maid Native Logo" />

# Maid Native

A lightweight, Material 3 themed native Android client for OpenAI-compatible
endpoints. No account, no telemetry, no ads — just a ~2.0 MB APK and your own
server.

[![Android](https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/kotlin-%237F52FF.svg?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge)](LICENSE)
[![Latest Release](https://img.shields.io/github/v/release/HatsyRei/maid-native?style=for-the-badge&color=orange)](https://github.com/HatsyRei/maid-native/releases)

<a href="https://f-droid.org/packages/com.hatsyrei.maidnative/"><img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="80"></a>
<a href="https://github.com/HatsyRei/maid-native/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/HatsyRei/maid-native"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="80"></a>

<p align="center">
<a href="docs/screenshots/chat-multimodal.png"><img src="docs/screenshots/chat-multimodal.png" width="23%" title="Multimodal chat" alt="Chat with an image attachment, a Markdown reply and its generation-stats footnote" /></a>
<a href="docs/screenshots/drawer.png"><img src="docs/screenshots/drawer.png" width="23%" title="Chat drawer" alt="Chat drawer with saved conversations, a New chat action and an overflow menu" /></a>
<a href="docs/screenshots/settings-endpoint.png"><img src="docs/screenshots/settings-endpoint.png" width="23%" title="Endpoint &amp; model" alt="Endpoint, model, sampling, penalty, tools, MCP and thinking settings" /></a>
<a href="docs/screenshots/settings-theme.png"><img src="docs/screenshots/settings-theme.png" width="23%" title="Personalisation" alt="App language, accent, composer background and profile settings" /></a>
</p>

<sub>Multimodal chat · Chat drawer · Endpoint &amp; model · Personalisation<br />
Click any screenshot to view it full size.</sub>

</div>

---

## Features

**Chat**
- Streaming replies with Markdown rendering
- Branching conversations — edit or regenerate any message and flip between versions
- Image, audio and text attachments (for models that support them)
- Share images, audio, text files, text and links from other apps into any chat
- Collapsible reasoning, with a Thinking slider: off, auto, or a reasoning effort level (`low` / `medium` / `high` by default, editable under Advanced), overridable per chat from the composer's + menu
- Reply prefill — start the model's answer and let it continue
- Optional automatic chat titles
- Pinned chats, and the rest sorted by most recent message
- Archive for chats you want to keep but not see
- Per-reply stats: tokens, speed and time to first token

**Long conversations**
- Context compaction — summarise a chat so far and continue from the summary
- Context size warning when a chat nears its limit

**Tools**
- Built-in tools: date & time, dice roller, fetch URL, web search (bring your own engine, e.g. SearXNG) and sandboxed JavaScript
- Linked files the model can read, search and edit
- Remote MCP servers (Streamable HTTP)
- Configurable tool permissions: Off, Ask or Allow

**Endpoints & models**
- Works with any OpenAI-compatible endpoint
- HTTPS with a private CA works once its certificate is installed in Android's settings
- Easy LAN scan to quickly find server hosted locally
- Endpoint presets and a quick model picker
- Per-model display names, context sizes, effort levels, modalities and hiding for saved endpoints
- Optional sampling and penalty controls, left to the server unless set
- Saved system prompts

**Privacy & data**
- API keys encrypted on-device and excluded from backups
- History stored locally and readable offline
- Import / export chats as JSON

**Personalisation**
- AMOLED black theme with a custom accent colour
- Custom names, avatars and composer art
- English and Simplified Chinese

See [SPEC.md](SPEC.md) for the details behind each feature.

---

Maid Native (`com.hatsyrei.maidnative`) is a standalone Kotlin/Compose 
reimplementation of the Maid Android app. All credit for the original design
and behaviour it mirrors goes to:

- [Mobile-Artificial-Intelligence/maid](https://github.com/Mobile-Artificial-Intelligence/maid)
  — the original React Native app.
- [HatsyRei/maid](https://github.com/HatsyRei/maid) — the React Native fork this
  port was made from, and the parity reference used throughout.

The Simplified Chinese translation is based on the catalog contributed by
[@billertwerson-gif](https://github.com/billertwerson-gif) in
[#2](https://github.com/HatsyRei/maid-native/pull/2).

See [SPEC.md](SPEC.md) for the full port specification and the record of the
migration (now closed — milestones M0–M5 complete). This repo is a self-contained
Gradle project, split out from the RN `maid` repo so the native port can evolve
independently.

## Prerequisites

- Android SDK (`ANDROID_HOME` set, or a `local.properties` with `sdk.dir=...`).
  Requires platform `android-37.2` (compileSdk 37 at minor API level 2;
  targetSdk is 36) and a matching build-tools release.
- JDK 21 (used locally at `~/.local/jdks/jdk-21`). Note that `JAVA_HOME` must
  point at a **JDK**, not a JRE — if `./gradlew` is invoked directly with a JRE
  on `PATH` the build fails; `build.sh` handles this for you.

Gradle 9.9.4 is pinned by the wrapper in
`gradle/wrapper/gradle-wrapper.properties`; the rest of the toolchain is pinned
in `gradle/libs.versions.toml`: AGP 9.5.3, Kotlin 2.5.0, KSP 2.3.15, Compose
BOM 2026.12.00. AGP 9 supplies
built-in Kotlin support, so the `org.jetbrains.kotlin.android` plugin is not
applied; the Kotlin and KSP plugin versions are declared on the root
`buildscript` classpath instead.

## Build & deploy

The `build.sh` helper does a **clean** build every time and auto-detects the
local toolchain (falls back to `~/.local/jdks/jdk-21` and `~/android-sdk` if
`JAVA_HOME` / `ANDROID_HOME` are not already exported):

```bash
./build.sh            # clean + release APK (same as `./build.sh release`)
./build.sh debug      # clean + debug APK -> app/build/outputs/apk/debug/
./build.sh release    # clean + release APK (arm64-v8a, minified; signed if keystore.properties exists)
./build.sh test       # clean + unit tests
./build.sh install    # clean + release APK + adb install to a connected device
```

Or drive Gradle directly:

```bash
./gradlew assembleDebug      # debug APK -> app/build/outputs/apk/debug/
./gradlew installDebug       # install to a connected device/emulator
./gradlew assembleRelease    # unsigned release APK (minified, arm64-v8a only)
```

If `ANDROID_HOME` is not exported, create `local.properties`:

```properties
sdk.dir=/home/<you>/android-sdk
```

### Signing

Gradle always builds the release APK unsigned (which is how F-Droid builds it);
`./build.sh release` then signs it with `apksigner`, when a git-ignored
`keystore.properties` exists at the repo root. Copy
[`keystore.properties.example`](keystore.properties.example) and point it at the
release keystore. Without it the release APK stays unsigned, and
`./build.sh install` refuses to run. No keystore or credential lives in this
repo.

Release APKs are signed with one key, so each updates the last in place. Its
certificate SHA-256 fingerprint is:

```
9B:67:9E:75:9B:F8:50:90:53:ED:F2:5B:60:3C:D7:69:1D:4C:77:87:0A:30:2E:D7:4F:26:EE:92:2D:4A:E6:BC
```

Check a download with `apksigner verify --print-certs app-release.apk`, or with
AppVerifier on the device.

## Status

**Port complete.** Behavioural parity with the React Native app has been reached
and signed off on-device (SPEC §7): streaming chat against an OpenAI-compatible
endpoint, conversation-tree logic (with unit tests), Room persistence, settings,
a chat UI with message controls + branch navigation, a navigation drawer, and
Markdown rendering (incremental while streaming). Signed release APK is ~2.0 MB,
against ~20 MB for the React Native build. Remaining items are post-parity
enhancements, listed in [SPEC.md](SPEC.md) §7.1.

## License

[MIT](LICENSE) © 2026 HatsyRei.
