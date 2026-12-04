# Goose Petr 3D (Thanos B+C & 16 States), Input Bar Arch Fix, Agent Effort Picker, Pixel Folder Bounce & Dock Parity — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver six tightly scoped upgrades to Omalauncher: (1) Concept-v7 Goose Petr 3D animations (2D→3D always TUK-TUK, 3D→2D fly-out + hybrid B+C Thanos finger snap with causal pixel-by-pixel 2D dust assembly, 3D tap = 10 temporary easter eggs, 2D tap = `78→108dp` swell + combos, and 16 distinct working 3D states including Goose at a 3D laptop), (2) unified spring animations across all touched transitions, (3) eliminate spurious Arch Linux screen popups when submitting text from the input bar, (4) add persistent & protocol-wired Agent Effort selection, (5) eliminate folder-icon edge jitter with a crisp Pixel Launcher bounce, and (6) keep Dock folders anchored through IME appearance with full folder parity (long-press actions, remove/reorder, rename).

**Architecture:** Five independent vertical slices backed by unit tests: (A) `Bootstrap.rootfsReady` + `PromptBar` submission gating; (B) `AgentEffort` setting + `AgentLink`/`AgentHub` protocol wiring + `AgentDeckView` pickers; (C) `Folders.kt` + `Motion.kt` unified Pixel Launcher bounce without Frame-1 geometry fighting; (D) `Launcher.kt` + `PixelDockStrip.kt` decoupling Dock from `imePadding()` / IME-hide and adding full `DockFolderOverlay` action/reorder parity; (E) `Goose3DLedSpheres.kt` + `GooseKingFrames.kt` + `GooseKingMatrix.kt` + `AgentDeckView.kt` + 15 locales for 16 working 3D states, 3D laptop, 2D tap swell, temporary Golden Petr, and full-deck hybrid B+C Thanos Snap overlay.

**Tech Stack:** Kotlin (JVM 11 app / JVM 17 owl), Jetpack Compose (`Canvas`, `Animatable`, `graphicsLayer`, `withFrameNanos`), Android Gradle Plugin, JUnit4 JVM tests, Android Lint (`fossDebug` + `playDebug`).

**Spec / Visual Reference:** `research/goose-petya-3d-and-states/index.html` (Concept v7, verified in Chrome DevTools).

## Global Constraints

- Zero new code comments (`CommentPolicyTest` enforces `app/src/test/resources/comment-baseline.txt`; never raise the baseline).
- Zero hardcoded UI strings (`HardcodedTextTest`; every user-facing string added in all 15 `app/src/main/res/values*/strings_*.xml` locales, German lowercase + casual `du`).
- Zero new Play-restricted permissions (`:app:checkPlayDebugPermissions` against `app/play-permissions.txt`; haptics use `View.performHapticFeedback` only).
- Existing installs must keep working (`Style.kt` defaults backward-compatible; `home/dock.json` preserves schema and writes atomically via `.tmp` + `renameTo`).
- Never `adb uninstall` on Pixel 10 Pro (preserves user rootfs and widgets); always `adb install -r` + SHA256 verify + cold start (`pidof` + `mCurrentFocus` + empty `logcat -b crash`).

## Review Focus

1. **Cold start / offline rootfs update race on `PromptBar` submit:** When `journal.setupComplete == true` on disk while `Bootstrap.run()` is still `Checking` or hit a network hiccup during `update()`, submitting in `PromptBar` must STILL send to `AgentHub` instead of popping up `SettingsPage.Linux` — covered in Task 1 unit test.
2. **Stale closure on IME `Send` key vs send button:** Tapping soft keyboard `Send` or hardware `Enter` right after `state.query` or `agentDeckActive` changes must invoke `latestSubmit()` — covered in Task 1.
3. **Effort change mid-session vs pre-session across heterogeneous protocols (`codex`, `claude`, `agy`/ACP, `pi`):** Changing effort while idle, before first turn, or mid-session must persist, update UI immediately, and safely apply via protocol RPC (`session/set_config_option`, `turn/start` `effort`, `set_thinking_level`, or `claude --effort` + resume) without crashing unsupported agents — covered in Task 2 unit tests.
4. **Folder open/close while `overlayOrigin` updates on first frame or rapid open→close→reopen:** Eliminating `animateIntOffsetAsState` during `Opening`/`Closing` and stabilizing `anchorRect` prevents edge jitter and mid-flight jumps — covered in Task 3 unit tests.
5. **Dock folder parity under IME show/hide + app removal/reorder:** Dock remains anchored below keyboard when IME opens (zero flicker/disappearance), and removing/reordering/renaming apps inside a dock folder atomically updates `home/dock.json` and closes cleanly if the last app is removed — covered in Task 4 unit tests.
6. **Rapid repeated mascot taps/long-presses during Thanos Snap or temporary Golden Petr:** Starting a Thanos Snap cancels any running easter egg cleanly; Golden Petr (#10) never leaks gold color after `activeEgg` ends; causal pixel-by-pixel assembly always finishes with 100% lit 2D Goose even on animated states — covered in Task 5 unit tests.

---

### Task 1: Fix Spurious Arch Linux Popup on Input Bar Submit

**Root Cause (Verified):**
- `Bootstrap._state` initializes to `LinuxState.Checking` (`Bootstrap.kt:137`) and runs `update()` in IO before setting `LinuxState.Installed` (`Bootstrap.kt:210`), or sets `LinuxState.Failed` (`Bootstrap.kt:217`) if a network update step fails.
- `PromptBar.kt:171` checks `val linux = linuxPhase(runtime) == LinuxPhase.Installed`, and `PromptBar.kt:184` executes `if (!linux) return offerLinux()` → opens `SettingsPage.Linux` even when Arch Linux rootfs is already installed on disk!
- `PromptBar.kt:404, 488, 557` call `submit()` directly instead of `latestSubmit()`, risking stale closure state on IME Send.

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/linux/Bootstrap.kt:135-225`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/PromptBar.kt:170-248, 400-415, 485-492, 555-562`
- Modify: `app/src/main/kotlin/dev/omalauncher/Runtime.kt:320-340, 637-646`
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt`

**Interfaces:**
- Produces: `Bootstrap.rootfsReady: Boolean`, pure helper `canDispatchLinuxPrompt(linuxInstalled: Boolean, rootfsReady: Boolean, linuxStopped: Boolean): Boolean` in `PromptBar.kt`.

- [ ] **Step 1: Write failing unit tests for prompt Linux gating**
  Assert `canDispatchLinuxPrompt`:
  - returns `true` when `linuxInstalled = true`,
  - returns `true` when `linuxInstalled = false`, `rootfsReady = true`, `linuxStopped = false` (cold-start checking or background update),
  - returns `false` only when `!linuxInstalled && !rootfsReady` (genuinely uninstalled) or `linuxStopped = true`.
- [ ] **Step 2: Run unit test and verify failure**
  Run: `./gradlew :app:testFossDebugUnitTest --tests '*AgentDeckRoutingTest*'`
- [ ] **Step 3: Implement `Bootstrap.rootfsReady` & `PromptBar` non-blocking send**
  - In `Bootstrap.kt`: expose `val rootfsReady: Boolean get() = journal.setupComplete && proot.rootfs.isDirectory`; when `journal.setupComplete` is true at start of `run()`, immediately publish `_state.value = LinuxState.Installed` before background `update()` so already-installed Arch Linux never drops back to `Checking`/`Failed` during maintenance (log update errors without revoking `Installed`).
  - In `PromptBar.kt`: gate `send()` with `canDispatchLinuxPrompt(linux, runtime.bootstrap.rootfsReady, runtime.linuxStopped)`; if `runtime.linuxStopped && runtime.bootstrap.rootfsReady`, auto-start Linux (`runtime.startLinux()`) instead of hijacking to `SettingsPage.Linux` unless Arch Linux is truly uninstalled; route `KeyboardActions(onSend = { latestSubmit() })` and hardware Enter through `latestSubmit()`.
  - In `Runtime.kt`: allow `terminal()` when `linux || (bootstrap.rootfsReady && !linuxStopped)`.
- [ ] **Step 4: Run unit tests to verify green**
  Run: `./gradlew :app:testFossDebugUnitTest --tests '*AgentDeckRoutingTest*'`

---

### Task 2: Agent Effort Selector (Persistence + Protocol Wiring + Deck UI)

**Root Cause / Current State (Verified):**
- `AgentHub` & `AgentLink` already parse `effort` telemetry (`LinkEvent.Telemetry.effort`), and `SessionInspectPopover` (`AgentDeckView.kt:1634, 1682`) renders `active.effort` read-only. No UI or protocol write path exists to choose effort.

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/theme/Style.kt` (add `AGENT_EFFORT = Setting.Text("agent.effort", "auto", ...)` or per-bin prefs in `AgentHub`)
- Modify: `app/src/main/kotlin/dev/omalauncher/voice/AgentLink.kt` (capture ACP effort `configId` & available option values; add `open fun setEffort(effort: String?): Boolean` + `command(resume, effort)` support across `AcpLink`, `CodexLink`, `ClaudeLink`, `PiLink`)
- Modify: `app/src/main/kotlin/dev/omalauncher/voice/AgentHub.kt` (`AgentTab.selectedEffort`, `AgentTab.effortOptions`, `setEffort(bin, effort)` persisted in tab session metadata + applied live or on next turn/session)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt` (interactive animated Effort segmented pill bar inside `SessionInspectPopover` AND compact Effort row inside `AgentPickerPopover`)
- Modify: all 15 `app/src/main/res/values*/strings_agent_deck.xml` (`deck_effort_auto`, `deck_effort_low`, `deck_effort_medium`, `deck_effort_high`, `deck_effort_max`)
- Test: `app/src/test/kotlin/dev/omalauncher/voice/AgentLinkTest.kt`, `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt`

**Interfaces:**
- Produces:
  - `enum class AgentEffort(val wire: String?) { Auto(null), Low("low"), Medium("medium"), High("high"), Max("max") }`
  - `AgentLink.setEffort(effort: String?): Boolean`
  - `AgentSessionHandle.setEffort(effort: String?)`
  - `AgentHub.setEffort(effort: String?, bin: String = activeBin)`
  - `LinkEvent.Telemetry.effortOptions: List<String>? = null`

- [ ] **Step 1: Write failing protocol & hub tests for effort selection**
  - `AcpLink`: given `configOptions` with `id = "thought_level"` and options `low/medium/high`, calling `setEffort("high")` emits JSON-RPC `session/set_config_option` with `configId = "thought_level"`, `value = "high"`.
  - `CodexLink`: `setEffort("high")` includes `"effort": "high"` in `turn/start` params.
  - `ClaudeLink`: `command(resume = "s1", effort = "high")` includes `--effort high --resume s1`.
  - `PiLink`: `setEffort("high")` sends `{ "type": "set_thinking_level", "level": "high" }`.
  - `AgentHub`: `setEffort("high", bin)` updates `tab.effort`, persists across session save/restore, and dispatches to handle.
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Implement `AgentLink`, `AgentHub`, and `AgentDeckView` effort pickers + 15 locale strings**
  - Use spring-animated pill highlight (`MotionSpecs.TabPillSpring`) in both `SessionInspectPopover` and `AgentPickerPopover`.
  - When an ACP agent reports its exact `effortOptions` (e.g. `low`, `medium`, `high`, `xhigh`), render those exact values alongside `Auto`; otherwise offer `Auto / Low / Med / High / Max`.
  - For `ClaudeLink` when an active handle exists and effort changes, cleanly reconnect with `--resume <sessionId> --effort <effort>` on next turn (preserving conversation history without losing messages!).
- [ ] **Step 4: Run unit tests to verify green**

---

### Task 3: Pixel Launcher Folder Bounce & Zero Edge Jitter

**Root Cause (Verified):**
- `Folders.kt:702`: `animateIntOffsetAsState(IntOffset(r.left, r.top))` fights with per-frame `graphicsLayer` `translationX/Y` whenever `geometry` updates on Frame 1 (`DockFolderOverlay` `overlayOrigin` starts at `Offset.Zero` and jumps on `onGloballyPositioned`).
- `Folders.kt:364-374 & 710-735`: Preview icons `0..3` overshoot (`0..1.06f`) while non-preview icons `4+` clamp (`0..1f`) and `morphPath` clips tightly (`0..1.05f`), causing outer icons to visibly jitter/clip along panel edges.

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/Motion.kt` (tune `FolderMorphSpring = spring(dampingRatio = 0.72f, stiffness = 400f)`, `FolderCloseSpring = spring(dampingRatio = 0.90f, stiffness = 480f)`)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/Folders.kt:364-395, 415-585, 695-745`
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt` (or existing `FolderMotionTest` if present)

**Interfaces:**
- Produces: Pure deterministic helpers `folderContainerBounceScale(progress: Float): Float`, `folderPreviewTravel(progress: Float, index: Int, closing: Boolean): Float` (strictly monotonic `[0f, 1f]`, zero edge clipping), `folderItemReveal(progress: Float, index: Int, total: Int, closing: Boolean): Float`.

- [ ] **Step 1: Write failing tests pinning zero edge-overshoot divergence**
  - Assert `folderPreviewTravel` stays strictly in `[0f, 1f]` even when `progress = 1.07f` (spring overshoot).
  - Assert `folderContainerBounceScale(1.06f) > 1f` and `folderContainerBounceScale(1f) == 1f` so the whole container + icon grid bounce in lockstep like Pixel Launcher!
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Refactor `FolderPanel` in `Folders.kt`**
  - Only apply `animateIntOffsetAsState` when `phase == FolderPhase.Open` (during `Opening`/`Closing`, place directly at `IntOffset(r.left, r.top)` with zero competing offset spring!).
  - Apply unified Pixel Launcher container scale bounce around `panelRect.center` when `progress > 1f` (`scale = folderContainerBounceScale(progress)`), expanding the clip path in lockstep so edge icons NEVER clip or jitter!
  - Smooth monotonic travel for preview icons `0..3` from `folderPreviewSlotRect` → grid cells + smooth radial scale/alpha reveal (`0.72f → 1f`) for items `4+`.
- [ ] **Step 4: Run tests to verify green**

---

### Task 4: Dock Folders — Rock-Solid Through IME & Full Regular-Folder Parity

**Root Cause (Verified):**
- `Launcher.kt:261-355`: `PixelDockStrip` sits inside the `.imePadding()` `Column` and uses `.leavesWith(state) { state.agentDeckActive && ime.getBottom(density) > 0 }` (`Launcher.kt:327`), causing Dock folders to vanish when keyboard opens and pop back when keyboard closes.
- `PixelDockStrip.kt:434-510`: `DockFolderOverlay` starts with `overlayOrigin = Offset.Zero` (causing Frame-1 jump), has no long-press app actions menu (`selected` / `actions`), and cannot remove/reorder apps inside dock folders like regular `HomeGrid` folders.

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/Launcher.kt:260-360`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/PixelDockStrip.kt:107-235, 267-513`
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt` (or `PixelDockStripTest.kt`)

**Interfaces:**
- Produces:
  - `removeDockFolderAppJson(rawJson: String, folderIndex: Int, appIndex: Int): String?`
  - `reorderDockFolderAppJson(rawJson: String, folderIndex: Int, fromIndex: Int, toIndex: Int): String?`
  - `DockFoldersState.removeApp(folderIndex: Int, appIndex: Int)` & `DockFoldersState.moveApp(folderIndex: Int, fromIndex: Int, toIndex: Int)`

- [ ] **Step 1: Write failing unit tests for Dock folder JSON mutations & IME stability**
  - Test `removeDockFolderAppJson` removes target app cleanly and drops empty folder cleanly.
  - Test `reorderDockFolderAppJson` reorders apps cleanly and preserves folder name and other folders.
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Decouple Dock from `imePadding()` in `Launcher.kt` & upgrade `DockFolderOverlay` in `PixelDockStrip.kt`**
  - In `Launcher.kt`: place `PixelDockStrip` / `RecentStrip` in a stable bottom layer anchored above `PromptBarHeight + HomeGap + EdgeGap` using `.safePadding()` ONLY (NO `.imePadding()`, NO `ime.getBottom(density) > 0` hide predicate!). Keep `PromptBar` inside the `.imePadding()` overlay so keyboard slides cleanly over the home grid and Dock without hiding/flickering Dock folders — exact same behavior as all home-screen folders!
  - In `PixelDockStrip.kt`:
    - Measure `anchorRect` in root coordinates consistently with `DockFolderOverlay` (avoiding Frame-0/Frame-1 offset jump).
    - Add long-press app selection (`selected` + `EditBar` actions matching `Home.kt`: App Info, Shortcuts, Remove from folder, Move left/right or Uninstall) + smooth tap-outside dismissal.
    - When `dockHost.active` becomes empty after removing last app, close cleanly via `dockHost.dismiss()`.
- [ ] **Step 4: Run tests to verify green**

---

### Task 5: Concept-v7 Goose Petr 3D (16 States + 3D Laptop + Causal B+C Thanos Snap + 2D Tap Swell + Non-Sticky Gold)

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/Goose3DLedSpheres.kt` (split `BeakUpper`/`BeakLower`, add `Goose3DVisualState` classifier covering all 16 working 3D states including 3D Laptop, 3D Calendar, 3D Magnifier, 3D Globe, 3D Lab Flask, 3D Checklist, 3D Gear, 3D Baby-Goose Subagent, 3D Shredder, Think Orbit, Voice Equalizer, 3D Chat Bubble, Ask `?`, Done Confetti, Error Smoke, Sleep `Zzz`; add `ThanosSnapSample`, `sampleThanosSnap`, and full-deck `drawThanosSnapOverlay` with articulated foreground golden hand + 6 Infinity gems + unmistakable finger snap rays/arc + deterministic causal dust motes assembling exact 2D pixels!)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingFrames.kt` (add 2D glowing pixel laptop in `Edit`/`Write`/`Working`, expose `render` grid cleanly for causal 2D pixel target sampling)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingMatrix.kt` (support `activityKind: MascotActivityKind`, `snapActive: Boolean`, `snapElapsedSec: Float`, `snapLitMask: FloatArray?` for causal pixel-by-pixel crystallization flash in the `78dp` square, non-sticky Golden Petr, and expose `internal fun triggerGooseHaptic`)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt` (wire exact v7 gesture map: 2D Tap → `78→108→78dp` swell + combo; 2D Hold → ALWAYS 3D + `FootKnock` TUK-TUK; 3D Tap → `78→156→78dp` + next of 10 temporary easter eggs; 3D Hold & 3D→2D switch → full-deck `ThanosSnapOverlay` + haptic at `0.74s` + golden `✨ ЩЕЛК!` badge + clean `Style.MASCOT_3D = false` on completion; remove sticky `goldenSkin`)
- Modify: all 15 `app/src/main/res/values*/strings_agent_deck.xml` (`goose_snap_word`, `goose_snap_quote`)
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt`

**Interfaces:**
- Produces:
  - `internal enum class Goose3DWorkScene { CodeLaptop, Calendar, SearchLens, WebGlobe, BuildFlask, PlanBoard, WidgetGear, SubtaskMiniGoose, DeleteShred, ThinkOrbit, VoiceEq, ChatBubble, AskQuestion, DoneConfetti, ErrorSmoke, SleepZzz, Idle }`
  - `internal fun resolveGoose3DWorkScene(state: GooseState, activity: MascotActivityKind): Goose3DWorkScene`
  - `internal data class ThanosSnapSample(val flyEase: Float, val handRaise: Float, val pinch: Float, val snapped: Boolean, val snapWhip: Float, val dustWave: Float, val flashAlpha: Float, val done: Boolean)`
  - `internal fun sampleThanosSnap(elapsedSec: Float): ThanosSnapSample`

- [ ] **Step 1: Write failing unit tests for 16 working 3D scenes, Thanos Snap phases, and non-sticky Gold**
  - Test `resolveGoose3DWorkScene` maps every major `(GooseState, MascotActivityKind)` pair cleanly (`Coding -> CodeLaptop`, `Calendar -> Calendar`, `SearchCode -> SearchLens`, `Web -> WebGlobe`, `Testing/Building -> BuildFlask`, `Planning -> PlanBoard`, `Widgets -> WidgetGear`, `Subtask -> SubtaskMiniGoose`, `Delete -> DeleteShred`, `Thinking -> ThinkOrbit`, `Listening/Speaking -> VoiceEq`, `Messages -> ChatBubble`, `Approval/Question -> AskQuestion`, `Done -> DoneConfetti`, `Failed -> ErrorSmoke`, `Sleeping -> SleepZzz`).
  - Test `sampleThanosSnap` timeline: `0.2f` (flying, not snapped), `0.65f` (pinching, not snapped), `0.78f` (`snapped = true`, `snapWhip > 0f`, `flashAlpha > 0f`), `1.35f` (`dustWave > 0.5f`), `2.65f` (`done = true`).
  - Test 2D coding frame (`GooseKingFrames.render(GooseState.Edit, ...)`) draws laptop pixels on right side (`x in 17..21, y in 12..17`).
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Implement `Goose3DLedSpheres.kt`, `GooseKingFrames.kt`, `GooseKingMatrix.kt`, `AgentDeckView.kt`, and 15 locale files**
  - Ensure **zero new comments**, **zero hardcoded strings**, **zero per-frame heap allocations** in `Canvas` draw loops, and **strictly temporary Golden Petr** (`isGold = (egg == GooseEasterEgg.GoldenLegend)`).
  - Precompute the target 2D active pixels once when Thanos Snap starts (`List<ThanosAssemblyPixel>`), launch magnetic dust motes deterministically from dissolving 3D spheres along curved Bezier arcs directly to each `(gx, gy)` cell in the `78dp` square, and ignite each exact 2D pixel with a golden crystallization micro-spark the instant its mote arrives!
- [ ] **Step 4: Run full Gradle CI suite**
  Run:
  ```sh
  env -u HTTP_PROXY -u HTTPS_PROXY -u http_proxy -u https_proxy \
    JAVA_HOME=/Users/19089726/Library/Java/JavaVirtualMachines/corretto-21.jdk/Contents/Home \
    ./gradlew -Porg.gradle.java.installations.paths=/Users/19089726/.gradle/jdks/temurin-17-aarch64/Contents/Home \
    :owl:test :app:checkPlayDebugPermissions :app:testFossDebugUnitTest :owl:owlJar \
    :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug
  ```
  Expected: `BUILD SUCCESSFUL`, exit 0.

---

### Task 6: Deploy & Live Device Verification on Pixel 10 Pro

- [ ] **Step 1: Install APK without uninstalling (`adb install -r`) & verify SHA256**
  Verify `LOCAL_SHA == REMOTE_SHA` (`SHA_MATCH=OK`).
- [ ] **Step 2: Clean cold launch & crash verification**
  `am force-stop dev.omalauncher` → `am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n dev.omalauncher/.MainActivity` → verify live `pidof dev.omalauncher`, `mCurrentFocus` on `MainActivity`, and empty `logcat -b crash`.

## Rollback & Safety Checkpoints

- Each task touches disjoint files/symbols and can be reverted cleanly via `git checkout -- <task-files>` without breaking prior waves.
- No destructive migrations on `style.toml`, `home/dock.json`, or Linux rootfs; every new setting has a backward-compatible default (`agent.effort = "auto"`).
- No commits or pushes are created automatically unless explicitly requested.
