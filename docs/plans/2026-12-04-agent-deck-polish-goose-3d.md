# AgentLink Polish, Separate Bubbles, Domain Emoji Statuses & Goose Petya 3D/States Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task after user approves visual choices. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Polish AgentLink layout (remove unwanted Glance bottom cue, tighten corners, move high-contrast `ГУСЬ ПЕТР` nameplate onto the bottom border of the mascot box, rename default mascot to `Гусь Петр`), never merge separate assistant replies into one bubble, show human-readable emoji+domain statuses (`📅 Читаю календарь`, `💻 Программирую`, ...), and bring Goose Petr to life with state-specific multi-tap reactions and a cinematic full-screen 3D Muse long-press morph flying straight toward the user to knock on the glass + 10 easter eggs.

**Architecture:** Six clean, decoupled changes across `AgentDeckView.kt`, `AgentHub.kt`, `AgentChatBridge.kt`, `GooseKingMatrix.kt`, `GooseKingFrames.kt`, plus a pure unit-tested classifier `MascotActivityClassifier.kt` and a dedicated `Goose3DMuseOverlay.kt` composable triggered on long-press of the mascot.

**Tech Stack:** Kotlin, Jetpack Compose (`Canvas`, `graphicsLayer` 3D camera/rotation, `spring` physics, `SensorManager` gyroscope parallax, `VibrationEffect` knock haptics), Android Resources (all 15 locales), JUnit4 unit tests.

**Visual Concepts:** `research/goose-petya-3d-and-states/index.html`

## Global Constraints

- Zero new code comments (`CommentPolicyTest` strictly enforces `app/src/test/resources/comment-baseline.txt`; lower baseline only if removing existing comments).
- Zero hardcoded user-visible strings (`HardcodedTextTest` — every UI string goes in `res/values*/strings_agent_deck.xml` across all 15 locales; German lowercase & casual `du`).
- Existing installs & persisted transcripts must keep working cleanly without migrations breaking old entries.
- Full CI gate before claiming done: `:owl:test :app:checkPlayDebugPermissions :app:testFossDebugUnitTest :owl:owlJar :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`.

## Review Focus

- Multi-turn agent response with tool calls (`Text -> Step -> Text -> Step -> Text`) must produce separate bubbles live AND after app restart (`hydrateFromTranscript`), while continuous streaming deltas inside one text span stay in one bubble.
- Long-press on Goose Petya must not conflict with quick tap/multi-tap poke combos and must cleanly release gyroscope sensor listeners when dismissed or when the screen pauses.
- `ГУСЬ ПЕТЯ` rim nameplate must stay legible in both Dark and Light themes across all 9 accents and when scrolled chat messages pass directly underneath the floating header.
- Status classifier must never leak raw file paths, shell arguments, or secrets into the mascot status pill — only general domain label + emoji.
- Removing `AmbientCuePill` must leave `SmartspaceProSheet` accessible via long-press / chevron on `CompactGlanceRow` without breaking `GlanceStore`.

---

### Task 1: Remove Glance Bottom Cue & Tighten AgentLink Corners

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt:317-338, 478-565`

- [ ] **Step 1:** Remove `AmbientCuePill` invocation and its `dismissedCue` / `cueKey` / `showCue` state from `AgentDeckView` (and remove the now-unused `AmbientCuePill` composable + unused string keys if not referenced elsewhere).
- [ ] **Step 2:** Tighten the AgentLink deck outer container corners in `AgentDeckView` from `28.dp` to `18.dp` (both `RoundedCornerShape(18.dp)` and `val r = 18.dp.toPx()` in `drawWithContent`), popovers from `22.dp` to `16.dp`, and chat bubbles from `20.dp` to `16.dp` (`5.dp` tail).
- [ ] **Step 3:** Run `:app:testFossDebugUnitTest` to verify `HardcodedTextTest` and `CommentPolicyTest` stay green.

---

### Task 2: High-Contrast `ГУСЬ ПЕТЯ` Nameplate on the Mascot Square Border

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt:1123-1249`

- [ ] **Step 1:** In `CenterGooseCluster`, wrap `GooseKingMatrix` in a `Box(contentAlignment = Alignment.BottomCenter)` with `padding(bottom = 8.dp)` and place the `ГУСЬ ПЕТЯ` nameplate pill directly straddling the bottom border of the dark square housing (`offset(y = 7.dp)`).
- [ ] **Step 2:** Style the nameplate pill with high-contrast dark housing background (`Color(0xFF0D0F14)`), crisp accent border (`scheme.primary.copy(alpha = 0.55f)`), glowing `4.5.dp` accent dot, and bright `#F6F8FC` bold `9.5.sp` text so it never blends into Light/Dark surfaces or scrolled chat bubbles.
- [ ] **Step 3:** Keep the active activity/poke status pill cleanly positioned right below the nameplate when active, and hide only the status pill when idle so `ГУСЬ ПЕТЯ` remains anchored on the rim cleanly.

---

### Task 3: Never Merge Separate Assistant Replies Into One Bubble

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/voice/AgentHub.kt:561-620`
- Modify: `app/src/main/kotlin/dev/omalauncher/voice/AgentChatBridge.kt:118-162`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt:2452-2530`
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt` (and `AgentChatBridge` test)

- [ ] **Step 1: Write failing unit tests** proving:
  1. `onUserPrompt` -> `onText("Проверю календарь")` -> `onStep(...)` -> `onText("Встреча в 14:00")` produces **2 distinct `Role.ASSISTANT` messages** (never concatenated into 1 `Message` or 1 `TextPart`).
  2. Continuous streaming deltas `onText("Привет, ")` -> `onText("мир")` with no intervening step stay in **1** bubble.
  3. Multiple `TextPart`s inside a single hydrated/legacy `Message` render as separate bubble units in `splitAssistantBubbleParts(message)`.
- [ ] **Step 2: Run unit test** and confirm FAIL before implementation.
- [ ] **Step 3: Implement root-cause fix:**
  - In `AgentHub.handleEvents`: flush `t.reply` via `flushReply(t)` when `LinkEvent.Step` or `LinkEvent.Working` arrives and `t.reply.isNotBlank()`, removing the `" " + d.trimStart()` concatenation across tools.
  - In `AgentChatProjection.onText`: if `activeTextId == null` and the current active assistant message already contains a non-blank `TextPart` or `FilePart`, finish/detach `activeAssistantId` and allocate a fresh `Message(nextId("a"), Role.ASSISTANT, ...)` so post-tool text is always a brand-new bubble.
  - In `DeckAssistantBubble`: iterate `bubbleParts` so each non-blank `TextPart` renders in its own `Surface` bubble (`spacedBy(6.dp)`), guaranteeing bubbles are never merged visually even for older sessions.
- [ ] **Step 4: Re-run tests** and verify PASS.

---

### Task 4: Domain-Aware Emoji Activity Statuses (`📅 Читаю календарь`, `💻 Программирую`, ...)

**Files:**
- Create: `app/src/main/kotlin/dev/omalauncher/ui/home/MascotActivityClassifier.kt`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt:1272-1299`
- Modify: `app/src/main/res/values*/strings_agent_deck.xml` (all 15 locales)
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt`

- [ ] **Step 1: Write failing unit tests** for `MascotActivityClassifier.classify(state, lastAct)`:
  - `Act(Verb.Run, "omalauncher calendar ...")` / `Act(Verb.Read, "calendar")` -> `ActivityKind.Calendar` (`📅`)
  - `Act(Verb.Edit, "AgentDeckView.kt")` / `Act(Verb.Write, "main.py")` -> `ActivityKind.Coding` (`💻`)
  - `Act(Verb.Read, "Home.kt")` -> `ActivityKind.ReadingCode` (`🔎`)
  - `Act(Verb.Run, "./gradlew test")` -> `ActivityKind.Testing` (`🧪`)
  - `Act(Verb.SearchWeb, "...")` -> `ActivityKind.WebSearch` (`🌐`)
  - `Act(Verb.Edit, "clock.owl")` -> `ActivityKind.Widget` (`🧩`)
  - `Act(Verb.Run, "git status")` -> `ActivityKind.Git` (`🌿`)
  - `Act(Verb.Run, "omalauncher torch on")` -> `ActivityKind.Phone` (`📱`)
  - `GooseState.Thinking` (no act yet) -> `ActivityKind.Thinking` (`🧠`)
- [ ] **Step 2: Implement `MascotActivityClassifier.kt`** (pure domain classifier, never exposes paths/args) and localized string resources across all 15 `values*` directories.
- [ ] **Step 3: Wire `resolveMascotBanner`** in `AgentDeckView.kt` to pass `tab.gooseState` and `tab.lastAct` into `MascotActivityClassifier` and render `"${activity.emoji} ${stringResource(activity.labelRes)}"`.
- [ ] **Step 4: Re-run unit tests** and verify PASS.

---

### Task 5: Rich State-Specific Multi-Tap Reactions for Goose Petya

**Files:**
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingFrames.kt`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingMatrix.kt`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt`
- Modify: `app/src/main/res/values*/strings_agent_deck.xml` (all 15 locales)
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/GooseKingFramesTest.kt` (or new unit test)

- [ ] **Step 1:** Extend `GooseKingMatrix` poke state from boolean `poked` to `(pokeCombo: Int, pokeSeq: Int)` escalating `1 -> 2 -> 3` on rapid taps within `2.2s`.
- [ ] **Step 2:** Add state-specific pixel props & animations in `GooseKingFrames.render(state, timeSec, pokeElapsedSec, pokeCombo, audioLevel)`:
  - `Off`/`Ready` (sleeping): combo 1 sleepy one-eye peek + `Zzz`, combo 2 tilted crown + loud quack, combo 3 laser-eye mini-revolt.
  - `Thinking`/`Search`/`SearchWeb`: magnifying radar + x2 turbo sweep.
  - `Edit`/`Write`/`Run`: hacker visor + typing sparks.
  - `Ask`/`Question`: ringing pixel bell + scrolls chat to pending approval card.
  - `Done`: crown toss + pixel fireworks + wing celebration.
  - `Failed`: beak smoke puff + protective helmet.
- [ ] **Step 3:** Add matching playful state+combo micro-quotes across all 15 locales and unit tests covering every `(GooseState, combo 1..3)` frame render.

---

### Task 6: Long-Press → 3D Muse Morph, Screen-Knock & 10 Easter Eggs

**Files:**
- Create: `app/src/main/kotlin/dev/omalauncher/ui/home/Goose3DMuseOverlay.kt`
- Create: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseEasterEggs.kt`
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingMatrix.kt` (add `onLongPress` alongside `onPoke`)
- Modify: `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt` (host the 3D overlay on long-press)
- Modify: `app/src/main/res/values*/strings_agent_deck.xml` (all 15 locales for all 10 easter egg lines)
- Test: `app/src/test/kotlin/dev/omalauncher/ui/home/AgentDeckRoutingTest.kt` (shuffle-bag non-repeat + 10/10 discovery tests)

- [ ] **Step 1:** Implement chosen 3D Muse visual direction (A: Clay-Glass 3D, B: Liquid Prism 3D, or C: Nothing Voxel-Depth 3D) with smooth morph spring from `GooseKingMatrix` bounds into centered 3D floating stage + live `SensorManager.TYPE_GAME_ROTATION_VECTOR` parallax (cleanly unregistered in `DisposableEffect`).
- [ ] **Step 2:** Implement `GooseEasterEggs.kt` shuffle-bag selector (cycles through all 10 without back-to-back repeats, tracks discovered count `1..10`, supports tap-for-next while inside 3D overlay) with all 10 distinct 3D animations & synchronized `VibrationEffect` patterns:
  1. **Screen Knock («Тук-тук по стеклу»)** — double-knock lunge, glass ripple rings, micro-shake.
  2. **Face Scanner («Сканер хозяина»)** — 3D visor + top-to-bottom accent laser scan + verdict.
  3. **Crown Juggle («Корона-бумеранг»)** — slow-mo spinning 3D crown caught on beak + spark burst.
  4. **Zero-G Flip («Гравитация сломалась»)** — upside-down floating + gyroscope drift + floating feather dots.
  5. **Rave Mode («Рейв-гусь 128 BPM»)** — neon shades + beat-synced equalizer bars + rhythmic haptic kick.
  6. **Matrix Rain («Котлин-фу»)** — translucent 3D silhouette + falling accent glyph rain + Neo lean-back.
  7. **Glass Smoosh («Уснул на стекле»)** — squished cheek/beak against glass + warm fog breath oval.
  8. **Fake Root Hack («Хакер-терминал»)** — holographic mini-keyboard + frantic wing typing + `sudo pet-goose` lines.
  9. **Bubble Pop («Мыльные пузыри»)** — blows iridescent 3D bubbles upward; user can tap each bubble to pop it with crisp haptic click.
  10. **Golden Legendary («Золотой Петя»)** — full liquid-gold 3D shader/gradient + confetti explosion across stage (`10/10`).
- [ ] **Step 3:** Tap outside / swipe / Back morphs cleanly back into the 2D LED square with zero leaked sensors or coroutines.
- [ ] **Step 4:** Run full CI (`:owl:test :app:checkPlayDebugPermissions :app:testFossDebugUnitTest :owl:owlJar :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`), install APK on Pixel 10 Pro, verify SHA256 + live cold start with zero crashes.
