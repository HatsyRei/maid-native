# Maid Native — Android Port Specification

Status: **Complete — M0–M5 done, behavioural parity reached and signed off on-device (2026-08-04)**
Owner: hatsyrei
Target: native Android (Kotlin + Jetpack Compose), Android-only, side-by-side with the existing React Native `maid` app during migration.

> **Closed 2026-08-04.** The port is done: every milestone in §7 is complete and the app is the primary target. This document is retained as the record of the port — its analyses (§10, §11–§11.2) remain the reference for why things are built the way they are. Items still listed as deferred (§7.1) are **post-parity enhancements**, not port gaps; new work is tracked as ordinary issues from here on.

> **Progress at a glance (2026-07-29):** Buildable/installable Compose app streaming real chat against an OpenAI-compatible endpoint on a physical device. Conversation-tree logic + reasoning ported with passing unit tests; Room persistence with incremental diff writes; DataStore settings; OkHttp SSE streaming + model listing; full chat UI with message controls (regenerate/revise/modify/copy/delete), branch navigation, a navigation drawer (select/rename/delete conversations), Markdown rendering (library-based, incl. user messages, with an incremental streaming path), a model-selector pill, endpoint subnet scan, chat export/import (RN-compatible), a draggable scroll thumb, and a real launcher icon (Maid Ai monogram). Signed release APK ≈ **2.0 MB** (was ≈1.3 MB before the 2026-07-29 Compose/renderer bump — see §11.2). Remaining big rocks: on-device parity sign-off against the RN app, collapsible-reasoning/markdown-image polish, and the parity backlog in §10.

---

## 1. Motivation

1. **Decouple from upstream.** The RN app is coupled to Expo/React Native release cadence. Every SDK bump (e.g. the Expo 56 migration) drags in regressions we don't own: edge-to-edge enforcement breaking popover positioning, `expo-system-ui` reappearing, Gradle-10 deprecations from `node_modules`, keyboard-controller not emitting `height=0` on API≥30 resume. Native lets us own the entire stack and adopt platform features on our schedule.
2. **Kill RN-specific tech debt.** Several documented, currently-unfixable bugs are RN-induced and simply do not exist natively:
   - Keyboard-inset-stuck + drawer-unpainted after returning from a file picker (upstream `react-native-keyboard-controller` + `react-native-drawer-layout`).
   - Swipe-gesture-vs-native-ripple conflict (RNGH pan hitSlop suppressing `android_ripple`).
   - ~~`<Markdown>` re-parsing the whole growing message every ~80 ms during streaming (O(n²) per response).~~ **Retracted 2026-07-29.** This one is *not* RN-induced and did **not** disappear in the native port — the Compose implementation reproduced it, and worse (once per token rather than throttled to ~80 ms). Measured and documented in §11.1. **Genuinely fixed 2026-07-29 (§11.2)**, not by the port itself but by adopting the renderer's incremental `StreamingMarkdownState`.
3. **Size & battery.** Drop Hermes, the RN runtime, Reanimated/Worklets `.so`s, and the JS bundle. Target a **~5–8 MB APK** (from ~20 MB) and remove per-token JS↔native bridge crossings during streaming.
4. **iOS is explicitly out of scope.** The shipping pipeline is already Android-arm64-only.

## 2. Non-goals

- No iOS / web targets.
- No local on-device model inference (already removed from the RN app).
- No feature expansion during the port — reach **behavioral parity first**, then iterate.

## 3. Target stack

| Concern | RN today | Native target |
|---|---|---|
| Language / UI | TypeScript + React Native + Expo | Kotlin + Jetpack Compose |
| Design system | Material 3 (hand-rolled tokens) | Compose Material 3 (`androidx.compose.material3`) |
| Navigation | expo-router (file-based) | `navigation-compose` (or a small sealed-class nav) |
| Persistence (messages) | `expo-sqlite` + hand-written incremental diff | Room (KSP) — **done** (`data/db/`: entity/DAO/database + `MessageRepository` incremental diff, WAL); legacy JSON snapshot migrated in on first launch |
| Preferences | `@react-native-async-storage` + `use-stored-*` hooks | Jetpack DataStore (Preferences) — **done** |
| HTTP / streaming | `openai` SDK over `expo/fetch` | OkHttp 5 (SSE) — **done** |
| Markdown | `@novastera-oss/react-native-markdown-display` | **Done: `com.mikepenz:multiplatform-markdown-renderer-m3` v0.46.0** (pure Compose, Material 3). `ui/markdown/Markdown.kt` wraps it as `MarkdownText` (settled messages, parsed once via the synchronous `parseMarkdown()` and cached) and `StreamingMarkdownText` (in-flight replies, incrementally parsed via `StreamingMarkdownState`), body pinned to `bodyMedium`. Code blocks (fenced and indented) render through `ui/markdown/CopyableCode.kt`, which adds a top-right copy button that turns into a tick for ~1.5 s after copying. Tables render through `ui/markdown/ChatMarkdownTable.kt`, which sizes columns to their content and wraps cells instead of the renderer's equal-width, single-line ellipsized cells (#14). Math (`$…$`, `$$…$$`, also in the plain-text reasoning block) is approximated as Unicode text by `ui/markdown/Latex.kt` (#11): symbols, scripts, math alphabets and accents map to Unicode, while fractions, roots and environments are linearised; there is no typesetting engine. See §11.2. |
| Images (markdown) | expo-image / Glide | Coil |
| Clipboard | expo-clipboard | `ClipboardManager` / Compose `ClipboardManager` |
| File pick / export | expo-document-picker | Storage Access Framework (`ActivityResultContracts`) |
| Keyboard insets | react-native-keyboard-controller | Compose `imePadding()` / `WindowInsets` |
| Gestures / drawer | RNGH + react-native-drawer-layout | `ModalNavigationDrawer` + Compose gestures |
| Async | Promises | Coroutines + Flow |
| DI (optional) | — | Hilt (or manual — keep minimal early) |

### Toolchain (prototype, verified locally)
- JDK 21 (`~/.local/jdks/jdk-21`), compiling to JVM 17 bytecode (no separate toolchain provisioning).
- Android SDK: compileSdk **37.2** (`release(37) { minorApiLevel = 2 }`), targetSdk **36**, minSdk **28** (raised from 26, the floor of `androidx.javascriptengine`, in 1.10.1: a v3-only signature requires API 28. It was adopted to carry a signing-key rotation lineage, dropped in 1.12.1 because the F-Droid client compares installed apps against the oldest signer in a lineage, so F-Droid installs could never update). compileSdk 37.1 is the floor imposed by Compose UI `1.13` (markdown-renderer `0.46.0` needs 37); targetSdk is held at 36 deliberately, since compiling against newer APIs is independent of opting in to new runtime behaviour.
- Gradle **9.9.4**, AGP **9.5.3**, Kotlin **2.5.0**, KSP **2.3.15**, Compose BOM **2026.12.00**, Room **2.8.5**, OkHttp **5.5.1**.
- AGP 9 supplies **built-in Kotlin**, so `org.jetbrains.kotlin.android` is no longer applied (it is incompatible with AGP 9's new DSL). AGP pins KGP/KSP to its own baseline, so our higher versions are declared on the root `buildscript` classpath (`kotlin-gradle-plugin`, `symbol-processing-gradle-plugin`).
- `androidx.compose.material:material-icons-core` is now an explicit dependency; recent `material3` no longer brings it in transitively.
- `applicationId = com.hatsyrei.maidnative` (distinct from `com.hatsyrei.maid`) → installs **side-by-side**.

## 4. Feature inventory (parity checklist)

Derived from the current RN app. Each item is a parity target for the native app.

### 4.1 Endpoint & model
- [x] OpenAI-compatible base URL (default `https://api.openai.com/v1`), editable, with a reset-to-default button. *(Since 2026-10-27 fresh installs start with no endpoint; the field's placeholder suggests `http://127.0.0.1:9931/v1`, and plain HTTP still needs "Allow HTTP endpoints". A one-time DataStore migration pins installs that relied on the old default to it.)*
- [x] API key (required only for the official OpenAI endpoint; `local-openai-compatible` placeholder allowed otherwise).
- [–] ~~Custom default headers (key/value map).~~ **Dropped 2026-07-29** — unused in practice. The RN app exposes an editor for it; neither of us has ever populated it. Not worth the settings-screen surface area.
- [–] ~~Custom request parameters (arbitrary map merged into the completion body; UUID-keyed rows in the editor).~~ **Dropped 2026-07-29** — same reason. Note that `OpenAiClient` still *accepts* a parameters map, so only the editor UI is cancelled; wiring a caller back up later is cheap if a real need appears.
- [x] Model list via `GET /models`, refreshed on endpoint change; auto-select first / preserve valid stored selection. *(Refresh-on-focus not wired; refresh is manual + on endpoint change.)*
- [x] Endpoint auto-discovery: subnet scan for OpenAI-compatible hosts. *(`data/remote/EndpointScanner.kt`, port of RN `scan-endpoint.ts`: probes `http://<ip>:8080/v1/models` across the local /24 then extended /21, 400ms timeout, 64-way concurrency. Scan button next to Base URL field opens the scan options dialog (port + subnet, persisted); confirming it starts the sweep, with a spinner while scanning and a check on success. Validating the URL already in the field was dropped 2026-08-11 — Refresh models covers it.)*

### 4.2 Chat / streaming
- [x] Streaming chat completions (SSE), incremental token append.
- [x] Stop / abort mid-stream.
- [–] ~~Retry (maxRetries=3) parity.~~ **Dropped 2026-07-29** — the RN app inherits `maxRetries: 3` from the `openai` SDK default rather than choosing it. Against a local endpoint a failure is almost always "server is down", where silent retries just delay the error and burn radio; against the official API, a hard failure surfacing immediately is the more honest behaviour. Manual resend is one tap.
- [x] Drop trailing empty assistant placeholder before sending (prevents llama.cpp assistant-prefix corruption).
- [x] "Reasoning" content: parsed (`domain/Reasoning.kt`) and rendered in a collapsible section (default collapsed, chevron header).
- [~] Streaming render throttle: using `Flow.buffer()`; conflation/sampling not yet tuned. Fixed a separate bug where org.json returned literal `"null"` for the opening `content:null` delta. **Update 2026-07-29:** a render-path throttle is no longer the priority lever it was. The quadratic markdown re-parse it would have masked is gone — the streaming bubble now parses incrementally (§11.2), and `snapshotFlow` conflation there already collapses token bursts that outrun the parser.

### 4.3 Conversation tree (the high-risk port)
- [x] Port `message-nodes` (`domain/tree/`): nodes with `id/role/content/root/parent/child/metadata`, branching, `getConversation`, `hasNode`, sibling navigation, delete/subtree, makeRoot, etc.
- [x] Edit-and-resend (revise), edit-in-place (modify), regenerate (branch + stream), delete (node/subtree), copy.
- [x] Branch navigation controls (prev/counter/next), hidden when a single sibling.
- [x] **Test-first**: Kotlin test suites (`MessageTreeTest`, `ReasoningTest`) mirror the JS behavior; green.

### 4.4 Persistence
- [x] Room schema mirroring the `messages` table (`id, role, content, root, parent, child, metadata`), WAL. *(`data/db/`: `MessageEntity`/`MessageDao`/`MaidDatabase`; WAL journal mode enabled. One-time migration seeds Room from the legacy `filesDir/messages.json` snapshot, then retires the file.)*
- [x] Incremental diff writes (only changed rows upsert, vanished ids delete). *(`MessageRepository` diffs each save against a last-persisted snapshot: `@Upsert` only changed/new nodes, delete only vanished ids, and skip the DB entirely when nothing changed. Writes are coalesced through a CONFLATED channel with a single consumer so bursts collapse to one write and diff state is never touched concurrently.)*
- [~] Structural-vs-content save distinction: persists on structural change and at stream end; per-token content is **not** persisted (churn suppressed) — but that means a force-close mid-stream loses the partial reply.
- [x] Hydrate on load (root restored from stored mappings). *(Mid-stream crash resilience pending — see above.)*

### 4.5 UI / UX (Material 3 parity)
- [x] Hardcoded dark theme seeded from `#2196F3` (Compose M3 color scheme). *(Dynamic color optional/later. **AMOLED-tuned**: every `ColorScheme` role is set explicitly in `ui/theme/Theme.kt` — any role left to `darkColorScheme()`'s defaults falls back to Material's baseline dark neutrals, which are purple-tinted (`surfaceContainerLow` #1D1B20, `surfaceContainer` #211F26, `surfaceContainerHigh` #2B2930) and clash with the blue seed. Replaced with a black-anchored blue-neutral ramp: `background`/`surface`/`surfaceDim`/`surfaceContainerLowest` = pure #000000, containers #0C1015 → #1F2630. `surfaceTint` = transparent so tonal elevation can never lift the canvas off black.)*
- [x] Composer pill (rounded, borderless multiline input, filled send/stop button, enabled/disabled transition).
- [~] Conversation list on a single tonal container; role labels; Markdown body + code/blockquote styling. *(Markdown via `multiplatform-markdown-renderer-m3`; both user and assistant messages render as Markdown; markdown **image** rule pending — needs Coil.)*
- [x] Long-press message menu (revise/modify/copy/delete; regenerate for assistant). *(Anchored to the touch point; trailing M3 icons; delete behind a confirm dialog.)*
- [x] Model selector pill + dropdown menu in the top bar (RN parity). *(Pill hidden when no models available; dropdown menu centered on the pill. Lists over 8 models get a search band at the top of the menu (every space-separated term must match); rows are lazy; the menu re-fits above the keyboard by polling the host's visible frame while the field is focused.)*
- [~] Navigation drawer: conversation list, rename, delete (with confirm dialog), constrained width (right sliver), keyboard dismissed on open. *(Export (per-chat), import (multi-file), and backup-all done via SAF; RN-compatible JSON format.)*
- [x] Custom scroll thumb. *(`ui/chat/DraggableScrollbar.kt`: draggable scroll thumb for the conversation view.)*
- [x] Edge-to-edge with correct status/nav bar insets. *(Fixed keyboard double-inset via `windowSoftInputMode=adjustResize`. Auto-scroll removed 2026-07-27; instead a bottom spacer (`viewport − 96dp`, a trailing `Spacer` item under `BoxWithConstraints`) lets the user scroll the last message up near the top and scroll ahead to watch streaming text — mirrors RN commit `dd8fb76`.)*
- [x] App icon + Android 12 splash. *(Real adaptive launcher icon — Maid Ai monogram foreground with padding. The splash is the **platform-generated** one: API 31+ builds it automatically from the adaptive icon plus the theme's `windowBackground`, which `Theme.MaidNative` sets to `@color/ic_launcher_background` so the two match and the transition reads as deliberate. No `androidx.core:core-splashscreen` and no `windowSplashScreenAnimatedIcon`/`postSplashScreenTheme` — API 28–30 therefore gets a plain coloured window rather than an icon splash, which is accepted.)*
- [x] Simplified Chinese UI. *(Standard resources: `res/values*/strings_<area>.xml`, `values-zh-rCN` mirrors them; lint `MissingTranslation` guards coverage. Settings → App → Language chip opens the system per-app language screen on 13+ (`res/xml/locales_config.xml`), an in-app dialog on 26–32 (`data/prefs/AppLocale.kt`, SharedPreferences + `attachBaseContext` + recreate; the view model resolves strings through `AppLocale.wrap`). Domain labels stay English; the UI maps built-in tool/sampling labels. Model-facing text, stored data (`New Chat` title, export names), units and server/MCP errors stay English. Chinese wording started from @billertwerson-gif's catalog in PR #2.)*

## 5. Architecture (native)

```
com.hatsyrei.maidnative
├── data
│   ├── db          (Room: MessageEntity, MessageDao, MaidDatabase)
│   ├── prefs       (DataStore: endpoint, apiKey, model, headers, parameters)
│   └── remote      (OpenAI client: models list, streaming completions, endpoint scan)
├── domain
│   ├── tree        (MessageNode + branching ops, ported from message-nodes)
│   ├── tools       (on-device tools, tool-call storage + `{{tool:N}}` marker parsing)
│   └── model       (domain types)
├── ui
│   ├── theme       (Color, Theme, Type — M3)
│   ├── chat        (ChatScreen, ChatViewModel, composer, message list, menus)
│   ├── settings    (SettingsScreen, fields)
│   └── drawer      (conversation list, rename/export/import)
└── MainActivity    (edge-to-edge, NavHost)
```

State: `ViewModel` + `StateFlow`; streaming via `Flow<String>` collected in the VM. No global singletons beyond DB/DataStore/HTTP client (manual DI or Hilt).

## 6. Migration / coexistence strategy

- The native app lives in its **own repository** (`maid-native-experimental`) as a standalone Gradle project with its own wrapper, independent of the RN `maid` repo. (It was originally prototyped inside `maid/native/` and split out once the vertical slice was working.)
- Distinct `applicationId` (`com.hatsyrei.maidnative`) → both APKs install and run side-by-side on one device for A/B comparison during the port.
- **Data note:** the two apps have separate sandboxes; the native app does **not** read the RN app's SQLite DB. If we want to carry conversations over at cutover, add a one-time import (read the RN DB via an exported backup file through SAF). Out of scope for the prototype.
- Cutover: once parity + on-device sign-off is reached, promote the native app to `com.hatsyrei.maid` (or keep the new id and treat as a fresh install).

## 7. Milestones

1. **M0 — Prototype:** ✅ **Done.** Buildable/installable Compose skeleton, dark M3, side-by-side id, signing.
2. **M1 — Tree core:** ✅ **Done.** `message-nodes` Kotlin port + test parity ✅. Room schema + incremental diff persistence ✅ (`data/db/`, WAL, one-time migration off the legacy JSON snapshot). Remaining gap: partial replies are not persisted mid-stream, so a force-close during generation loses the in-flight reply (§4.4).
3. **M2 — Streaming:** ✅ **Done.** OpenAI client (models + SSE completions + abort) ✅, settings (DataStore) ✅, model selection ✅, endpoint scan ✅. Retry parity dropped (§4.2).
4. **M3 — Chat UI:** ✅ **Done.** Message list, Markdown (`multiplatform-markdown-renderer-m3`, user + assistant, incremental while streaming), reasoning (collapsible), composer, long-press menu, branch navigation, model-selector pill, draggable scroll thumb ✅. Markdown images deferred (needs Coil — §7.1); no other RN markdown feature is missing.
5. **M4 — Drawer & data ops:** ✅ **Done.** Drawer conversation list + rename + delete ✅. Export / import / backup-all ✅ (SAF, RN-compatible format + `validateMappings` port). Endpoint scan ✅. Custom headers/params editors dropped (§4.1).
6. **M5 — Polish & parity sign-off:** ✅ **Done (2026-08-04).** Edge-to-edge + keyboard-inset + scroll-hijack fixes, real launcher icon, Android 12 splash ✅. Size verification ✅ (2.0 MB signed arm64 vs ~20 MB RN — §11.2). Battery audit ✅ (§11/§11.1/§11.2: retry loop, per-token map copy, and the quadratic markdown re-parse all fixed; remaining items assessed and accepted). **On-device A/B against the RN app ✅** — the parity backlog in §10 is closed out, with the last gestural fixes (multi-finger menus, half-open drawer, drawer open-swipe region) verified on-device 2026-08-04.

### 7.1 Post-parity backlog (deferred, not port gaps)
None of these block the sign-off above; each is either an enhancement beyond RN parity or a polish item accepted as-is.

1. Persist partial replies so a mid-stream force-close does not lose the in-flight response (§4.4). Matches RN behaviour today — the RN app loses it too — so it is an improvement, not a regression.
2. Markdown images (Coil) — the one RN markdown rule not ported; no assistant reply we exercise emits images against a local endpoint.
3. Composer font parity and a dynamic-theming pass (§4.5, §10 Composer).
4. Server-side tools: list and run llama-server's own tools (`--tools`, `--mcp-servers-config`) through its `/tools` endpoint, reusing the tool-call loop (§10 Deferred enhancements → Tool calling).
5. ~~Remote MCP servers (Streamable HTTP, bearer/header auth only) as another tool source, with per-tool toggles in the Tools dialog.~~ Done 2026-10-19, with its own MCP chip and dialog (§10 Deferred enhancements → MCP servers).
6. PDF attachments — benched 2026-12-03; options and size costs in §10 Deferred enhancements → PDF attachments.

*(Done: Markdown renderer swap, Room persistence, endpoint scan, export/import, model-selector pill, draggable scroll thumb, real launcher icon, collapsible reasoning, Android 12 splash, on-device verification of the §11.2 rework, scroll-position-after-Settings fix, menu/drawer gesture arbitration, customizable display names, on-device tool calling. Dropped: custom headers/params editors, retry parity.)*

## 8. Risks

- **Tree logic regressions** — mitigate with test-first port (M1).
- **Markdown fidelity** — Markwon vs Compose renderer differ from the RN lib; budget a styling pass.
- **SSE edge cases** — reconnect/retry/`[DONE]`/partial-chunk framing re-owned; cover with tests against a mock server.
- **Version drift** — Gradle pinned in `gradle/wrapper/gradle-wrapper.properties`, AGP/Compose and libraries in `gradle/libs.versions.toml`; upgrades are deliberate.

## 9. Prototype build/deploy

```bash
./build.sh                       # clean debug build (auto-detects toolchain)
./build.sh install               # clean debug build + adb install
# or drive Gradle directly:
./gradlew assembleDebug          # or installDebug with a device attached
# APK: app/build/outputs/apk/debug/app-debug.apk
```
Requires `ANDROID_HOME` (or a `local.properties` with `sdk.dir`) and JDK 17+ (JDK 21 used locally). See `README.md`.

## 10. Known issues & parity backlog (opened 2026-07-23, maintained since)

Concrete bugs and visual-parity gaps noted while exercising the prototype on-device. Resolved items are kept with their fix notes rather than deleted, so the reasoning stays discoverable.

### Composer
- [x] **Keyboard lift overshoot (FIXED 2026-07-23):** the composer was raised by ~one extra nav-bar height because the content `Column` applied both the Scaffold's bottom inset (`.padding(padding)`, which includes the navigation bar) and `.imePadding()` (whose IME inset also spans the nav-bar region under `adjustResize`) — double-counting the nav bar. Fixed by inserting `.consumeWindowInsets(padding)` between them so `imePadding()` only adds the height beyond the already-consumed nav-bar inset. Verified on-device.
- [x] **Message typography parity (FIXED 2026-07-27):** the role label and message body sizes were swapped. Corrected to the RN scale (`utilities/typography.ts`, standard M3): role label = `titleMedium` in `primary`; message/markdown body = `bodyMedium`; reasoning = `bodyMedium` italic in `onSurfaceVariant`; reasoning toggle = `labelLarge` in `primary`.
- **Font parity:** composer *input* font family/size still differs from the RN app. Match the RN typography (family + size + weight).
- [x] **Model selector pill (FIXED 2026-07-27):** added a centered model-selector pill + dropdown in the top bar (hamburger | pill | settings), mirroring the RN layout. Model selection still also available in Settings.

### Navigation drawer
- [x] **Drawer width (FIXED 2026-07-27):** `ModalDrawerSheet` constrained to 85% width so a right-hand sliver of the chat shows behind it (RN parity).
- [x] **New-chat creates an entry (FIXED 2026-07-27):** the New-chat (+) action now creates the `system` root node up front (`ChatViewModel.newChat`, mirroring `drawer-content.tsx` `createChat`) and makes it the active chat, so the conversation shows in the drawer immediately; the first `submit` attaches to that existing root.
- [x] **Keyboard dismiss on open (FIXED 2026-07-27):** opening the drawer now clears focus and hides the IME so it no longer overlays the conversation list.
- [x] **Back button parity (FIXED 2026-07-27):** a `BackHandler` closes the open drawer (and Settings returns to chat) instead of the system Back leaving the app.
- [x] **Drawer stays open on interaction (FIXED 2026-07-27):** selecting a chat or tapping New-chat no longer auto-closes the drawer; it switches the active chat behind the open drawer and persists until the user swipes it away.

### Menus
- [x] **Long-press menu position (FIXED 2026-07-27):** message and drawer long-press menus now pop up centered on the touch point via a raw `Popup` + custom `PopupPositionProvider` (`TapContextMenu`), mirroring the RN app's zero-size anchor at `pageX/pageY`. (The earlier `DropdownMenu(offset=…)` approach drifted to screen edges for wide anchors.)
- [x] **Chat entry menu trigger (FIXED 2026-07-27):** drawer chat entries now open their menu via long-press (custom `DrawerChatItem` with a selected-state pill), matching RN; the three-dot icon was removed.
- [x] **Menu styling (FIXED 2026-07-27):** pop-up menus now use rounded corners and trailing M3 icons (Regenerate/Refresh, Modify/Edit, Revise/Send, Copy, Delete/Delete-red; Rename/Edit in the drawer), with a divider before Delete. Width tightened (`widthIn` ~168–172dp) + column padding so the trailing icon sits near the label and content clears the rounded edges; the model-picker dropdown got extra horizontal item padding too.
- [x] **Delete confirmation (FIXED 2026-07-27):** both message-delete and conversation-delete now go through a confirm `AlertDialog`.
- [x] **Simultaneous multi-finger long-press opened multiple menus — FIXED 2026-08-04 (analysed 2026-07-30).** Long-pressing two distinct long-pressable items (two message bubbles, two drawer pills) with two fingers at once opened *both* context menus. Root cause was three layers each behaving as designed, with no coordinating authority:
  1. **Pointer dispatch is per-hit-test-path.** Android delivers multi-touch as one `MotionEvent` stream with multiple pointer IDs; Compose's `HitPathTracker` hit-tests each pointer independently and dispatches only the pointers that landed on a node to that node's `pointerInput`. Each `detectTapGestures` instance therefore sees exactly one down and is unaware the other exists. `detectTapGestures` handles multi-touch *within* one node (extra pointers cancel the gesture) but Compose provides no cross-node gesture arbitration — sibling nodes are peers.
  2. **Each long-press timer is its own coroutine.** `awaitLongPressOrCancellation` is a `withTimeout` inside each node's `awaitEachGesture` loop, so both expire ~500 ms after their respective downs and both set their own `menuOpen = true`.
  3. **Menu state was composable-local and popups are separate windows.** `menuOpen` was a per-`MessageItem` / per-`DrawerChatItem` `remember`, so nothing enforced mutual exclusion. `TapContextMenu` uses a raw `Popup`, which dismisses on outside touch via `FLAG_WATCH_OUTSIDE_TOUCH` → `ACTION_OUTSIDE`; that only fires for a `DOWN` arriving *after* the popup window is attached. Both fingers went down ~500 ms *before* either popup existed, and Android never re-routes an in-flight gesture to a window added mid-gesture — so neither popup ever saw an outside touch.

  Layers 1–2 are not fixable from app code (and the classic View system behaves identically — `ViewGroup` splits pointers across children by default since API 11, each arming its own `CheckForLongPress`), so the fix targets layer 3: **hoist the state**. `MenuController` (`ui/chat/ChatMenu.kt`) holds a single `openId: String?`, published through `LocalMenuController` (a `staticCompositionLocalOf`) and provided once in `ChatScreen` around the whole `ModalNavigationDrawer` so the message list and the drawer share one slot. `MessageItem` (`"message:{node.id}"`) and `DrawerChatItem` (`"chat:{root.id}"`) call `menus.open(menuId)` from `onLongPress` and read `menuOpen` through `remember(menuId) { derivedStateOf { menus.openId == menuId } }` — the `derivedStateOf` matters, since a plain `menus.openId == menuId` read would recompose *every* visible bubble on every menu toggle. A second long-press therefore replaces the first rather than adding a window. Each item also closes its own slot in `DisposableEffect(menuId) { onDispose { … } }`, preserving the old behaviour where a menu on an item scrolled out of the `LazyColumn` does not come back when it scrolls in again. Rejected alternatives: putting `openMenuId` in `ChatViewModel` (transient UI state, and it would have to survive process death for no reason), and disabling pointer splitting on the container (breaks legitimate multi-touch in that subtree).

- [x] **A half-open drawer still accepted touches (long-press menus rode the sheet; taps selected chats) — FIXED 2026-08-04.** Dragging the navigation drawer *partway* open (or touching it during the open/close settle animation) let a chat pill be used straight away: a long-press popped a context menu anchored to the pill's mid-drag position which then translated in lockstep with the drawer — including sliding off-screen with the sheet if the drawer was released closed — and a single tap simply selected that chat. Same family as the multi-finger case above (the drag finger and the touch finger are dispatched independently), but the visible symptom was acting on a surface still in motion. Three contributing behaviours:
  1. **Drawer content is interactive at every offset.** `ModalNavigationDrawer` puts `Modifier.anchoredDraggable` on its root `Box` and translates the sheet with a layout `offset {}`; hit testing uses the *placed* position, so `DrawerChatItem`'s `detectTapGestures` is live at any fraction. Nothing gates the sheet's gestures on the drawer's state, and the scrim only covers the main content, never the sheet. (Fully closed is safe only incidentally — the sheet is translated off-screen, so no touch can land on it.)
  2. **The drag doesn't cancel the long-press.** Children see pointer events before parents in the main pass, and the long-press finger never moves, so `awaitLongPressOrCancellation` expires normally; `anchoredDraggable` is meanwhile advancing on a *different* pointer id, which the item's detector never observes.
  3. **`Popup` tracks its anchor.** `TapContextMenu` positions from `anchorBounds` + the touch offset, and Compose re-invokes the `PopupPositionProvider` whenever the anchor's window bounds change — which is every frame of the drag — so the menu re-solved and followed the pill (clamped at the window edges by `TapMenuPositionProvider`).

  **Fix (revised twice on 2026-08-04):** `ChatScreen` derives `drawerSettled` and passes it to `DrawerContent(interactive = …)`, which applies a single `Modifier.blockPointerInput` at the `ModalDrawerSheet` root: while unsettled it consumes every change on `PointerEventPass.Initial`, so nothing inside the sheet — chat pills, New-chat, Import/Backup, list scrolling — can act on a surface that is still moving, and the parent `anchoredDraggable` cannot start a *new* drag from the sheet either. An in-flight opening drag is unaffected, because hit paths are fixed at `DOWN` and that pointer's path never included the sheet. This replaced a first attempt that plumbed `menuEnabled` into each `DrawerChatItem` (`onLongPress = null` + a retracting `LaunchedEffect`), which guarded long-press only and left single taps live, so a half-open drawer could still select a chat.

  **The gate itself needed a second correction, and the reason is worth recording:** `drawerSettled` was first written as `currentValue == DrawerValue.Open && !isAnimationRunning`, which guards a half-*open* drag but not a half-*close* one. Neither term reacts to a closing drag — `DrawerState.currentValue` delegates to `AnchoredDraggableState.getSettledValue()`, which stays `Open` until the sheet actually settles somewhere else, and `isAnimationRunning` is `dragTarget != null`, which is false while a finger is dragging. The offset is the only exact signal, so the gate is now `currentValue == DrawerValue.Open && abs(currentOffset) < 1f`. From material3 1.4.0 bytecode, `ModalNavigationDrawer`'s measure policy sets `DraggableAnchorsConfig.at(Closed, minValue)` and `at(Open, maxValue)` with `maxValue = 0f` (`fconst_0`), so the fully-open offset is exactly `0f`; the sub-pixel epsilon (rather than `== 0f`) is deliberate insurance, since a settle animation that landed a hair off zero would otherwise leave the drawer permanently inert. `NaN` before anchors are initialised compares false, which is the safe direction.

  **Cost:** `currentOffset` is a per-frame `MutableFloatState`, so unlike the first two attempts the `derivedStateOf` *is* recomputed on every frame of a drag or settle animation — two comparisons, and only while the drawer is actually moving. The reading scope still recomposes only when the boolean flips, so nothing downstream re-runs per frame. Also verified from foundation 1.11.4 bytecode: `Initial`-pass consumption is honoured by everything in the sheet — the tap family (`clickable`, `combinedClickable`, our `detectTapGestures`) all funnel into `processTapGesture`, which calls `awaitFirstDown` with the default `requireUnconsumed = true` (mask `iconst_3` → both defaults; the `$default` bridge sets `iconst_1`), and the drag/scroll path bails on consumed changes in slop detection.

### Dialogs
- [x] **Edit/Revise dialog was unusable for long messages — FIXED 2026-08-11.** Modifying or revising a long message hid its tail behind the keyboard (the dialog never shrank), and tapping into the middle of the text placed the cursor correctly but snapped the view back to the top of the message, forcing a re-scroll. **Two independent causes:**
  1. **The dialog could not shrink.** `AlertDialog` runs in a *floating* dialog window (`DialogProperties.decorFitsSystemWindows = true` → `SOFT_INPUT_ADJUST_UNSPECIFIED`, which the framework resolves to **pan**, not resize, for floating windows), and the `OutlinedTextField` inside it was unbounded, so it grew to the full height of the message. Panning can only shift a window that is already taller than the visible area. `EditDialog` is now a plain `Dialog` with `usePlatformDefaultWidth = false, decorFitsSystemWindows = false` (non-floating, `ADJUST_NOTHING` on S+, insets dispatched to the content), whose root fills the window and applies `safeDrawingPadding()`. The card is therefore bounded by the space above the IME and the field takes `weight(1f, fill = false)` inside it, so a height-bounded field scrolls *internally*. Because the window now spans the screen, Compose's `dismissOnClickOutside` can never fire (`DialogLayout.isInsideContent` sees the full-size child), so a `detectTapGestures` on the root stands in for it, with a no-op detector on the card swallowing taps that land inside.
  2. **Focus scrolled to a stale cursor.** Bounding the field did not stop the jump, because `CoreTextField` (the `value`/`onValueChange` overload) explicitly brings the selection into view when the field gains focus — `bringSelectionEndIntoView(value, …)` from its `textFieldFocusModifier`, using the `TextFieldValue` **captured in the composition that ran before the tap**. `BasicTextField(value: String, …)` keeps that value as `TextFieldValue(text)`, whose selection is `TextRange.Zero`, so focusing scrolled to index 0 — the top. (The tap does set the cursor, but through `onValueChange`, i.e. one recomposition too late; the class of race is acknowledged in the source as b/216790855.) Fixed by moving the field to the `TextFieldState` overload (`rememberTextFieldState`), whose scroll-to-cursor lives in `TextFieldCoreModifier`'s measure pass and therefore reads the *current* selection — and whose tap handler requests focus and places the cursor in the same gesture. This is the same migration §10 → Settings defers for the endpoint fields; the edit dialog is the first place it is exercised.
- [x] **Dialogs inconsistent and clipped in landscape — FIXED 2026-10-07.** `AlertDialog` keeps the platform default window width, so in landscape it came out narrower than the full-window edit dialog, and only its body slot shrinks: the scan dialog's body did not scroll at all, leaving only the port field reachable. Every card dialog now uses `ui/common/AppDialog`: a full-window `Dialog` whose card is up to 560dp wide inside the system bars (as the edit dialog), centred and lifted only as far as the keyboard requires (replacing `DialogIme.kt`'s `liftAboveIme`). The body scrolls under a fixed title and buttons; below 280dp of height the whole card scrolls instead, so a focused field can always be reached. Bodies must not scroll themselves. The current screen is now `rememberSaveable`, so rotating no longer drops Settings back to the chat. Open dialogs still close on rotation (their state is plain `remember`).

### Settings
- [x] **Reset-to-default endpoint (FIXED 2026-07-27):** added a "Reset to default" chip next to the Base URL save action.
- **Endpoint search:** DONE — search/scan button next to the Base URL field opens the scan options dialog, which starts the subnet sweep on confirm (§4.1).
- **Endpoint presets:** DONE (2026-08-08) — a bookmarks button on the Endpoint section header opens a `ModalBottomSheet` that both saves the current Base URL + API key under a name and lists the saved pairs for one-tap recall, with per-row rename/delete. Keys are encrypted at rest with an AES/GCM key held in the Android Keystore (`SecretCipher`); ciphertext carries an `enc1:` prefix, and a Keystore that refuses to serve the key fails the save rather than writing the value in the clear; a stored value that no longer decrypts is reported as unreadable instead of read back as "no key set". `allowBackup` is now `false` and the DataStore file is excluded from device transfer, so the ciphertext never leaves the device that can decrypt it. Empty API keys are savable by design (local endpoints).
- **Default system prompt and saved system prompts:** DONE (2026-12-03) — Settings → Chat shows the "Default system prompt" as the same `SystemPromptCard` a chat's thread opens with (tap to expand, pencil opens the edit dialog, bookmarks opens saved prompts) (DataStore `system-prompt`; blank restores the built-in "You are a helpful assistant."). It only seeds chats created afterwards; existing chats keep their root node's prompt. Saved system prompts (`system-prompt-presets`, plain JSON via `domain/PromptPresets.kt` — no secrets, so no `SecretCipher`) share one sheet, `ui/chat/PromptPresets.kt`, opened from the bookmarks button on the system prompt card, both in Settings and in each chat. Rows apply on tap and offer Edit (name + text in one dialog) and Delete; names are unique ignoring case, as with endpoint presets. Applying copies the text (chats are not linked to a preset): in Settings it sets the default; in a chat it replaces that chat's prompt, asking first (in either place) only when the current prompt is hand-written (not saved and not a default).
- **Cursor cannot be dragged past the visible text in the endpoint fields (open, 2026-08-08).** With a Base URL longer than the field, the cursor handle stops at the field's edge instead of scrolling the content to expose what lies beyond, so reaching an off-screen position means panning the text by hand first. `AutoSaveTextField` uses the legacy `OutlinedTextField(value, onValueChange)` overload, which is backed by `CoreTextField`; handle-drag auto-scroll (and the selection magnifier) landed only in the `TextFieldState`-backed overloads. The fix is a migration — `OutlinedTextField(state = …, lineLimits = SingleLine, onKeyboardAction = …)` for the URL and `OutlinedSecureTextField` for the key, since the new API has no `visualTransformation` and masking moves to `TextObfuscationMode` — which also means reworking the `remember(committed)` re-keying that currently folds external settings changes back into the field. Deferred rather than done blind: the change is untestable on the machine it was written on.

### Chat list
- [x] **Scroll position resets after visiting Settings — FIXED 2026-07-29 (verified on-device).** Scroll down into a long conversation, open Settings, come back — the list jumped back to the top (index 0). **Two independent causes, both had to be fixed:**
  1. `MainActivity`'s `AnimatedContent` swaps on a `Screen` enum and **disposes** `ChatScreen` once the transition ends. `rememberLazyListState` is `rememberSaveable`-backed, but `AnimatedContent` does **not** wrap its content in a `SaveableStateHolder` (verified against `animation-android 1.11.4` bytecode — zero saveable references in `AnimatedContentKt`), so the saved position had nowhere to live. Fixed by adding a `rememberSaveableStateHolder()` in `MaidNativeApp` and wrapping each branch in `SaveableStateProvider(target.name)`. Keyed by `name` rather than the enum itself because the holder's map is written into the activity `Bundle`, whose keys must be Bundle-storable types.
  2. `ChatScreen`'s `LaunchedEffect(state.root)` — which clears the markdown cache and scrolls to item 0 on conversation switch — re-fired on every recomposition of the recreated screen, so it would have discarded the restored position anyway. Now guarded by a `rememberSaveable` `settledRoot` that records the root the effect last acted on, so it fires only on a genuine chat switch. This also stops the markdown parse cache being needlessly dropped every time the user glances at Settings.

  Not addressed: expanded-reasoning toggles still collapse, because `MessageItem` uses `remember(node.id)` rather than `rememberSaveable`. That state is already lost on scroll-out (`LazyColumn` only preserves *saveable* item state), so it is a separate pre-existing nitpick.

### Deferred enhancements (post-parity, not RN parity items)
- **Customizable user / assistant display names — done 2026-08-11.** Role labels were hardcoded (`You` / `Assistant`); they now render `settings.userName` / `settings.assistantName` in the same `titleMedium` label, edited in a **Chat** section under Theme in Settings and stored in DataStore (`user-name` / `assistant-name`, defaults `User` / `Assistant`, a blank entry falling back to the default). Kept per-app rather than per-conversation, and deliberately *not* written into the message tree or sent to the model, so the RN-compatible export/import format is untouched.
- **On-device tool calling — done 2026-09-24 (1.7.0).** The model can call tools mid-reply; each call runs on the device and its result is fed back until the model answers.
  - **Opt-in.** A **Tools** chip beside Sampling opens a dialog of per-tool checkboxes, stored as a string set (`enabled-tools`, empty by default). With nothing enabled no `tools` field is sent, so endpoints without tool support see the exact request they always did.
  - **Tools.** `get_datetime` returns the device's local ISO-8601 time with offset, weekday and IANA zone (the weekday because models derive it unreliably). `roll_dice` takes `count` (1–100), `sides` (2–1000) and `modifier` (±1000) and returns each roll plus the total. Bad arguments come back as `{"error": …}` so the model can retry; numbers are accepted as `20`, `20.0` or `"20"`.
  - **Loop.** `StreamController` accumulates `delta.tool_calls` by index, runs the calls on IO, and streams again. Requests past 8 tool rounds are offered no tools, which forces an answer. Stop cancels a running tool; a call cut short is dropped with its marker.
  - **Storage: one assistant node per reply.** `content` holds the reply text with a `{{tool:N}}` line where each call ran; `metadata.toolCalls` holds the call data (id, name, arguments, result) keyed by `N`, as a JSON-array string so it survives Room, export and import unchanged and compares by value in the diff. A line counts as a marker only on its own line, for a known key, and once; anything else is text. Markers with only blank lines between them are one round. `OpenAiClient.buildBody` splits them back into `assistant{content, tool_calls}` + `tool{tool_call_id}` messages, so the model never sees a real marker. No Room migration.
  - **UI.** The bubble renders text segments as Markdown and each round as collapsible tool rows; while streaming, only the text after the last marker goes through `StreamingMarkdownState`. Long-press keeps the normal menu, and Copy strips markers. **Modify** shows the whole reply, markers included; chips (`N · name`) edit a call's arguments (validated as a JSON object) and result, × removes a call with its marker, and a call whose marker was deleted by hand is dimmed and dropped on save. The chips collapse when the keyboard opens.
  - **Known trade-offs.** Reasoning from every round is merged into one `<think>` block at the top. Exports open in the RN app with the marker lines as literal text. A marker-shaped line that is not a live marker (e.g. typed during Modify) is sent to the model as ordinary text; judged too unlikely to matter.
- **Linked files — done 2026-10-01 (1.8.0).** With the **Files** switch on in the Tools dialog (`file_operations`, one switch for the file tools), the `+` menu's **Link file** (SAF `OPEN_DOCUMENT`) and **New file** (`CREATE_DOCUMENT` as `application/octet-stream`, so the provider keeps the user's extension; default `notes.md`) stage a document as a tinted composer chip; no storage permission is needed. Pickers offer `text/*`, known text `application/*` types and `application/octet-stream` (providers type `.log`/`.ini`/etc. as that); `TextFiles.isText` then accepts a text MIME or an allowlisted extension. A **New file** skips the check, since the user named it. The picker's grant is persisted at pick time (read+write, read-only if the provider refuses write). On send the files go on the user node as `metadata.files` (JSON-array string of `{uri, name}`), the composer lets go of them, and the request appends `[Linked file: name]` to that user turn; Revise carries them to the new branch. The model reaches every file linked along the active thread (deduped by URI): its requests carry `read_file` (by line: `start_line`/`max_lines`, default 500 / max 2000, each line prefixed `N\t`, `end_line` + `total_lines` to continue from, output capped at 50k chars with an over-long single line cut), `search_file` (plain-text, case-insensitive by default; one entry per matching line with its 1-based number and context lines numbered like `read_file`, long lines cut to 400 chars around the match; `total_matches` plus up to `max_results`), `write_file` (replace or `append`) and `edit_file` (`edits`: 1–50 `{old_text, new_text}` applied in order, each an exact unique match against the previous edit's result; any failure saves nothing; a stringified array is accepted), with the names in their descriptions and as a `file` enum. UTF-8 text up to 1 MB only. Tool access is limited to URIs the app holds a persisted grant for, so an imported chat naming another URI (e.g. `file://` into app storage) gets an error. **UI:** a message shows its files as rows in the tool-row style; tap opens the built-in text viewer (read through the grant, 256 KB preview), × unlinks the file from every message of the chat. Chat properties lists the thread's files with the same rows, below the statistics (the message-count rows were dropped). Grants nothing links are released on unlink, message/chat delete and startup.

- **MCP servers — done 2026-10-19 (1.9.0).** Remote Model Context Protocol servers as a second tool source.
  - **Settings.** An **MCP** chip beside Tools (`MCP · n` for enabled servers) opens a server list with a checkbox per server; **Add server** / tapping a row opens an editor (name, URL, optional bearer token). **Connect** lists the tools; Save does not wait for it (since 2026-11-02), so a server that can't be reached yet — offline, or plain HTTP with the switch off — can still be saved. The editor shows, and Save keeps, a tool list only while it was listed for the URL + token as typed: editing either hides it, and a failed listing clears it (as a failed models fetch empties the models list), so a server saved without a listing has no tools and reopens offering **Connect**. Cancel leaves the saved server, list included, as it was; each tool is a row in the Tools-dialog style (Off / Ask / Allow, see Tool approval), tagged from the hints the server states (`openWorldHint: true` → Network, `readOnlyHint: false` or an unqualified `destructiveHint: true` → Write access; absent hints tag nothing). Saving or deleting (confirmed) in the editor is written at once; only the list's enable checkboxes are a draft for its Save. Stored as one JSON-array string (`mcp-servers`): id, name, URL, token (encrypted by `SecretCipher`, ciphertext reused unless changed), enabled, the cached tool list in `tools/list` shape, and `disabledTools` by server-side name, so tools the server adds later start on. A token that can no longer be decrypted keeps the server out of requests until it is re-entered.
  - **Plain HTTP (2026-11-02).** One rule for every endpoint: an `http://` MCP server, loopback included, needs **Allow HTTP endpoints**, as the chat endpoint does (`Endpoints.isCleartext`; the editor's former loopback exemption and its "Unencrypted" hint are gone). With the switch off, the editor's URL field shows "HTTP is off in Settings" and nothing is sent (no auto-listing on blur, **Connect** disabled; `listMcpTools` refuses as well), though the server can still be saved; a saved HTTP server's row reads "HTTP is off" in place of its tool count, and requests leave its tools out. Turning the switch on brings them back without re-listing.
  - **Names.** The model sees `prefix__tool`, the prefix being the server name as a lowercase slug (`[a-z0-9_]`, starts with a letter, ≤ 24 chars, unique across servers; renaming changes it). Tool names outside `[A-Za-z0-9_-]` or past 64 characters are rewritten and suffixed with a CRC32 of the original, so built-ins and other servers can never clash. The call goes to the server under its own name.
  - **Transport (`McpClient`).** Streamable HTTP only (protocol `2025-06-18`): `initialize` + `notifications/initialized` per URL + token, kept for the process; `Mcp-Session-Id` and `MCP-Protocol-Version` sent once known; a 404 inside a session opens a new one and retries once. Responses are read as JSON or as SSE, skipping progress, logs and server requests up to the matching id. `tools/list` follows `nextCursor` (≤ 20 pages). Timeouts 10 s connect / 60 s read / 120 s call; https → http redirects are refused. The legacy HTTP+SSE transport (2024-11-05) and OAuth are not supported.
  - **Results.** Text content is joined; resources give their text; images, audio and links become a bracketed note; `structuredContent` stands in when there is no text; output is cut at 50k characters. `isError` results and JSON-RPC errors reach the model as `{"error": …}`. Schemas lose `$schema` and are forced to an object.
- **Tool approval — done 2026-10-19 (1.9.0).** Every tool is **Off / Ask / Allow**, chosen with a compact segmented control (32dp, labelMedium, M3's 48dp touch-target padding dropped) under each row's summary in the Tools dialog and the MCP server editor. This replaced their checkboxes; a trailing dropdown pill was tried and dropped because it truncated long MCP tool names. "Allow" rather than "Always", which could read as "always ask".
  - **Storage.** Built-ins keep `enabled-tools` (any tool not Off) and add `ask-tools` (the subset that asks); a tool enabled before this stays Allow. The file tools share the `file_operations` setting. MCP servers add `trusted` (every tool not Off runs without asking, including tools the server adds later; Ask is greyed out) and `trustedTools`; their tools otherwise start at Ask.
  - **Flow.** `startStream` passes the names that ask; `StreamController` opens a gate per such call when a round ends and runs the round's calls one at a time in order, each waiting on its gate. A gate stays after it is decided, so a call denied out of turn is still denied when the loop reaches it. Gates waiting are published as `StreamingText.awaiting` (call ids).
  - **UI.** A waiting call's row opens with its arguments (pretty-printed), a **Don't ask again** checkbox and **Deny** / **Allow**; two or more waiting add **Allow all (n)**. Deny returns `{"error": "The user declined this call"}` as the call's result, which is all that records it: the row is otherwise a normal finished call, so expanding it shows the denial and **Modify** can still edit it. **Don't ask again** sets the tool to Allow in Settings (for MCP, adds it to `trustedTools`), stops asking for it for the rest of the reply, and allows its other waiting calls. Stop drops waiting calls with their markers, like running ones.
- **Reply prefill — 2026-11-10 (issue #4).** The `+` menu's **Prefill reply** opens a dialog (warning that endpoints without prefill support may ignore it or reject the request) and stages the text as a quote-iconed composer chip, styled like attachment chips; tap edits, × clears. One-shot, like attachments.
  - **Storage.** On send it goes on the *user* node as `metadata.prefill` (plain string), not on the reply, so **Regenerate** starts the new sibling the same way (as it replays that message's attachments). **Revise** and **Modify** both show it as a chip in the dialog (editable, removable); Revise carries what is left to the new branch, Modify rewrites it in place (affecting later regenerations only). No Room migration; export/import carry it in metadata.
  - **Request.** `StreamController` seeds its reply buffer with the prefill (ahead of the first round's `roundStart`, so a reclassified trace never takes it) and publishes it before the first token. `buildBody` already sent the in-flight reply after the thread; any text after its last tool marker now goes as a trailing `assistant` message. Tool rounds end on their markers, so a prefill is sent once, as the lead text of the first tool-call turn after it.
  - **Endpoints.** Not gated: there is no reliable capability signal. Verified on llama.cpp b12268 (router, Qwen3.8-27B): a trailing assistant turn is continued with no extra flags; streamed deltas carry only the continuation (non-streamed `message.content` echoes the prefix), so the stored reply is prefill + deltas; with `enable_thinking: true` the model skips its trace and continues the prefix. Documented, not tested here: OpenAI answers a fresh turn after it, so the reply reads as prefill + unrelated answer; vLLM does the same unless sent `continue_final_message: true, add_generation_prompt: false` (a possible follow-up, keyed on `owned_by: vllm`); Mistral rejects it without `prefix: true` on the message.
- **Web search — 2026-12-03 (issue #9).** A `web_search` tool (`query`, `max_results` 1–20, default 8) returning `{query, results: [{title, url, snippet}]}`; its description points the model at `fetch_url` to read a result. The motivation: models given only `fetch_url` struggled to build search URLs, and `Html.fromHtml` drops every `href`, so a search page read that way had titles but no links to follow.
  - **No built-in engine.** Nothing is preset, so the app names no search service of its own (F-Droid's NonFreeNet). The user saves engines as a name plus a URL template with `{query}` (filled URL-encoded, spaces as `%20` so it also works in a path), e.g. a SearXNG instance. Stored as `web-search-engines` (plain JSON array of `{id, name, url}`, no secrets) and `web-search-engine` (the active id, falling back to the first engine, so adding the first one or deleting the active one still leaves one set; both written in one edit).
  - **URL suggestions — considered and dropped 2026-12-04.** Completing the URL field from known engines was tried. Checked live against the result reader, only DuckDuckGo (`html.` and `lite.`) and Sogou gave clean results. Bing exposed only breadcrumb links. Google, Startpage, Qwant, Yandex, Yahoo, Ecosia, Mojeek and Marginalia returned nothing usable or a bot wall, and Brave was unreachable from the test machine. A list that short reads as a recommendation, so the field stays free-form.
  - **Disclosure.** The engine list opens with "Queries are sent to the engine specified, and privacy terms of the domain will apply."; the engine editor opens with how to write the URL ("Add a search engine's URL, with {query} in place of the search terms."). Both in the small, muted body style.
  - **UI.** A **Web search** row in the Tools dialog (between Fetch URL and JavaScript, Network tag) with a settings button beside its name, opening the engine list in place of the Tools dialog (whose draft survives). The list follows the MCP server dialog: a radio per engine as a draft for Save, a pencil to edit; adding, editing and (confirmed) deleting are written at once. The editor takes a name (blank uses the host) and the search URL. The row's summary names the active engine, or reads in error colour when the tool is on but has no engine or the engine is plain HTTP with **Allow HTTP endpoints** off. In either case requests leave the tool out, as with MCP servers.
  - **Reading results, engine-agnostic.** The response goes through `FetchUrl`'s client, size cap and type checks (shared as `FetchUrl.get` / `FetchUrl.page`). JSON with a `results` array (SearXNG's `format=json`; `content`/`snippet`/`description` as the snippet) is read as is. HTML yields its links to other sites, in page order. A link back to the engine's own site is navigation, unless one of its query parameters is an absolute http(s) URL, in which case it is a redirect wrapper and that URL is the result (DuckDuckGo's `/l/?uddg=`, Google's `/url?q=`). Consecutive links to one URL make one result; its snippet is the text up to the next link of any kind, minus the title and the printed address, cut to 300 chars. Links carrying a URL in their path (cached or proxied copies) are dropped. "Same site" compares the hosts' last two labels (three under `co.uk`-style suffixes), because the APK ships without OkHttp's public suffix list. An empty result reports the page title, so a captcha or consent page is recognisable. Engines whose result links are opaque redirects (e.g. Bing's base64 `u=`) yield nothing. Checked against a live `html.duckduckgo.com/html/?q={query}` page: clean titles, target URLs and snippets, no ads.
- **Automatic chat titles — 2026-12-08 (issue #12).** Settings → Chat → **Name new chats** (`auto-title`, off by default). When a reply starts in a chat whose root title is still `New Chat` (or blank), a title request goes out first, and the reply waits until the server has answered it with headers (at most 2 s; `StreamController.start`'s `after`). Started together, the reply usually reached llama.cpp first, and with `--parallel 1` the title then waited out the whole reply (measured: title at 6.7 s, after the reply); behind the title's headers it lands at ~0.6 s and the reply's first token at ~1 s. The title request carries the thread the reply answers, with the same endpoint, model, sampling and tools, plus a trailing user turn asking for a 3–6 word title (`ChatTitles.PROMPT`, model-facing so English). Both requests start identically, so a single-slot llama.cpp reads the shared thread once: the title delays the reply's start by only its few tokens and usually lands before the reply does, while a multi-slot or cloud endpoint runs the two side by side. Sending the two together can trip a strict per-minute or concurrency limit. If that first attempt fails, a second is made once the reply finishes (not on an error or Stop), with the reply in the thread. The title is written past the busy guard, since only the root's metadata changes and the reply commits only its own node. Thinking is turned off (`enable_thinking: false` where supported), the reply's trace is ignored, and tool calls are ignored rather than run. The first non-blank line is cleaned (markdown, a `Title:` label, quotes, trailing punctuation) and capped at 60 code points. An attempt fails on a reply over 1,000 characters, an error or 120 s without an answer; when both fail the title is left alone and the next message tries again. A new reply starting cancels a title request still running, so the server is never kept busy with a stale one. The title is written only if the chat is still untitled, so a rename made meanwhile wins; clearing a name in the rename dialog makes the chat untitled again. Only the existing `title` key is written, so the export format is unchanged. A local first-message title (as in PR #2) was considered and not used: it costs nothing but turns a first message of "Hi" into the title "Hi".
- **PDF attachments — benched 2026-12-03 (not started).** Held back because parsing a PDF was assumed to need a large library. That is only true of text extraction; the other two routes add nothing to the APK.
  - **Pages as images (0 KB, recommended).** The framework `android.graphics.pdf.PdfRenderer` (API 21+, so all of `minSdk = 28`) draws each page to a bitmap, which goes out through the existing `IMAGE` path in `OpenAiClient.partFor` as `image_url` parts. Keeps tables, figures and scans. Needs a vision model, uses many tokens per page, so it needs a page cap or a page-range choice. Work: a new `Attachment.Kind`, a picker for `application/pdf`, and drawing the pages at pick or send time.
  - **Raw PDF (0 KB, some endpoints only).** OpenAI-style `{"type":"file","file":{"filename":…,"file_data":"data:application/pdf;base64,…"}}`, streamed like the existing `Part.Encoded` parts. OpenAI and OpenRouter accept it; llama.cpp's server is not known to (its web UI extracts PDF text in the browser), so it would need a per-endpoint setting or the image route as a fallback. Unverified here.
  - **Text extraction (the costly route).** The framework only has it from API 35 (`PdfRenderer.Page.getTextContents()`), so it would work only on Android 15+ unless a library is added. PdfBox-Android adds a few MB even after R8 (font and encoding resources); MuPDF and PDFium are native, several MB per ABI, and MuPDF is AGPL. Worth it only if text-only models need PDFs, and then the API 35+ framework route is the cheap version.

### Dependencies / tech debt
Newest first.

- [x] **Dependency refresh — 2026-12-14.** Gradle `9.9.3` → `9.9.4`, Kotlin `2.4.21` → `2.5.0`, KSP `2.3.14` → `2.3.15`, Compose BOM `2026.11.01` → `2026.12.00` (Compose UI `1.13.1`), org.json (tests) `20260814` → `20261213`. No source changes; tests, lint and the release (R8) build are clean. Coil stays on `3.6.3` (`3.7.0` exists) because markdown-renderer-coil3 `0.46.0` still resolves `3.6.3`; AGP `9.5.3` is still the latest stable. Everything else was already on the latest stable release.
- [x] **Dependency refresh — 2026-12-01.** Gradle `9.9.0` → `9.9.3`, AGP `9.5.1` → `9.5.3`, Compose BOM `2026.09.00` → `2026.11.01` (Compose UI `1.13`, Material3 `1.5.0`), Lifecycle `2.11.0` → `2.11.1`. Everything else was already on the latest stable release.
  - **compileSdk 37.2.** Compose UI `1.13` requires compileSdk 37.1 or later, so the build compiles against platform `android-37.2` via the minor-API-level DSL. targetSdk stays 36.
  - **Slider.** Material3 `1.5.0` dropped the value-based `Slider` overload with `thumb`/`track` slots; `SlimSlider` now drives a `SliderState` (rebuilt when `steps`/`valueRange` change, synced to the caller's value in a `SideEffect`). Checked on-device.
  - Debug, release (R8) and unit tests build clean. AGP 9.5.3 still bundles R8 `9.5.29`, which the `emitAbort` keep rule covers.
- [x] **Dependency refresh — 2026-11-16.** AGP `9.5.0` → `9.5.1` again (undoing the 2026-11-10 rollback), KSP `2.3.12` → `2.3.14`. No source changes; debug, release (R8) and unit tests build clean. AGP 9.5.1 still bundles R8 `9.5.29`, which the `emitAbort` keep rule covers; run the repeated R8 check below before the next release.
- [x] **R8 nondeterminism pinned — 2026-11-10.** R8 (`9.5.28` and `9.5.29`) sometimes narrows kotlinx-coroutines' `emitAbort` (and its `access$` accessor) parameter from `Continuation` to `ContinuationImpl`, run to run on identical inputs (about 1 in 8 locally, also with one CPU), so F-Droid's rebuild of 1.10.4 and 1.11.0 differed from the release APK. AGP was first rolled back to 9.5.0 (1.10.5); a keep rule in `proguard-rules.pro` then pinned both signatures (1.11.1). To check a release, re-run `:app:minifyReleaseWithR8 --rerun` several times and compare `classes.dex`.
- [x] **Toolchain bump — 2026-11-10.** Gradle `9.8.2` → `9.9.0`, AGP `9.5.0` → `9.5.1`. No source changes; debug, release (R8) and unit tests build clean. Gradle 9.9 reports a plugin-side `Configuration.setVisible` deprecation (removal in Gradle 11); the build scripts do not call it.
- [x] **APK trim and HTTP client consolidation — 2026-11-02.** Unsigned release APK `2,024,592` → `1,954,526` bytes (−70 KB, −3.5%), from packaging alone:
  - Nine of the ten byte-identical Apache-2.0 `META-INF/androidx/**/LICENSE.txt` copies are excluded (−32 KB); `annotation`'s copy stays as the notice, and protobuf's BSD notice stays as it differs.
  - `libdatastore_shared_counter.so` is excluded: only DataStore's multi-process coordinator loads it, and R8 strips that path (`SharedCounter`/`NativeSharedCounter` are absent from the dex).
  - Native libs are compressed (`jniLibs.useLegacyPackaging`, so `extractNativeLibs=true`), for the same download-size reason as dex. The remaining `libandroidx.graphics.path.so` is live (pre-API 34 path iteration). Stored libs are also 16 KB page-aligned, so compressing them removes padding too.
  - Room's `MultiInstanceInvalidationService` is removed from the manifest; the database never enables multi-instance invalidation.
  - `OpenAiClient`, `McpClient`, `FetchUrl` and `EndpointScanner` now derive from one `Http.client` via `newBuilder()`, sharing a connection pool and dispatcher instead of building four (the scanner keeps its own 64-slot dispatcher). Tool calls run between stream rounds, so the shared per-host limit of 5 async calls is never contended.
  - Assessed, not changed: `-repackageclasses` (R8 already flattens all obfuscated classes into the root package); inlining the ~22 Material icons into `AppIcons` (R8 already keeps only those, ~17 KB of path data either way); replacing DataStore Preferences' shaded protobuf-lite (72 KB raw dex, ~35–40 KB in the APK) with a hand-written `preferences_pb` codec, declined so the settings file holding encrypted keys keeps the library's parser.
- [x] **AGP bump — 2026-11-02.** AGP `9.4.1` → `9.5.0` (now stable on Google Maven). Nothing else changed. No source changes; debug, release (R8) and unit tests build clean.
- [x] **Dependency refresh — 2026-10-27.** Gradle `9.8.1` → `9.8.2`, DataStore `1.2.1` → `1.3.0`, OkHttp `5.5.0` → `5.5.1`. No source changes. AGP stays on `9.4.1`: `9.5.0` is not on Google Maven yet (latest is `9.5.0-rc02`). Everything else was already on the latest stable release.
- [x] **Dependency refresh — 2026-10-17.** Gradle `9.8.0` → `9.8.1`, Kotlin `2.4.20` → `2.4.21`, markdown-renderer `0.45.0` → `0.46.0`, Coil `3.6.0` → `3.6.3` (now what markdown-renderer-coil3 `0.46.0` resolves). Everything else was already on the latest stable release.
- [x] **Dependency refresh — 2026-10-05.** Gradle `9.7.1` → `9.8.0`, Compose BOM `2026.08.00` → `2026.09.00`, `core-ktx` `1.19.0` → `1.19.1`, Room `2.8.4` → `2.8.5`, org.json (tests) `20250517` → `20260814`. No source changes. Coil stays on `3.6.0` (`3.6.3` exists) because markdown-renderer-coil3 `0.45.0` still resolves `3.6.0`, and bumping `coil-network-okhttp` alone would mix Coil module versions. Everything else was already on the latest stable release.
- [x] **AGP bump — 2026-09-22.** AGP `9.4.0` → `9.4.1`. No source changes.
- [x] **Dependency refresh — 2026-09-12.** AGP `9.3.2` → `9.4.0`, Kotlin `2.4.10` → `2.4.20`, KSP `2.3.11` → `2.3.12`, markdown-renderer `0.44.0` → `0.45.0`. No source changes.
- [x] **Dependency refresh to current stable — 1.4.3 (2026-08-25).** Everything moved to its latest *stable* release: Gradle `9.5.0` → `9.7.1`, AGP `9.3.1` → `9.3.2`, KSP `2.3.10` → `2.3.11`, Compose BOM `2026.06.01` → `2026.08.00`, coroutines `1.9.0` → `1.11.0`, DataStore `1.1.1` → `1.2.1`, OkHttp `4.12.0` → `5.5.0`, markdown-renderer `0.43.0` → `0.44.0`. Kotlin `2.4.10`, Room `2.8.4`, `core-ktx 1.19.0`, `lifecycle 2.11.0`, `activity-compose 1.13.0` were already current. Nothing prerelease was taken, which is why AGP stays on `9.3.x` (`9.4.0-rc01`/`9.5.0-alpha` exist), material3 on `1.4.0` (`1.5.0` is alpha-only) and DataStore on `1.2.x` (`1.3.0` is alpha-only).
  - **OkHttp 5 was the only source-visible break**, and a small one: `Response.body` is now non-nullable, so the two `response.body?.string().orEmpty()` reads in `OpenAiClient` (`listModels` and the `/props` modality probe) become `response.body.string()`. The `EventSourceListener` signature, the `okhttp-sse` coordinates, and `EndpointScanner`'s `Dispatcher`/`Callback` use are unchanged, and R8 produced no new missing-class warnings.
  - The renderer bump needed **no** source changes — `parseMarkdown()`, `StreamingMarkdownState` and `markdownAnnotatorConfig` are unchanged across `0.43.0` → `0.44.0` — and streaming render was re-checked by hand on-device before release. The three upstream quality issues noted at the end of §11.2 are still present in `0.44.0`.
  - Cost: signed release APK `1,981,989` → `2,067,616` bytes (+85 KB), almost all of it OkHttp 5. Unit suite green (32/32).
- [x] **Deprecation warnings in `MessageItem` cleared 2026-08-11.** `LocalClipboardManager` → `LocalClipboard` (the copy action now writes a `ClipEntry(ClipData.newPlainText(…))` from a `rememberCoroutineScope`, since the new API is suspending), and the branch arrows moved to `Icons.AutoMirrored.Filled.KeyboardArrowLeft/Right`.
- [x] **[TECH DEBT — SECURITY] `multiplatform-markdown-renderer` upgraded to the latest release — RESOLVED 2026-07-29 (`0.33.0` → `0.43.0`).** The pin existed because `0.33.0` was the newest version binary-compatible with Kotlin `2.1.0` / Compose BOM `2024.12.01`; releases past it are built with newer Kotlin, and **Kotlin metadata is a hard blocker** (a `2.1.0` compiler cannot read it without `-Xskip-metadata-version-check`, which we will not use). Clearing it required the coordinated bump recorded in §3: Gradle `9.5.0`, AGP `9.3.1` (incl. the built-in-Kotlin migration), Kotlin `2.4.10`, KSP `2.3.10`, Compose BOM `2026.06.01`, Room `2.8.4`, compileSdk `37`. Both payoffs were taken on arrival — `parseMarkdown()` and `StreamingMarkdownState`, see §11.2. The historical analysis of the version floor is preserved in §11.1.
  - Note: the previously recorded floor of Kotlin `2.2.x` was wrong, and the corrected estimate of `2.3.x` was also low. `0.43.0` ships `kotlin-stdlib 2.4.0`.

## 11. Battery usage audit (2026-07-27)

Quick static audit of energy-relevant code paths. No continuous background work exists — the app has no polling loops or timers, and no location/sensor usage. Its only service is the reply-scoped `GenerationService` (see below; added 2026-12-07, with `FOREGROUND_SERVICE`/`FOREGROUND_SERVICE_DATA_SYNC` next to `INTERNET`). Work is entirely user- or stream-driven. Findings and their dispositions (after review 2026-07-27) below.

### Worth exploring

- [x] **Model-fetch retry loop — FIXED 2026-07-28.** `ChatViewModel`'s settings collector auto-fetched models whenever `models.isEmpty() || changedEndpoint`. A **failed** fetch leaves `models` empty, so the condition stayed true and re-fired `refreshModels()` on every subsequent settings emission — repeatedly re-connecting to an unreachable endpoint in the background. Resolved with a one-shot `autoFetchedModels` flag: the app now fetches models exactly once per launch (plus once per endpoint change) and **never auto-retries after a failure**. The user re-triggers a fetch manually via the Settings refresh/scan buttons.

- [x] **Whole-map copy per token — FIXED 2026-07-27 (was the one genuine inefficiency).** Previously `MessageTree.updateContent` deep-copied the full `Mappings` (`LinkedHashMap` via `copyOf`) and emitted a fresh `ChatUiState` on **every** token → O(N) allocation churn per delta for large conversations. Resolved by **decoupling the streaming buffer from the tree** (option 2 below): `ChatUiState` now carries a lightweight `streamingId`/`streamingText` pair, `appendToResponse` only appends to that string per token, and the `conversation` getter overlays it onto the streaming node for real-time display. The tree map is left untouched during streaming and rewritten **exactly once** in `finishStreaming` (via `MessageTree.setContent`), followed by the single existing persist. (Disk writes were already once-at-end — `appendToResponse` never persisted — so only the in-memory copy needed fixing.) Real-time streaming output is preserved; only the latest message re-parses markdown since its `key`-ed list item is the only one whose content changes.
  - Alternatives considered: (1) **persistent map** (`kotlinx.collections.immutable`, order-preserving `PersistentMap`) — O(log N) `put` with structural sharing, near drop-in for `copyOf`, but still touches the tree per token; (3) **coalesce/throttle tokens** — fewer emissions but still O(N) per batch. Option 2 was chosen because it removes per-token tree churn entirely while matching the requirement that copying happen only once after the stream completes or is stopped.

- [x] **Markdown re-parse on scroll — FIXED 2026-07-28, re-audited and reworked 2026-07-29.** `MarkdownText` (`ui/markdown/Markdown.kt`) re-parsed the **entire** message (AST build + reference-link lookup) on every recomposition. Because `LazyColumn` disposes off-screen items, scrolling a long chat re-parsed each bubble every time it re-entered the viewport. Resolved with a module-level access-ordered LRU (`MarkdownParseCache`) keyed by content string → parsed `State.Success`, rendered via the m3 `Markdown(state = …)` overload. Styling (typography/padding/annotator) is still applied fresh at render, so appearance is unchanged; parsing is delegated to the library so reference-link resolution is preserved. The cache is a process-lifetime object, so it is cleared on conversation switch (`clearMarkdownParseCache()` from `ChatScreen`'s `LaunchedEffect(state.root)`) to release the previous chat's retained ASTs. **Measured audit in §11.1** reclassified this as a scroll-smoothness fix rather than a battery fix and flagged the entry-count bound; **§11.2** records the resulting rework (character-budget eviction, single-`remember` parse via `parseMarkdown()`, and a separate incremental path for the streaming bubble).

- [x] **`getChildren` O(nodes²)/frame on scroll — FIXED 2026-07-28.** `ChatScreen`'s `items` lambda called `MessageTree.getChildren` (an O(nodes) `mappings.values.filter`) per node to find siblings for branch arrows → O(nodes²) per recomposition in long chats. Replaced with a single `remember(state.mappings) { mappings.values.groupBy { it.parent } }` grouping. `state.mappings` is a new instance only on structural edits (edit/delete/regenerate) and reference-equal during streaming, so the grouping is correctly invalidated on tree changes and skipped (O(1)) during streaming.


### Accepted / intentional (no action)

- **No read/idle timeout on the streaming socket.** `OpenAiClient`'s **streaming** client sets `readTimeout(0)` **intentionally** so a slow model isn't cut off. A stalled/half-open connection can keep the socket (and radio) awake until the user taps Stop; accepted as a deliberate trade-off for reliable long generations. *(FIXED 2026-07-28: this now applies only to the streaming client. The non-streaming models GET previously shared the same `readTimeout(0)` client and could hang forever on a half-open connection; it now uses a separate client with finite `readTimeout(5s)` + `callTimeout(5s)`. Connect timeout also cut 30s→5s.)*
- **Streaming continues while backgrounded.** The stream runs in `viewModelScope`, not tied to UI visibility, so generation keeps running off-screen. **Intentional** — a reply should not be lost because the user briefly leaves the app. *(2026-12-07, #13: Android 15+ destroys the sockets of a process that leaves a valid lifecycle, so a backgrounded reply died with "Software caused connection abort". `GenerationService`, a `dataSync` foreground service, now runs from send until `finishStreaming`/Stop/`onCleared`, and is stopped while a reply waits for tool approval, since no socket is open then. Always on, no setting. It does no work itself and holds no wake lock, so it only keeps alive work already under way; `POST_NOTIFICATIONS` is never requested, which hides its notification without stopping it.)*
- **Subnet scan burst.** `EndpointScanner.scanForEndpoint` fires up to `CONCURRENCY = 64` concurrent probes across a /24 (≈254 hosts) and, on miss, an extended /21 (up to ~2046 hosts) at a 400 ms timeout — a short, intense radio + CPU spike. **Intentional and bounded:** triggered only by explicit user action (never periodically in the background), batched, and cancels remaining probes once a match is found.
- **Scrollbar `computeMetrics` O(N)/frame — assessed, not changed (2026-07-28).** `DraggableScrollbar.computeMetrics` sums cached item sizes across all items (and the pre-thumb prefix) each frame while scrolling. This is cheap float/`HashMap` arithmetic (no parsing/allocation) and only runs during active scroll; even at extreme message counts the cost is sub-percent of a core. A true O(1) fix needs prefix-sum caching that stays consistent as sizes populate — disproportionate complexity/regression-risk for the carefully-tuned thumb geometry, so deferred until profiling shows it matters.

### Positives (no action needed)

- No wake locks, alarms, or `keepScreenOn`; the one foreground service lives only as long as a streaming reply.
- No background polling, timers, or `while(true)` loops; all coroutines are event- or stream-scoped.
- Persistence is cheap: writes are coalesced through a `CONFLATED` channel with a single consumer, and `MessageRepository` writes only the diff (skipping the DB entirely when nothing changed).
- Scanner and streaming clients cancel their in-flight work correctly (`cancelChildren`, `EventSource.cancel`, `awaitClose`).
- The scrollbar fade uses a single idle `delay` gated on scroll events, not a running animation loop.

## 11.1 Markdown parse-cost audit (2026-07-29)

Follow-up audit of the `MarkdownParseCache` change from §11, this time **measured** rather than reasoned about. Method: a throwaway JUnit harness against `org.jetbrains:markdown:0.7.3` (the parser the renderer delegates to), run on the desktop JVM. Numbers are therefore JIT-warm x86-64; on-device ART/ARM is roughly **3–6× slower**. Content samples are synthetic assistant replies (headings, prose, bullets, fenced code, blockquotes).

### Confirmed: the library really does re-parse per recomposition

`rememberMarkdownState(content, immediate = true)` re-parses on **every composition and recomposition**, for two independent reasons:

1. `state.parseBlocking()` is called unconditionally in the composable body — there is no `remember`/`LaunchedEffect` guard around it.
2. `remember(input)` can never hit either: `Input` is a `data class`, but its `flavour` / `parser` / `referenceLinkHandler` defaults are freshly allocated on each call and none of those types override `equals`.

So the original premise was correct. The *mechanism* differs from what §11 recorded, though: it is not primarily that `LazyColumn` disposes off-screen items — that only sets the **frequency**, because `MarkdownText` is otherwise skippable (`String`/`Modifier`/`Boolean` params are all stable).

### Measured: parse cost

| content | AST nodes | parse (desktop) | est. on-device |
|---|---|---|---|
| 406 ch | 88 | 0.15 ms | ~0.5–0.9 ms |
| 1,194 ch | 248 | 0.22 ms | ~0.7–1.3 ms |
| 3,164 ch | 648 | 0.59 ms | ~1.8–3.5 ms |
| 7,952 ch | 1,608 | 0.67 ms | ~2.0–4.0 ms |

### Reclassification: this is a jank fix, not a battery fix

Scroll re-entry only happens **with the display on and a finger on the screen**, where display + GPU draw ~two orders of magnitude more power than a few ms of parsing. The cache does **not** meaningfully move idle or reading battery.

It is still a worthwhile change, just under a different heading: 2–4 ms of avoided main-thread work is a real slice of an 8.3 ms frame budget at 120 Hz. **Treat `MarkdownParseCache` as a scroll-smoothness optimisation.**

### Concern: `MAX_ENTRIES = 480` is bounded on the wrong axis

Retained heap scales linearly with content — measured at **≈9.5 bytes of AST per content character**, consistent across all four sample sizes.

| avg message size | 480 entries retain |
|---|---|
| 406 ch | 2.0 MB |
| 1,194 ch | 5.4 MB |
| 3,164 ch | **13.9 MB** |
| 7,952 ch | **34.2 MB** |

Because `clearMarkdownParseCache()` fires on every conversation switch, the working set is only the *current* chat (typically 10–60 messages). So the 480 cap is **inert in the common case and only binds in exactly the pathological case where it permits 14–34 MB** — no protection where it is needed, no benefit where it is not. Retaining tens of MB shrinks ART's GC headroom (more frequent concurrent GCs, which *is* real battery) and raises the odds of an LMK kill while backgrounded, whose cold restart costs more than every parse the cache will ever save.

**Recommendation:** re-bound by summed content characters rather than entry count — ~512 KB of content ≈ 5 MB retained, using the measured 9.5 B/char. *(Adopted 2026-07-29 — see §11.2.)*

### Minor findings

- On a cache **miss**, `remember(markdown) { cache.get() }` pins `null` for that composable's lifetime, so the item keeps the re-parsing path even after `LaunchedEffect` populates the cache. The benefit only lands on the next dispose/re-enter cycle.
- The miss path adds a `collectAsState()` subscription per uncached bubble that the hit path does not need.
- `@Synchronized` on the cache is unnecessary (composition and `LaunchedEffect` both run on the main thread), but harmless.
- Content-string keying is sound: `String.hashCode` is memoized, and keys are usually the same instance held in `mappings`, so `equals` short-circuits on reference.

### Accepted / intentional: the quadratic streaming re-parse

`streamingText` grows per chunk, so the streaming bubble gets a new content `String` per token → recomposition → unguarded `parseBlocking()` over the **whole reply so far**. Cumulative cost for a single response (desktop; multiply by 3–6 for device):

| final reply | tokens | cumulative parse | AST nodes allocated |
|---|---|---|---|
| 406 ch | 101 | 9.2 ms | 4,923 |
| 1,194 ch | 298 | 19.6 ms | 38,387 |
| 3,164 ch | 790 | **96.6 ms** | **259,628** |
| 7,952 ch | 1,987 | **449.8 ms** | **1.61 M** |

Cleanly quadratic (2.5× content → 4.7× cost). `MessageItem` passed `cache = !(busy && isLatest)`, so this path was deliberately excluded from the cache.

**Disposition at time of audit: known and accepted.** The cache was scoped on purpose to idle/reading use — the concern was a user scrolling back through a long conversation, not generation. Streaming is bounded (it ends when the reply ends), screen-on, and already the moment the user expects the device to be working. It was nevertheless the largest remaining CPU/allocation item in the UI, and it retracts the §1.2 claim that this RN defect does not exist natively. Levers, cheapest first:

1. **Coalesce/sample token updates** (`Flow.sample(~40–60 ms)` on the render path only, leaving `streamingText` accumulation untouched). No dependency change; caps re-parses at ~20/s instead of ~30–60/s.
2. **`StreamingMarkdownState`** — see below. The actual fix.

**Superseded 2026-07-29:** lever 2 was implemented (§11.2), which removes the quadratic term outright rather than reducing its constant. Lever 1 was not needed.

### Investigated: `StreamingMarkdownState` (renderer `v0.42.0`, PR #575)

Checked 2026-07-29 at the user's suggestion. **What it is:** an append-only incremental parser built on `org.intellij.markdown.parser.StreamingMarkdownFile` / `EmptyStreamingMarkdownFile`, new in `org.jetbrains:markdown` **0.7.5** (the renderer bumped 0.7.3 → 0.7.5 in that PR specifically to get it). It keeps a `StringBuilder` of accumulated content and exposes a `Snapshot(stableAst, unstableAstTail)`; `append(chunk)` re-parses only the trailing unfinished block, making a full response **O(n) instead of O(n²)**. Stable node identity is preserved across appends (the library's own tests assert `assertSame` on a completed paragraph), so Compose can skip re-rendering already-finalised blocks — a second win on top of the parsing one. API surface: `rememberStreamingMarkdownState()`, `Flow<String>.collectAsStreamingMarkdownState()`, and an m3 `Markdown(streamingMarkdownState = …)` overload. The same PR **deprecates** `Flow<String>.asMarkdownState()` with precisely our diagnosis: *"reparses every emitted String and is not suitable for streaming content."*

**Verdict: right tool, different problem.** It targets the streaming path (§ above), **not** the idle/scrolling path that motivated `MarkdownParseCache`:

- `rememberStreamingMarkdownState` is a `remember`, so scrolling a finished message out of the `LazyColumn` and back still destroys and rebuilds it. It has no cross-disposal persistence.
- It cannot be seeded with existing content — `append(chunk)` is the only mutator. Calling `append(wholeMessage)` once degenerates to an ordinary full parse.
- Its `Snapshot` holds `List<ASTNode>` for the finished message, i.e. the same retained footprint as the current cache. No memory advantage either.

**Also required on our side:** our streaming text lives in `ChatViewModel` as an accumulated `streamingText: String` in `ChatUiState`, not as a `Flow<String>` of deltas at the UI layer. Using `collectAsStreamingMarkdownState` means exposing the chunk flow to the composable and handling branch switching, regeneration and process death against an append-only object. That is an architectural change, not a drop-in. *(Resolved 2026-07-29: the chunk flow was avoided entirely by deriving deltas from the accumulated text — §11.2, decision 2.)*

**Blocked on the same toolchain bump as everything else** (Kotlin `2.3.x` metadata — see §10 Dependencies / tech debt). Until then, lever 1 (sampling) is the only option, and it is deliberately not taken. *(Unblocked and adopted 2026-07-29; the real Kotlin floor turned out to be 2.4 — see §11.2.)*

**Caveats if/when we do adopt it (feature is young — merged and released June):** the default `StreamingMarkdownSuccess` renders into a plain `Column` iterating all `stableAst` nodes with no `key(…)`, so slot reuse across tail changes is unguarded; the `LazyMarkdownSuccess` variant keys on `startOffset` alone (collision risk); and `MarkdownElementInternal` keys its `remember` on the **mutable** `StringBuilder` by reference, so the remembered model can go stale. All three were raised in automated review on the PR and left as-is.

## 11.2 Markdown rework (2026-07-29)

Implementation of the §11.1 recommendations, unblocked by the toolchain bump recorded in §3. Two separate problems, now on two separate code paths.

### Settled messages: `MarkdownText`

The parse now happens inside a **single `remember(markdown)`**, using `0.43.0`'s synchronous top-level `parseMarkdown()`:

```kotlin
val state = remember(markdown) {
    MarkdownParseCache.get(markdown)
        ?: parseMarkdown(markdown).also {
            if (it is State.Success) MarkdownParseCache.put(markdown, it)
        }
}
```

This replaces the `rememberMarkdownState(immediate = true)` + `collectAsState()` + `LaunchedEffect` arrangement and resolves all three "minor findings" from §11.1 at once: there is no longer a miss branch that pins `null` for the composable's lifetime, no extra `collectAsState()` subscription on uncached bubbles, and the hit and miss paths are the same expression.

The `cache: Boolean` parameter is gone. It existed solely to keep the streaming bubble out of the cache; the streaming bubble no longer routes through `MarkdownText` at all.

### Cache bound: characters, not entries

`MAX_ENTRIES = 480` → `MAX_CHARS = 512 * 1024`, with eviction driven by a running sum of key lengths. At the measured ~9.5 B of AST per content character that is ~5 MB retained, and it holds regardless of message size — which was the whole problem with the entry count.

Eviction is an explicit loop in `put` rather than `removeEldestEntry`, because the latter evicts at most one entry per insertion and cannot recover when a single large message pushes the total well past the budget. The loop stops at `size > 1`, so the entry just inserted is never evicted even if it alone exceeds the budget — it is the one being rendered.

### Streaming replies: `StreamingMarkdownText`

The actively streaming bubble now renders from an append-only `StreamingMarkdownState`, so each token re-parses only the trailing unfinished block: **O(n) per response instead of O(n²)**, eliminating the 450 ms / 1.6 M-node worst case in §11.1. Stable nodes keep their identity across appends, so Compose also skips re-rendering finalised blocks.

Two integration decisions worth recording, both addressing §11.1's objections:

1. **The state is hoisted above the `LazyColumn`**, in `ChatScreen`, keyed by `state.streamingId`. §11.1 correctly noted that `rememberStreamingMarkdownState` dies with its composable and the parser cannot be re-seeded, which would be fatal if it lived inside the list item — `LazyColumn` disposes items that scroll out of view. Hoisting sidesteps that entirely; keying on `streamingId` discards the state on a new stream, branch switch, or regeneration.

2. **Deltas are derived from the accumulated text, not from a chunk flow.** `ChatUiState.streamingText` remains the single source of truth; `rememberChatStreamingMarkdownState` tracks how much it has already appended and feeds the parser `text.substring(appended)` from inside a `snapshotFlow { … }.collect { … }`. This avoids exposing a `SharedFlow` of chunks to the UI (which would drop tokens emitted before collection starts) and makes conflation *safe by construction*: `snapshotFlow` conflates, so a burst of tokens arriving faster than the parser simply collapses into one larger delta. Correctness does not depend on observing every intermediate value — which is exactly why the §11.1 lever-1 throttle became unnecessary.

When a stream completes, `streamingId` clears and the bubble falls back to `MarkdownText`, which parses the finished reply once and populates the LRU. That single full parse is the cost of the handoff and is what makes the message a cache hit for all subsequent scrolling.

### Known caveats carried forward

The three upstream quality issues listed at the end of §11.1 are still present in `0.43.0` and we are now exposed to them. None is a correctness problem for our usage as far as we can tell — the keyless `Column` and the by-reference `StringBuilder` `remember` key both behave because stable nodes have fixed offsets and the unstable tail is rebuilt on each append — but they are the first place to look if streaming rendering ever misbehaves.

### Verification

`:app:assembleDebug`, `:app:assembleRelease` (R8 + resource shrinking) and `:app:testDebugUnitTest` all pass on the new toolchain. Remaining compile warnings are pre-existing deprecations unrelated to this work (`LocalClipboardManager`, non-auto-mirrored `KeyboardArrowLeft`/`Right`).

Signed release APK (arm64-v8a) grew ≈1.3 MB → **≈2.0 MB**, attributable to the Compose 1.7.6 → 1.10.x and renderer 0.33.0 → 0.43.0 jumps. Accepted: still an order of magnitude under the ~20 MB React Native build and well inside the ~5–8 MB target in §1.

**Verified on-device 2026-07-29** on two handsets, **Android 11 (API 30)** and **Android 16**, spanning the pre- and post-`StreamingMarkdownState` platform range that matters to us — API 30 also exercises the non-platform-splash path noted in §4.5. No streaming-render regressions observed, so the upstream caveats above have not bitten in practice.

## 11.3 Efficiency, battery and APK audit (2026-12-01)

Static review of everything since the 2026-11-02 trim (tinted surfaces, avatar sizing, reply prefill, model-list sizing, MCP), plus a dex breakdown of the release APK with `apkanalyzer dex packages --proguard-mappings`. Signed release APK **2,012,550** bytes, `classes.dex` 96% of it (3.1 MB raw: Compose 1.66 MB, app 299 KB).

### Fixed

- [x] **Model search polled every frame.** `ModelSearchField` ran a `withFrameNanos` loop for as long as the search field had focus, so the app drew a frame at the full display refresh rate even with nothing moving. It now re-reads the visible frame only when the keyboard's `WindowInsets.ime` changes, watching both the activity's and the popup's insets because which window hears about the keyboard depends on the Android version. **Needs an on-device check** (no device was attached): with the keyboard opening and closing, the menu must still re-fit above it.
- [x] **Model names measured at launch.** `ModelSelector` measured every model name on the main thread as soon as the models arrived, menu open or not (noticeable with OpenRouter-sized lists). Measurement now waits for the first open; the menu already snapped to its full width on opening, so nothing visible changes.
- [x] **App baseline profile.** Only the libraries' profiles were bundled, so the app's own code (chat path included) ran interpreted or JIT-compiled at first. `app/src/main/baseline-prof.txt` now covers the whole app package with two wildcard rules, which AGP rewrites through R8's mapping: app entries in the binary profile went from 47 to 901, and all 377 app classes in the dex are covered. `classes.dex` is byte-identical with or without it, the APK grows by 400 bytes, and three R8 reruns produced the same `baseline.prof`, so F-Droid's reproducible build is unaffected.

Net unsigned APK: `2,002,774` → `2,002,686` bytes. `testDebugUnitTest`, `lintDebug` and `assembleRelease` pass.

### Assessed, not changed

- **Coil (~123 KB raw dex, ~60 KB in the APK).** Used only as the markdown image transformer. It runs through Coil's unconfigured singleton loader, so it brings its own OkHttp client and disk cache and skips `Http.client`'s pool, the https→http redirect block and the "Allow HTTP" rule. `androidx.exifinterface` (23 KB) is pulled in only by Coil; the app uses the framework class. A small in-house `ImageTransformer` on `Http.client` would remove both. Deferred.
- **`EmojiCompatInitializer`.** Runs at each launch through `androidx.startup` and costs 11 KB of dex; removing it would show newer emoji as missing-glyph boxes on older Android versions. Kept.
- **Minor.** The audio preview's `MediaPlayer.prepare()` runs on the main thread (local file), and MCP tool schemas are re-parsed from JSON every tool round. Both are cheap.
- **Checked and fine.** Streaming publishes only when tokens arrive; presets and MCP servers decode only on a real edit; sampling writes once on confirm; the avatar slider writes once per step; avatars and thumbnails are decoded once and cached; the audio position poll stops on pause and `ON_STOP`. `_COROUTINE._BOUNDARY` (19 KB) is only where R8 merged static helpers.
