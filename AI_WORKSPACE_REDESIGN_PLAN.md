# AI Workspace UI Redesign — Implementation Plan

> Author: Senior Android UI/UX Architect
> Status: PARTIALLY IMPLEMENTED (2026-12-11) — Ollama-style slim header shipped
> (agent/reasoning/llama/compact/status chips moved to the ⋯ menu, tool cards
> show a "running command…" label, last-10-lines output with Show more/less).
> The full section 5/6 spec (chat surface, composer, panels) remains planned;
> Views-based implementation was kept deliberately to avoid Compose interop
> blanking bugs. See RUNTIME_VERIFICATION.md for what is verified.
> Target: `app/src/main/java/com/aide/mobilestudio/ai/ui/` (+ shared UI kit)
> Reference: two provided dark-theme chat screenshots (Claude-style) — visual inspiration only.

---

## 1. Existing Architecture Analysis (as-inspected)

### 1.1 Primary surface
`ai/ui/AiWorkspaceActivity.kt` (~5,900 lines, classic Views + programmatic UI).
Single-activity "mini workspace": chat-first screen + 16 auxiliary panels
switched via `showTab(Tab)` / `panelScreen(tab)` inside a `FrameLayout(content)`.

Key regions (current, post this session's refactor):
- **Top bar** (`buildTopBar`): back chip, title + subtitle (project·file),
  model chip (`modelText` → `showModelPicker()` → MODELS panel), `＋` new chat,
  `⋯` panels menu (`showPanelsMenu`), context strip (agent chip, Compact chip,
  token/s counter, status pill).
- **Chat surface** (`chatRoot()`/`buildChatViews()`): `ScrollView(chatMessages)`
  + `thinkingView` + `retryView` + `contextBadge` + quick-action chips +
  think-row + composer (`buildInputRow`).
- **Message rendering**: `addUserBubble` (right-aligned accent card),
  `assistantCard()` (card w/ ✦ header, timestamp, footer chips),
  `addSystemBubble`, tool cards (`addToolCard`/`startToolCard`/`finishToolCard`
  → `LiveToolCard`, tap opens `showToolResultDialog`), reasoning card
  (`ReasoningView`, `showReasoning`/`finishReasoning`/`addHistoryReasoning`),
  diff cards (`addDiffCard`), retry card (`addRetryCard`).
- **Panels** (each `buildXxxTab()`): PLAN, AGENTS (orchestrator), RESULTS, LOGS,
  CHANGES, DIAGNOSTICS, FILES, SEARCH, GIT (ShellRunner git), TOOLS, BUILD
  (`runGradleBuild`/`runGradleClean`), RESOURCES, TERMINAL, SESSIONS
  (`buildSessionsTab`, load/fork), MODELS (unified API/GGUF/HF picker with
  download progress), SETTINGS.
- **Engine glue** (`setupEngine()`): full `OcEngine.Listener` —
  `onMessage` (streaming, plain-while-streaming → markdown-on-complete),
  `onThinking`, `onReasoning`/`onReasoningDone`, `onToolCall` approval,
  `onDiffApproval`, `onToolStart/End` (+args variant), `onCommandOutput`
  (live shell stream into tool card), `onPlanUpdate`, `onGenerationStats`
  (t/s), `onStateChange` (status pill + send↔stop morph), `onError`,
  `onTodos`, `onOrchestratorUpdate`, `onAskQuestion`, `onDownloadFile`,
  `onFileChanged` (changedFiles + validation schedule), `onNotice`,
  `onRetryStatus` (countdown).

### 1.2 Supporting classes (do not touch in this redesign)
- `OcEngine` (2,457 ln) — agent loop, tools, sessions, orchestrator, provider
  layer. **Backend constraint: unchanged.**
- `OcSessionStore` / `OcMessage` — persisted sessions (transcript restore).
- `AiSettings` — API keys, endpoints, model prefs.
- `SlashCommandRegistry` + `updateSlashSuggestions` (ListPopupWindow),
  `@file` mention suggestions (`updateMentionSuggestions`).
- `AiMarkdown` — inline MD renderer (now w/ mermaid theme via `mm_theme`).
- `AiUiKit` — pill/card/chip/rounded/ripple helpers.
- `AiBubbleLayout` — bubble width capping helper.
- `AiWorkspaceStrings` / `t(en, ko)` — EN/KO localization helper.
- `WorkspaceValidation` — realtime compile → Diagnostics panel.
- `LlamaRuntimeManager` — llama.cpp runtime chip + dialog.
- `ModelCatalog` / `ModelDownloads` / `DownloadCenter` — model management.
- `Checkpointer`/`CheckpointStore`, `ProjectFiles`, `FileMentions`.

### 1.3 Known tech debt (relevant to redesign risk)
- Chat = `ScrollView` + vertical `LinearLayout`; every message is an added
  View; restore re-renders whole transcript (`renderSessionHistory`).
  Long sessions (500+ msgs) cost memory/first-frame time.
- `AiWorkspaceActivity` is a god-activity (chat + 16 panels in one file).
- Strings partially localized via `t()`; some hardcoded EN in panels.
- Mixed elevation/border/radius across cards (inconsistent tokens).
- Interop lesson learned this session: **self-invalidating interop Views
  inside AnimatedVisibility blank sibling Compose drawing** — any Compose
  migration must avoid interop-in-animated-container patterns.

---

## 2. Existing Functionality Inventory — KEEP / IMPROVE / ADD / REPAIR

| # | Feature | Current | Class/Method | Verdict |
|---|---------|---------|--------------|---------|
| 1 | Streaming chat (SSE/local) | ✅ | `OcEngine`, `onMessage` | KEEP |
| 2 | Markdown rendering | ✅ inline spans | `AiMarkdown` | IMPROVE (code block header + copy, better fences) |
| 3 | User bubbles (right, accent card) | ✅ | `addUserBubble` | IMPROVE → reference style (dark gray pill, right) |
| 4 | Assistant rendering (card w/ header/footer) | ✅ | `assistantCard` | IMPROVE → borderless plain text + turn meta header |
| 5 | Thinking indicator (text ticker) | ✅ | `thinkingView`, `onThinking` | IMPROVE → pulsing red dots + elapsed-seconds collapsible block |
| 6 | Reasoning stream card | ✅ | `ReasoningView`, `onReasoning` | IMPROVE → merge into thinking block (💡 dim text, chevron collapse) |
| 7 | Tool cards + full output dialog | ✅ | `LiveToolCard` | IMPROVE → reference-styled rows (icon, title, status chip), keep dialog |
| 8 | Live shell output into tool card | ✅ | `onCommandOutput` | KEEP |
| 9 | Tool approval dialogs (risk levels) | ✅ | `showApprovalDialog` | KEEP (re-style) |
| 10 | Diff approval | ✅ | `showDiffApprovalDialog`, `AiDiff` | KEEP |
| 11 | Ask-question dialog | ✅ | `showQuestionDialog` | KEEP |
| 12 | Download approval → DownloadCenter | ✅ | `showDownloadDialog` | KEEP |
| 13 | Retry banner + countdown | ✅ | `onRetryStatus`, `retryView` | KEEP (re-style inline) |
| 14 | Error bubbles + retry card | ✅ | `onError`, `addRetryCard` | IMPROVE (inline alert style) |
| 15 | Notices/system bubbles | ✅ | `onNotice` | KEEP |
| 16 | Todos panel + indicator | ✅ | `onTodos`, PLAN panel | KEEP |
| 17 | Orchestrator (subagents) panel | ✅ | AGENTS/RESULTS/LOGS | KEEP |
| 18 | Sessions: resume/new/fork/archive | ✅ | `resumeLatestSessionOrStartNew`, SESSIONS panel | IMPROVE → "New chat" + history dropdown in composer header |
| 19 | Model picker (API/GGUF/HF + download) | ✅ | MODELS panel, `showModelPicker` | IMPROVE → composer model dropdown + panel retained |
| 20 | Agent (build/plan/…) switching | ✅ | `showAgentPicker` | KEEP (move into composer dropdown row) |
| 21 | Think mode toggle | ✅ | `buildThinkRow`, `engine.setThinkMode` | KEEP (restyle as composer toggle) |
| 22 | Compact (context compaction) | ✅ | `engine.compactNow` | KEEP |
| 23 | Token counter + generation t/s | ✅ | `onGenerationStats`, `tokenCounter` | KEEP (move into status line) |
| 24 | Slash commands | ✅ | `SlashCommandRegistry` popup | KEEP (hint text in composer references it) |
| 25 | @file mentions | ✅ | `updateMentionSuggestions` | KEEP |
| 26 | Attachments (image/doc) + base64 send | ✅ | `pickAttachment` | IMPROVE → thumbnail strip + counter (reference) + remove |
| 27 | Voice input | ✅ | `startVoiceInput` | KEEP |
| 28 | Quick-action chips | ✅ | `buildQuickActions` | IMPROVE → empty-state suggestion cards (reference-like), composer-adjacent row |
| 29 | Panels ×16 | ✅ | `panelScreen`/`showPanelsMenu` | KEEP (re-skin headers only) |
| 30 | llama.cpp runtime chip/dialog | ✅ | `showLlamaRuntimeDialog` | KEEP |
| 31 | Checkpoints (file snapshots) | ✅ | engine snapshot hooks | KEEP |
| 32 | Validation → Diagnostics | ✅ | `scheduleValidation` | KEEP |
| 33 | Build/Clean from workspace | ✅ | `runGradleBuild/Clean` | KEEP |
| 34 | Git panel | ✅ | `runGit` via ShellRunner | KEEP |
| 35 | Localization EN/KO | ✅ | `t()` | IMPROVE (cover new strings) |
| 36 | Long-conversation performance | ⚠️ LinearLayout re-render | `renderSessionHistory` | REPAIR (view reuse / lazy bind, cap + lazy history load) |
| 37 | Turn duration display | ❌ absent | — | ADD (reference: "대답했습니다 · 13초") |
| 38 | Collapsible assistant turns | ❌ | — | ADD (chevron on turn header) |
| 39 | Code block copy button | ❌ (copy whole msg) | `AiMarkdown` | ADD (per-block copy) |
| 40 | Edit-and-resend user message | ❌ | — | ADD (long-press user bubble → edit) |
| 41 | Scroll-to-bottom FAB | ❌ | — | ADD |
| 42 | Image attachment preview strip | ❌ | — | ADD (reference: thumbnails + counter) |
| 43 | Light theme correctness in chat | ⚠️ | `StudioUi.palette` | REPAIR (all new colors via palette, no hardcoded black) |
| 44 | Landscape layout | ⚠️ single column | `AiWorkspaceActivity` | ADD (two-pane ≥600dp: chat left, tool/panel right) |
| 45 | Accessibility (contentDescription, 40dp targets) | ⚠️ partial | — | IMPROVE |
| 46 | Stop button (interrupt) | ✅ send-button morph | `onStateChange` | KEEP (reference: square ■ in composer) |

---

## 3. Reference Image Design Analysis

Both screenshots: pure-black (#000) chat, zero chrome on messages, generous
vertical whitespace, all controls concentrated in one composer bar.

**Extracted design language:**
- **Colors**: pure black background; user bubble = dark gray (#2A2A2A-ish,
  radius ~16px, no border); text = near-white; secondary/dim = mid-gray;
  thinking accent = warm red (pulsing dots); links/accents minimal.
- **Hierarchy**: user pill (right) → thinking/answer block (left, full width)
  → composer (bottom, full width). No avatars, no cards, no borders on
  messages.
- **Typography**: system sans; answer body ~15–16sp/1.5; reasoning ~13sp dim;
  meta labels ~12sp dim ("생각 중입니다 (7초)", "대답했습니다 · 13초").
- **Thinking block**: animated red dots + label + elapsed seconds + chevron;
  body = dim, smaller, per-step lines with 💡 markers; collapsible.
- **Answer block**: "대답했습니다 · N초 ▸" meta header (collapsible turn),
  then markdown bullets with **bold lead-ins**.
- **Composer**: one charcoal rounded container (radius ~24, padding ~20):
  hint line ("/로 스킬을 사용할 수 있습니다" — dim, references slash skills),
  "+" attach button (left), model dropdown ("preview low ▾", right),
  send ► / stop ■ (right). Attachment thumbnails strip above with counter
  badge (2/2), one thumbnail focus-bordered.
- **Navigation**: none visible in-chat — controls live in composer +
  collapsible blocks. (MobileStudio keeps its panel system; chat surface
  adopts the same minimal look.)

**Mapping to MobileStudio**: black→`Palette.bg`/`editorBg` (theme-aware),
dim gray→`textSoft`/`muted`, red→`error`/warm accent, model dropdown→
`currentModelLabel()` dropdown, hint→slash-command hint, thumbnails→
pendingImageBase64 previews, elapsed seconds→turn timer, "대답했습니다"→
localized ("Answered"/"대답했습니다") with real duration.

---

## 4. Proposed New UI Architecture

Keep the **Views-based** implementation (lowest risk; engine listener is
view-coupled; panels are Views). Introduce a **token layer + row-builder
layer** so the chat surface is data-driven and theme-clean:

```
ai/ui/
  AiWorkspaceActivity.kt      (shell: top bar, panels, engine glue — slimmed)
  chat/
    ChatTheme.kt              (NEW: design tokens resolved from StudioUi.palette
                               + user theme: colors, radii, spacing, type scale)
    MessageRows.kt            (NEW: row builders — UserRow, AssistantRow,
                               ThinkingRow, ToolRow, SystemRow, ErrorRow)
    TurnTracker.kt            (NEW: per-turn state — start ms, elapsed, phase)
    AttachmentStrip.kt        (NEW: pending attachment thumbnails + counter)
  AiMarkdown.kt               (code-block header + copy hook)
  AiUiKit.kt                  (token-aware helpers reused)
```

Rendering pipeline stays `OcEngine.Listener → chatMessages.addView(row)`.
Chat list stays ScrollView+LinearLayout **but** with:
- **lazy history restore**: `renderSessionHistory` renders last N=50 messages,
  "Load earlier" chip prepends older batches (REPAIR #36).
- View reuse for streaming: the live assistant row is reused (already is via
  `streamingView`); history rows are static.

Landscape (≥600dp width): two-pane — chat left (60%), right pane hosts the
last tool output / diff / plan (existing panels get a "dock right" variant).
Portrait: current single column.

---

## 5. Screen & Component Specifications

### 5.1 Top bar (slim, 48dp)
Left→right: back chip ‹ · "Agent" title + status dot · spacer · model chip ·
＋ new chat · ⋯ panels. Status pill + t/s move to a **one-line status strip**
directly under the top bar (dim, monospace) — always visible, zero clutter.
Context strip (agent/compact/llama chips) collapses into the ⋯ menu +
composer model dropdown.

### 5.2 Chat surface (black, borderless)
- Background: `ChatTheme.background` (pure black in dark; white in light).
- **UserRow**: right-aligned pill, bg `ChatTheme.userBubble` (#2A2A2A dark /
  #E9E9EB light), text 15sp, radius 16dp, max-width 85%, no border.
  Long-press → actions (Copy / Edit & resend / Select text).
- **ThinkingRow** (live): red pulsing dot (2-frame animation via handler,
  500ms) + "Thinking… (Ns)" + chevron; expanded shows reasoning stream
  (dim 13sp, 💡 per step). Collapsed by default; auto-expands first 3s then
  collapses on first tool call (matches reference behavior).
- **AssistantRow**: meta header "Answered · Ns ▸" (dim 12sp; tap toggles
  collapse of the body) then markdown body full-width, no card, no border.
  Footer on long-press: Copy / Regenerate.
- **ToolRow**: single-line rows: status icon (⏳ spinner / ✓ / ✗) + tool name
  + short arg summary (dim) — tap → existing full-output dialog. Running
  rows stream output into an expandable dim block (existing behavior).
- **SystemRow/ErrorRow**: centered dim text / left red-tinted alert with
  retry chip.
- **Code blocks** (AiMarkdown): fenced block gets a slim header row
  (language label + Copy) rendered as spans; body in monospace with bg.
- **Scroll-to-bottom FAB**: appears when scrolled >2 screens from bottom.

### 5.3 Composer (single charcoal container, radius 22dp, padding 16dp)
Row 1 (body): multi-line input (hint = rotating tips: slash skills, @files).
Row 2 (controls): `＋` attach (opens sheet: Image / File / Camera) ·
think toggle (🧠) · agent chip · spacer · model dropdown (`model ▾`) ·
send ► / stop ■.
Above container (conditional): **AttachmentStrip** — thumbnails 56dp,
counter badge "n/n", ✕ per item, focus border on last added.
Above container (conditional): quick-action chips row (context-aware:
empty state → suggestions; mid-chat → Continue/Compact/Run tests).

### 5.4 Empty state
Centered: ✦ mark, "무엇을 도와드릴까요?" (localized), 2×2 suggestion cards
(프로젝트 생성/문제 해결/리팩토링/테스트 작성 — existing quick actions),
recent sessions list (top 3, from SESSIONS store).

### 5.5 Panels
Unchanged functionally; shared header restyle (title + back-to-chat), tokens
applied. MODELS/SESSIONS keep full function.

### 5.6 States
- Loading (restore): skeleton rows (3 dim blocks).
- Error: inline red-tinted alert row + Retry chip (existing retry card restyled).
- Empty project: files panel hint (existing).
- Generating: composer send→■; status strip shows phase (Thinking/Writing/Tool).

### 5.7 Themes
All tokens resolved from `StudioUi.palette` + user theme; dark = reference
(black bg), light = white bg with same structure. No hardcoded #000.

### 5.8 Accessibility
40dp min touch targets (extra-keys/composer), contentDescription on all icon
chips, `t()` for every visible string, talkback order = visual order.

---

## 6. Feature Preservation & Improvement Matrix
See §2 table (46 rows). Summary: **KEEP 30 · IMPROVE 10 · ADD 6 · REPAIR 2**.
No feature removed. Backend (`OcEngine` + listeners) contract unchanged.

---

## 7. Missing Functionality Recommendations (ADD list, justified)
1. **Turn duration + collapsible turns** — reference shows it; engine already
   provides state transitions to time turns (state IDLE→…→IDLE). Files:
   `TurnTracker.kt`, `AssistantRow`.
2. **Attachment thumbnail strip + counter + remove** — reference shows it;
   attachments currently invisible after pick. Files: `AttachmentStrip.kt`,
   `pendingImageBase64` list becomes a list of attachments.
3. **Per-code-block copy** — developer-critical; `AiMarkdown` fence render
   gains a header span (language + copy index → clipboard).
4. **Edit & resend user message** — standard agent UX; long-press user row →
   edit in composer → resend (truncates session after that point via engine
   session APIs — verify `OcSessionStore` truncation support; if absent,
   resend as new message with quoted original).
5. **Scroll-to-bottom FAB + new-message pill** — long conversation usability.
6. **Landscape two-pane** — tablet/desktop-class usability; panel dock right.
7. **Chat search** (in-session text find) — pairs with long conversations;
   bottom panel Search reuses `find_in_files`-style highlight.

---

## 8. Required File Modifications
| File | Change | Risk |
|---|---|---|
| `ai/ui/AiWorkspaceActivity.kt` | Chat surface re-skin (rows/composer/top bar); add TurnTracker, attachment list, landscape gate; panels re-skin (headers only) | Medium — largest file; change in phases |
| `ai/ui/AiMarkdown.kt` | Code block header (lang + copy index), fence style tokens | Low |
| `ai/ui/AiUiKit.kt` | Token-aware helpers (bubbleBg, dimText, pill v2) | Low |
| `ai/ui/AiWorkspaceStrings.kt` | New strings (EN/KO): Answered/Thinking/elapsed/suggestions | Low |
| `ai/ui/WorkspaceValidation.kt` | none | — |
| `res/values*/strings.xml` | (optional) a11y labels | Low |

## 9. New Files
| File | Contents |
|---|---|
| `ai/ui/chat/ChatTheme.kt` | Design tokens (colors/radii/spacing/type) resolved from palette+theme |
| `ai/ui/chat/MessageRows.kt` | Row builders: UserRow, AssistantRow, ThinkingRow, ToolRow, SystemRow, ErrorRow (+ long-press menus) |
| `ai/ui/chat/TurnTracker.kt` | Turn lifecycle: start/phase/elapsed seconds, formatted "Answered · Ns" |
| `ai/ui/chat/AttachmentStrip.kt` | Pending attachment thumbnails + counter + remove |
| `ai/ui/chat/LazyHistory.kt` | "Load earlier" pagination helper for renderSessionHistory |

No new dependencies. No backend changes.

## 10. Migration Strategy
1. Branch `feature/ai-workspace-redesign` from master.
2. Land `ChatTheme.kt` + `MessageRows.kt` with rows swapped one at a time
   (user → assistant → thinking → tool → error), each commit keeping
   `AiWorkspaceActivity` compiling and shippable.
3. Composer + attachment strip in its own commit.
4. Landscape/turn-timer/accessibility in a follow-up commit.
5. Panels re-skin last (headers/tokens only).
6. `main` merge after on-device regression pass (§12).

Rollback: each phase is view-layer only; reverting the commit restores the
previous chat surface. Session/engine layers untouched at every step.

## 11. Implementation Phases
| Phase | Scope | Gate |
|---|---|---|
| P1 Tokens | ChatTheme.kt + AiUiKit token pass | compiles; visual parity spot-check |
| P2 Chat rows | UserRow/AssistantRow/ThinkingRow/ToolRow/ErrorRow + TurnTracker + collapsible turns | send/receive on device; restore session; long-press actions |
| P3 Composer | Container redesign, attach strip, model dropdown, send/stop morph, hint line | image attach + preview + remove; slash popup still works |
| P4 Empty/Loading/Long | Empty hero, skeleton, lazy history, scroll FAB, chat search | 500-msg session scroll ≥55fps (frame metrics), restore <1s |
| P5 Landscape + a11y + i18n | two-pane ≥600dp, contentDescriptions, KO/EN full coverage | rotation mid-stream; talkback pass |
| P6 Panels re-skin | headers/tokens on 16 panels | each panel opens + function unchanged |

## 12. Testing & Regression Strategy
- **On-device verification** (methods proven this session):
  `uiautomator dump` for tree/positions; `screencap` + pixel sampling for
  render checks; `logcat` (FATAL/ANR greps) after every phase.
- **Manual flow matrix** (run per phase): new chat, resume latest, streaming
  reply, stop mid-stream, regenerate, tool approval (allow/deny), diff
  approval, question dialog, @mention, slash command, attachment image,
  attachment remove, voice, model switch (API/GGUF), think toggle, compact,
  retry (airplane mode), error state, rotation mid-stream, light/dark, KO/EN,
  500-msg scroll, landscape two-pane.
- **Regression guards**: engine listener contract untouched (compile-time);
  session store untouched; panel entry points unchanged; `t()` coverage for
  new strings; pixel-sample assertions for key screens (top bar visible,
  bubbles styled).
- **Perf**: message row count vs restore time (target <1s @500 msgs);
  scroll jank check (frame time) with `dumpsys gfxinfo com.aide.mobilestudio`.

---

## 13. Per-Change Rationale Summary (What/Why/Impact/Files/Test)
- **Borderless assistant rows + user dark pill**: matches reference hierarchy,
  reduces visual noise. View-only. Files: MessageRows, addUserBubble,
  assistantCard. Test: pixel-sample + flow matrix.
- **Thinking block w/ elapsed + reasoning merge**: reference centerpiece;
  consolidates three separate views (thinkingView/reasoningView) into one
  collapsible row. Files: MessageRows, setupEngine glue. Test: stream a
  reasoning model; verify collapse/expand + seconds tick.
- **Turn meta "Answered · Ns"**: transparency + collapsible turns. Files:
  TurnTracker, AssistantRow. Test: timer accuracy ±1s vs manual.
- **Composer redesign**: single container, model dropdown, + menu, hint —
  reference layout, all existing actions preserved. Files: buildInputRow,
  AttachmentStrip. Test: attach/remove/send/stop; slash+mention popups.
- **Lazy history**: REPAIR long-session perf. Files: renderSessionHistory,
  LazyHistory. Test: 500-msg restore time and memory.
- **Landscape two-pane**: ADD. Files: StudioShell root layout gate. Test:
  rotation mid-stream keeps state.
- **Panel re-skin**: consistency. Files: panelScreen headers. Test: open all 16.
