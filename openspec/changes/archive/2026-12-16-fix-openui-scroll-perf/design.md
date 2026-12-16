# Design

## Context

См. `proposal.md` (Why) и `specs/agent-deck-feed/spec.md`. В `AgentDeck` лента чата построена на `LazyColumn(reverseLayout = true)` с проекцией `DeckFeedProjector` и кэшированием срезов сообщений. При пролистывании элементов Compose утилизирует ушедшие за viewport композиции и пересоздаёт входящие.

## Goals / Non-Goals

**Goals:**
- Исключить повторный парсинг OpenUI DSL, повторную десериализацию `savedStateJson` и синхронный Binder IPC `Settings.Global` на горячем пути скролла `LazyColumn`.
- Устранить перезапуск входных анимаций графиков, 120 FPS рекомпозицию `ProgressStepper`, layout→recompose петлю `OpenUiSlidingTabBar`, `Modifier.composed` в `openUiPressable`, аллокации `Path`/`PathMeasure` в draw-фазе и избыточные idle-анимации контролов.
- Выделить OpenUI-блоки в отдельные айтемы `LazyColumn` с собственным `contentType`, сохранив ключи и поведение чисто текстовых сообщений (`a-<msgId>`).
- Сохранить все интерактивные M3 Expressive анимации при тапах пользователя, гранулярную рекомпозицию OpenUI-переменных и полную функциональность действий (`@ToAssistant`, `@OpenUrl`, `@Collapse`, `@RunPhone`, `pendingConfirm`, long-press меню).

**Non-Goals:**
- Изменение синтаксиса OpenUI Lang, каталога из 25 компонентов/моделей или промпта `OPENUI_DECK_PROMPT`.
- Изменение формата хранения транскриптов, состояния OpenUI в `AgentChatProjection`, языка OWL, разрешений или rootfs (миграции данных/установок не требуются).

## Decisions

### 1. Ограниченный LRU-пул `OpenUISession` на уровне ленты (`OpenUiSessionPool`)
- **Решение:** Ввести `@Stable internal class OpenUiSessionPool(maxEntries = 24)` в `DeckOpenUiRenderer.kt`, создаваемый на вкладку внутри `CleanConversation` (с очисткой в `DisposableEffect` и отсечением удалённых `messageId` при очистке/смене сессии). Пул хранит `OpenUISession` + mutable-контейнер актуальных коллбеков (`EntryCallbacks`) + кэш последних ошибок `lastErrors`. Виджет подключается через `OpenUIView(session = entry.session, modifier = ...)`, у которого `SessionView.onDispose` лишь уменьшает счётчик `views` и не вызывает `lastViewLeft()`. При повторном скролле `session.update(source, isStreaming)` на неизменном `source`/`isStreaming` завершается за O(1) без репарсинга.
- **Пользовательские действия (`@Collapse`, `@RunPhone`):** Конструктор `OpenUISession` маршрутизирует `ActionStep.Custom` в `onAction` как `OpenUIActionEvent.Custom(name, params, ...)`. В `DeckOpenUiActions` добавляется декодирование `OpenUIActionEvent.Custom` в `Collapse` и `RunPhone` (по имени и полям `OpenUIObject`), что снимает зависимость от `openUIActions {}` при каждом ремаунте и проверяется тестом.
- **Альтернатива:** Держать `OpenUIView(source, ...)` с `rememberOpenUISession` в каждом айтеме — отвергнуто, т.к. `LazyColumn` вызывает `onDispose` у `rememberSession` при выходе айтема за экран и уничтожает сессию.

### 2. Разделение OpenUI-блоков в `DeckFeedProjector` (`DeckFeedItem.OpenUiCard`)
- **Решение:** В `DeckFeedProjector.buildAssistantSlice` при наличии `DeckRenderBlock.OpenUi` разбивать последовательность `renderBlocks` так, чтобы каждый OpenUI-блок становился отдельным `DeckFeedItem.OpenUiCard` (`key = "oui-${msg.id}-${block.blockIndex}"`, `contentType = "assistant-openui"`), а смежные Markdown/Images/docFiles/approvals оставались в `DeckFeedItem.AssistantBubble` (`contentType = "assistant"`). Для обычных ответов без OpenUI структура и ключ `"a-${msg.id}"` не меняются вообще.
- **Стабильность:** `AssistantBubbleShape` выносится в файловую константу; коллбеки `onSaveState`/`onCollapse`/`onExpand` запоминаются по `blockKey` и `chatProjection` (или передаются через стабильный `DeckFeedActions`/коллбек-интерфейс).
- **Альтернатива:** Оставить OpenUI внутри `AssistantBubble` и лишь менять `contentType` — отвергнуто, т.к. сообщение с длинным Markdown + OpenUI всё равно пришлось бы собирать и измерять за один кадр.

### 3. Одноразовый учёт входных анимаций (`OpenUiRevealRegistry`) и draw-phase графики
- **Решение:** Хранить `OpenUiRevealRegistry` (множество уже показанных ключей, очищаемое вместе с `OpenUiSessionPool`) и передавать через `LocalOpenUiRevealRegistry` + `LocalOpenUiBlockKey`.
  - `BarChart`: при первом показе запускает один `Animatable(0f -> 1f)` и масштабирует высоту всех столбцов внутри `Canvas` (без `revealedCount`-цикла и `N` `animateDpAsState` relayout'ов); при повторном скролле сразу стартует с `1f`.
  - `Sparkline`: при первом показе анимирует `drawProgress` `0f -> 1f`, при повторном скролле сразу `1f`; вся геометрия (`coords`, `linePath`, `areaPath`, `PathEffect`, `Stroke`, переиспользуемый `Path`/`PathMeasure`) кэшируется в `Modifier.drawWithCache`, а при `progress >= 0.999f` `linePath` рисуется напрямую без `PathMeasure`.
  - `OpenUiCheckGlyph`, `OpenUiChevronGlyph`, `OpenUiStatusShape`, `OpenUiToneIcon`: переводятся на `Modifier.drawWithCache` с кэшированием `Path` и fast-path без `PathMeasure` при `progress >= 0.999f`.
- **Альтернатива:** Полностью отключить входные анимации — отвергнуто, чтобы сохранить выразительность при первом появлении ответа.

### 4. `ModifierNodeElement` для `openUiPressable` и ленивые анимации контролов
- **Решение:**
  - Заменить `Modifier.composed` в `Modifier.openUiPressable` на `ModifierNodeElement<OpenUiPressNode>` (`DrawModifierNode` + `CompositionLocalConsumerModifierNode`): коллекция `interactionSource.interactions` лениво создаёт `Animatable(1f)` только при реальном `PressInteraction.Press`, а в покое (`scale == 1f`) вызывает `drawContent()` без `graphicsLayer` и без рекомпозиций.
  - Убрать дублирующий `collectIsPressedAsState()` и `animateDpAsState(cornerRadius)` в `ActionButton` (статическая форма `RoundedCornerShape(11.dp)` + пружинный scale от `openUiPressable`).
  - Ввести легковесные хелперы `rememberLazyAnimatedColor` / `rememberLazyAnimatedFloat` / `rememberLazyAnimatedDp`: пока значение равно начальному при маунте, возвращают его напрямую без аллокации `Animatable`/`Channel`/`LaunchedEffect`; при первом изменении значения стартуют `Animatable(initial)` и плавно анимируют к `target` тем же spring-токеном. Применить в `ChipGroup`, `SwitchRow`, `CheckRow`, `OptionCard`, `BarChart`, `ShareBar`, `ProgressStepper`, `DeckOpenUiBubble`, `OpenUiSlidingTabBar`, `OpenUiChevronGlyph`.
  - В `DeckOpenUiBubble` и `OpenUiOdometerText` / `BarChart` / `TabPanel` оборачивать в `AnimatedContent` / `animateContentSize` только после того, как состояние реально переключилось в этой композиции (на холодном скролле — прямой рендер без `Transition` и `SizeAnimationModifier`).
  - В `ProgressStepper` вынести пульсирующую точку в отдельный `@Composable private fun ActiveStepPulseDot`, запускать `rememberInfiniteTransition` только для активного шага при `!reduced` и читать `.value` строго внутри `graphicsLayer {}`.
  - В `OpenUiSlidingTabBar` удалить `onGloballyPositioned` + `mutableStateMapOf` и считать позицию/ширину равных `weight(1f)` слотов напрямую из `size.width` в `drawBehind`.

## Risks / Trade-offs

- **Риск:** Утечка памяти или устаревшие коллбеки в `OpenUiSessionPool` при долгой сессии или смене режима подтверждений (`approvalMode`).
  → **Смягчение:** Ограничить пул LRU-лимитом (24 сессии) с вызовом `deactivate()` при вытеснении/прунинге/dispose, обновлять mutable-холдер коллбеков и `approvalMode` на каждом attach через `SideEffect`.
- **Риск:** Несоответствие декодирования позиционных/именованных аргументов в `OpenUIActionEvent.Custom` для `@Collapse` / `@RunPhone`.
  → **Смягчение:** Покрыть юнит-тестами реальный парсинг и срабатывание `@Collapse(...)` и `@RunPhone(...)` через `OpenUISession` с `DeckOpenUiLibrary`.
- **Риск:** Задержка или визуальный скачок при первом тапе на контрол с ленивой анимацией (`rememberLazyAnimated*`).
  → **Смягчение:** При переходе `engaged: false -> true` инициализировать `Animatable(initial)` именно старым значением и запускать `animateTo(target, spec)` из `LaunchedEffect(target)`, так что первый кадр перехода начинается плавно из исходного состояния.
- **Риск:** Нарушение политики комментариев (`CommentPolicyTest`).
  → **Смягчение:** Не добавлять поясняющих комментариев в код и прогнать `CommentPolicyTest`.

## Migration Plan

Изменения касаются только runtime-рендеринга UI в памяти. Существующие транскрипты, `openUiStates`, `openUiCollapsed` и формат `openui`-блоков полностью совместимы; миграция данных и откат сохранённого состояния не требуются.
