# Runtime verification (실기기)

Environment: `SM_S926N` (`R3CX90JCHBX`), Android 17, `app-editor-debug.apk` (commit `c818a7e`).
Method: APK install → `am start` / UI taps → `uiautomator dump` → `logcat` FATAL scan.

## Verified OK

| Feature | Check | Result |
|---|---|---|
| Cold launch / video splash | `am start .SplashVideoActivity`, dump after 4s / 14s | Splash resumed first, played the video, then auto-transitioned to `MainActivity`. No fatal crash. |
| Main IDE shell | Launcher → main UI dump | Menus, project rail, welcome screen, status bar all render. No crash. |
| Settings | Tap rail `Settings` (48,738) | Overlay opened, 64 text nodes (Appearance, Editor, Build/Execution, Kotlin, etc.). No crash. |
| AI Workspace | Tap rail `AI` (49,554) | `AiWorkspaceActivity` resumed; chat history, tool cards, composer, quick actions render. `▼ Show more (47 lines)` toggle present (last-10-lines output). No crash. |
| Terminal panel | Tap rail `Shell` (49,460) | Termux-style extra keys render (`pwd`, `ls`, `whoami`, `tools list`, `java`, `gradle`, `clang`, `clangd`). No crash. |
| Terminal panel resize | `input swipe 360 1085 → 360 800` | Bottom-panel tab row moved `[283,1098]` → `[283,829]` (~269px). Drag resize works. |
| Problems tab | Tap `Problems` tab | `No problems detected` renders in the pane. No crash. |
| Build button (after fixes) | Tap top-right `Run build` | No app crash; Gradle actually ran and reported `BUILD FAILED` for the 3-line sample project (expected). `MainActivity` stayed resumed. |

No `FATAL EXCEPTION` / `AndroidRuntime` crash was observed during these flows.
Final follow-up after the failed project-open attempt: logcat stayed clean (no crash/ANR), `topResumedActivity` was still `MainActivity`, and a screencap showed the normal welcome screen — so the `null root node` from `uiautomator` is an accessibility/tooling hiccup, not an app crash.

## Crashes found and fixed during runtime testing

1. **`problemsAdapter` lateinit** — `renderProblems()` called the legacy adapter on the
   Compose shell, where it is never initialised. Guarded with `::problemsAdapter.isInitialized`.
2. **Crash handler infinite loop** — `MobileStudioCrashGuard.writeCrash()` used
   `existing.toMutableList().removeFirst()` on an immutable `sortedBy()` result, so the
   `while (existing.size >= 5)` condition never changed and `File.delete()` spun forever on
   the main thread (100% CPU, input ANR). Fixed with a real mutable list; crashes are now
   also mirrored to logcat for diagnosis.
3. **Build button `buildMonitor` lateinit** — `setBuildRunningState()` cleared the legacy
   build monitor on the Compose shell. Guarded with `::buildMonitor.isInitialized`.
4. **Redundant refresh loop** — identical diagnostic batches are skipped via a signature
   check before mutating `editorProblems`, avoiding endless Compose recomposition.
5. **Splash hand-off** — the splash root now fades to 0 alpha over the last 100ms of the
   video instead of cutting hard.
6. **Project template `\n` prefix** — `ProjectTemplateGenerator` raw strings used
   `\${ndkVersionLine(...)}` / `\${cfg.*}`; in a Kotlin raw string the backslash is literal,
   so generated `build.gradle.kts` contained a literal `\n` before `ndkVersion` and failed
   with `Expecting an element`. Removed the stray backslashes. After patching the device
   project, Gradle got past script compilation and failed later on an unrelated
   AGP/JAXB SDK-repository issue (`UnmarshalException: TypeDetails`).

7. **Drawer `No drawer view found with gravity LEFT`** — project selection from the
   Projects list called the legacy `DrawerLayout.closeDrawer/openDrawer` while the
   Compose shell owns the UI and the legacy `DrawerLayout` has no drawer children.
   All imperative open/close calls now go through `openDrawerSafe`/`closeDrawerSafe`,
   which guard `isInitialized`, `childCount > 0` and wrap the call in `runCatching`.
8. **AI tool execution froze the UI** — `OcEngine` runs tools on `Dispatchers.Main`,
   and `bash`, `gradle_build`, `gradle_wrapper`, `python`, logcat, git and the
   uiautomator/input tools called the blocking `ShellRunner.runSh`/`PyBridge.exec`
   directly on that thread. Every blocking call now runs in `withContext(Dispatchers.IO)`.
   Tool cards also show an explicit `⠋ running command…` / `실행 중…` label while active.
9. **Nested vertical scroll** — `SettingsActivity.AnalyticsPrivacyPage` had its own
   `verticalScroll` inside the already-scrollable detail pane, which can throw
   `Vertically scrollable component was measured with an infinity maximum height
   constraints`; the inner scroll was removed.
10. **Shell hardcoded strings** — shell labels, placeholders, dialogs and toasts were
    moved from Korean/English literals to `shellLoc()` (EN source + KO inline +
    offline `AppLanguage` pack lookup, English fallback). The AI Workspace header was
    reduced to the Ollama-style title/model/actions row; agent, reasoning-effort,
    llama.cpp runtime and compaction remain in the ⋯ menu.
11. **Remaining hardcoded strings** — the legacy file-tree toasts in `MainActivity`
    (`File already exists`, `Rename failed`, `Error: …`, AGP update) now go through a
    local `loc()` helper; the Settings analytics page (title, description, category
    labels, Save/Decline buttons, deletion status) and footer (`Cancel`/`Apply`) use
    the same EN + KO + offline pack lookup. `Context.getStringIfKorean` now falls
    back to `AppLanguage.literalOffline` instead of raw English, so every existing
    `getStringIfKorean` caller benefits from the 30 shipped packs. Terminal Enter and
    clipboard paste now raise the same `Running command…` overlay used by quick
    commands.
12. **File Manager + legacy IDE dialogs** — `FileManagerActivity` (top bar, list
    rows, EXE/APK actions, copy/move/delete/rename/share) and the remaining
    `MainActivity` dialogs (Projects menu, Go to Line, new file/folder, rename,
    delete, symbol/quick documentation/parameter hint, rename-symbol preview,
    encoding, trust, open/replace project, quick fixes, memory monitor, unsaved
    changes, build problem, update/NDK download) now resolve through
    `getStringIfKorean` / `loc()`. `MainActivity.showToast` routes through
    `AppLanguage.literalOffline`, and 30 static IDE messages were added to the
    Korean literal table. Only `EXE:`/`APK:` title prefixes remain untranslated
    on purpose (technical terms).
13. **Shell message translation (new)** — `ShellMessageTranslator` renders
    common shell messages in the app language, Ubuntu-style
    (`No such file or directory` → `그런 파일이나 디렉터리가 없습니다`,
    `died` → `죽음`, `Permission denied` → `권한이 거부되었습니다`). Applied only
    on the terminal render path (`TerminalPane.appendOutput`) — AI tool output
    is never translated, so the model always sees raw bytes. Toggle:
    Settings → Terminal → `term_translate_messages` (default on).
14. **What's New refreshed** — `MobileStudioVersion.txt` asset ( +
    `VersionNoticeDialog.defaultContent` fallback) now describes the built-in AI
    engine instead of OpenCode, and lists the current batch: shell translation,
    slash autocomplete, subagent delegation, ad restore, drawer/AI-freeze/nested
    -scroll fixes, 35-language expansion.
15. **Slash commands (OpenCode-style)** — suggestion popup now FILLS the
    composer with the selected command (trailing space) instead of executing
    immediately, so arguments can be appended. Added `/agents` (agent picker)
    and `/compact` (on-demand compaction) alongside the engine template
    commands. Subagent/delegation machinery (`task` + `delegate` tools with the
    orchestrator: parallel tasks, dependencies, background, model selection
    across providers) already shipped and is unchanged.
16. **Compaction banner (OpenCode-style)** — `OcCompaction.compact` now returns
    `CompactResult(summary, inputTokens, outputTokens)`; the engine reports it
    through the new `Listener.onCompactionDone`, and the AI workspace renders
    `------- compaction 15.7K in 2.1K out -------` as a centered system bubble
    after both manual (`/compact`, Compact chip) and automatic compaction. The
    manual toasts also include the counts via `engine.lastCompactionStats`.
17. **llama.cpp runtime false "Extraction incomplete" fixed** — release
    archives differ in which ggml backends they ship; the check required
    `libggml.so` + `libggml-hexagon.so` which the current archive does not
    contain, so a perfectly usable runtime was rejected. `libsIn` now requires
    only the core trio (`libllama.so`, `libggml-base.so`, `libggml-cpu.so`),
    backend variants are optional, `runtimeLibDir` falls back to a full walk
    of `versionDir`, and the error now lists the exact MISSING libs.
18. **Copyable errors** — new `UiCopy` helper (`copy` / `enableLongPress`).
    The llama.cpp runtime dialog buffers its full log and shows a
    `Copy error` button on any ERROR line; status/log TextViews are
    long-press-to-copy. The AI retry/error line is long-press-to-copy too.
    Settings → Terminal gained the `term_translate_messages` toggle.
19. **Terminal `maxHeight(-2)` crash fixed** — `drawRow` in `StudioShell`
    built Compose `drawText` constraints from `canvasHeight − topLeft.y`;
    the last partially-visible row (and scrollback rows drawn past the
    bottom of a small pane) made that negative and threw
    `IllegalArgumentException: maxHeight(-2) must be >= than minHeight(0)`.
    Cells now skip when no room remains, boundary rows pass the remaining
    area explicitly, and the scrollback draw count is clamped to what fits.
20. **Supabase mojibake cleanup** — `SupabaseCommunityActivity` carried ~40
    user-facing strings corrupted by a past encoding conversion (Greek /
    Cyrillic / Arabic fragments shown verbatim to Korean users). The bytes
    are not reversibly decodable, so each string was rewritten from context
    with proper `getStringIfKorean` pairs (login dialog, room create/list,
    SQL setup guide, attachment toasts). A repo-wide scan now finds no
    remaining mojibake outside comments. Also fixed in the same pass:
    `ShellMessageTranslator` single words (`died`/`Killed`/…) now use
    word-boundary regexes so paths like `undecided` are never mangled, and
    `UiCopy.copy` uses the offline literal lookup instead of the
    network-capable `literal()` on the UI thread.
21. **Full/Lite flavor split (verified)** — payloads moved to flavor-scoped
    source dirs (`src/full/assets/layoutlib`, `src/python-science/`); see
    `docs/OPTIONAL_PACKS.md`. `:app:assembleEditorFullDebug` (262 MB APK),
    `:app:testEditorFullDebugUnitTest`, and compiles for
    `editorLite`/`pythonFull` all pass. Remaining hardcoded-English scan:
    only proper nouns (`Git`, `jadx`, `TODO / FIXME`, brand-prefixed
    toasts) remain.
22. **P0/P1 cleanup batch** — removed leftover `DEBUG VARIANT`/`DEBUG SCI`
    printlns from `app/build.gradle.kts`; implemented real clangd LSP
    completion in `ClangdAnalyzer.getCompletions` (one-shot stdio session:
    initialize → didOpen → completion, always torn down, empty-list fallback
    preserved; response parsing unit-tested in
    `ClangdCompletionParsingTest`); populated `TRUSTED_HASHES` in
    `ExecutableSecurityScanner` with the shipped `fork_loader`/`libcompat.so`/
    `libz.so.1` SHA-256s (mismatch only downgrades to UNTRUSTED).
23. **runBlocking audit** — `GradleSyncManager.resolveGradleDependencies` is
    now `suspend` (its caller already runs on IO, the bridge was pure
    overhead); legacy `ToolRegistry` diagnostics now joins the Main-scope job
    from a worker thread like its sibling actions (deadlock-safe);
    `RealtimeCompiler.compile` documents its blocking/off-main contract
    (verified: BuildScheduler Thread + WorkspaceValidation IO both comply).
    `AiActivity` health polling is now 500 ms cadence. Two silent catches
    that hid root causes now log (`JreGradleInstaller` libc++ install,
    `GradleRunner.ensureBuiltInKotlinCompat`).
24. **Deprecated result APIs migrated (self-contained screens)** —
    `registerForActivityResult` launchers now back the pickers in
    FileManager (install permission), SupabaseCommunity (attachments),
    MTManager (APK/archive), AsterOS (file pick; superclass →
    ComponentActivity), ExtensionManager (Google sign-in; superclass →
    ComponentActivity), ToolchainFileExplorer (upload). Still on the legacy
    API by design: cross-activity/host-delegated flows (MainActivity SAF
    tree picker, AiWorkspace attach, ToolsActivity panel delegation,
    `startExePicker` static helper) — these need a caller-side redesign,
    not a mechanical swap.
25. **Settings i18n tail + docs** — custom settings pages (SystemInfo, Git,
    BuildTools, SDK, Kotlin, Markdown, AI, Devices, Backup, …), KeymapPage
    (display-time `keyLoc` map, search matches both languages), plugin
    descriptions, ComboRow display labels (stored values unchanged), and
    shell chrome (title bar, search placeholders, footer OK) are localized.
    `AI_WORKSPACE_REDESIGN_PLAN.md` status corrected to partially
    implemented; stray `app/src/main/d.png` moved out of the source tree.

## Not fully verified (and why)

- **2026-12-10 batch on-device smoke test:** the APK builds cleanly
  (`:app:assembleEditorDebug`), but the test device (`R3CX90JCHBX`) was
  disconnected for this batch, so the drawer/AI/running-label flows above are
  verified at code level only (guards, coroutine dispatch, compile). Install the
  next APK and repeat the rail taps below before closing the batch.

- **First-run language picker (35 rows):** the device already has `setup_wizard.completed=true`, and Android 17 makes the app's private prefs read-only to `run-as` shell. Forcing the wizard would require `pm clear` (destroys the user's projects/settings), which was intentionally not done without consent. Static check confirms `AppLanguage.supported` returns 35 languages and `LanguageSetupScreen` now builds rows from that list.
- **Realtime compiler → Problems end-to-end:** the "New File" UI dialog closed without mounting an editor, and opening a recent project produced a transient `null root node` from uiautomator while the project was loading. The data path is verified in code (`BuildScheduler.onProblemsUpdated` / analysis listener → `refreshProblems()` → `renderProblems()` → `editorProblems` → `ProblemsPane`), but injecting an actual syntax error on-device is still pending.
- **House ad banner in AI Workspace:** not visible on this device; all five creatives appear to be within their 24h dismissal window. Logic is covered by `HouseAds.current()` and the banner builder.

## Re-run commands

```bash
D="adb -s R3CX90JCHBX"
$D install -r app/build/outputs/apk/editorFull/debug/app-editor-full-debug.apk
$D logcat -c
$D shell am start -n com.aide.mobilestudio/.SplashVideoActivity
$D shell uiautomator dump /sdcard/ui.xml && $D pull /sdcard/ui.xml /tmp/ui.xml
$D logcat -d -t 800 | grep -iE "FATAL EXCEPTION|AndroidRuntime.*Exception"
```
