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
$D install -r app/build/outputs/apk/editor/debug/app-editor-debug.apk
$D logcat -c
$D shell am start -n com.aide.mobilestudio/.SplashVideoActivity
$D shell uiautomator dump /sdcard/ui.xml && $D pull /sdcard/ui.xml /tmp/ui.xml
$D logcat -d -t 800 | grep -iE "FATAL EXCEPTION|AndroidRuntime.*Exception"
```
