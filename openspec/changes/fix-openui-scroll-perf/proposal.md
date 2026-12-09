# Proposal

## Why

При пролистывании истории в `AgentDeck` лента заметно пролагивает на сообщениях с OpenUI-виджетами. Аудит пайплайна `DeckOpenUiRenderer` / `DeckOpenUiComponents*` / `DeckOpenUiMotion` / `DeckFeedProjector` и `com.openui:openui-compose:1.3.0` выявил 6 прямых причин:
1. На каждый вход виджета в viewport создаётся новый `OpenUISession`, который синхронно на главном потоке заново парсит DSL-исходник, вычисляет AST и разбирает `savedStateJson` (при выходе из viewport `OpenUIView` уничтожает сессию).
2. `DeckOpenUiBubble` на каждый скролл-вход делает синхронный Binder IPC `Settings.Global.getFloat` вместо чтения `LocalOpenUiReducedMotion.current`.
3. Входные анимации `BarChart` и `Sparkline` перезапускаются при каждом пролистывании (вызывая relayout столбцов и пересчёт 3 `Path` + `PathMeasure` на кадр), `OpenUiSlidingTabBar` запускает layout→state→recompose цикл через `onGloballyPositioned`, а `ProgressStepper` читает `rememberInfiniteTransition` в теле композиции и перекомпозирует весь виджет с `IntrinsicSize.Min` на 120 FPS.
4. `Modifier.openUiPressable` реализован через устаревший `Modifier.composed` (17 мест) с постоянной корутиной `collectIsPressedAsState`, `animateFloatAsState` и `graphicsLayer`; `ActionButton` дублирует `collectIsPressedAsState` дважды; контролы (`ChipGroup`, `SwitchRow`, `CheckRow`, `OptionCard`, `DeckOpenUiBubble`, `OpenUiOdometerText`) аллоцируют десятки idle-анимаций и `AnimatedContent` в покое.
5. Векторные глифы (`OpenUiCheckGlyph`, `OpenUiChevronGlyph`, `OpenUiStatusShape`, `OpenUiToneIcon`) и `Sparkline` аллоцируют нативные `Path`/`PathMeasure`/`Brush`/`PathEffect` прямо внутри `Canvas`-отрисовки.
6. `DeckFeedProjector` склеивает Markdown и OpenUI в один айтем `AssistantBubble` с общим `contentType = "assistant"`, срывая переиспользование слотов `LazyColumn` и заставляя собирать текст + виджет в один кадр.

Ожидаемое поведение: пролистывание ленты с любыми OpenUI-виджетами происходит плавно без повторного парсинга, Binder IPC, перезапуска входных анимаций и 120 FPS рекомпозиций, при этом интерактивные анимации при реальных тапах пользователя и гранулярная рекомпозиция контролов сохраняются полностью.

Границы изменения: только рендеринг, кэширование сессий и композиция ленты/OpenUI в `app/src/main/kotlin/dev/omalauncher/ui/home/` и связанные юнит-тесты; без изменений языка OpenUI/OWL, `Compiler.LEVEL`, сохранённого формата транскриптов, разрешений и rootfs.

## What Changes

- Хостить ограниченный LRU-пул `OpenUISession` на уровне ленты вкладки и подключать виджеты через `OpenUIView(session, modifier)` с декодированием `@Collapse`/`@RunPhone` без уничтожения и репарсинга сессии при скролле.
- Убрать синхронный `Settings.Global` IPC из `DeckOpenUiBubble`, используя уже прокинутый `LocalOpenUiReducedMotion.current`.
- Выделить OpenUI-блоки в самостоятельные айтемы `LazyColumn` (`DeckFeedItem.OpenUiCard` с отдельным `contentType = "assistant-openui"`) и стабилизировать общие объекты/коллбеки рендера пузырей.
- Заменить `Modifier.openUiPressable` на легковесный `ModifierNodeElement` без `Modifier.composed`, без idle-корутин/слоёв и убрать дублирование `collectIsPressedAsState` в `ActionButton`.
- Сделать входные анимации `BarChart` и `Sparkline` одноразовыми на блок (`OpenUiRevealRegistry`), перенести отрисовку графиков и векторных глифов на `drawWithCache` без per-frame аллокаций `Path`/`PathMeasure`, убрать `onGloballyPositioned`-цикл в `OpenUiSlidingTabBar`, изолировать пульсацию `ProgressStepper` в `graphicsLayer` активной точки и лениво активировать анимации переходов контролов (`ChipGroup`, `SwitchRow`, `CheckRow`, `OptionCard`, `OpenUiOdometerText`, `DeckOpenUiBubble`) только после реального изменения значения.

## Capabilities

### New Capabilities

### Modified Capabilities
- `agent-deck-feed`: добавить требования плавного скролла OpenUI-виджетов без повторного парсинга и повторных входных анимаций при пролистывании истории, с раздельными слотами ленты и сохранением интерактивной анимации на тапы.

## Impact

- Затронутый код:
  - `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiRenderer.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiActions.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiMotion.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiComponents.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiComponentsV2.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/DeckFeedProjector.kt`
  - `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt`
- Тесты:
  - `app/src/test/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiTest.kt`
  - `app/src/test/kotlin/dev/omalauncher/ui/home/DeckFeedStabilityTest.kt`
- Существующие данные/транскрипты/UI-строки/разрешения/OWL не меняются.
