# Design

## Context

`CleanConversation` в `AgentDeckView.kt` сейчас строит элементы `LazyColumn` императивно прямо внутри `LazyListScope`, читает нестабильные типы `ChatState` / `Message` и вызывает `listState.scrollToItem(lastIdx, Int.MAX_VALUE / 2)` в `LaunchedEffect(tailKey)` поверх `StickToBottomState`. При быстром стриминге это создаёт десятки пересборок всей истории в секунду, конкуренцию за позицию скролла и лишние рекомпозиции.

## Goals / Non-Goals

**Goals:**
- Снизить частоту обновлений UI при стриминге через 33 мс коалесер `DeckStreamCoalescer` и один атомарный коммит в `AgentChatProjection.onText`.
- Перевести `LazyColumn` на плоский кэшированный список `@Immutable sealed interface DeckFeedItem` из `DeckFeedProjector`, где исторические элементы сохраняют равенство по ссылке (`===`).
- Заменить конфликтный автоскролл на явный `DeckScrollController` (`PinnedToBottom` / `UserBrowsing` / `ReturningToBottom`) с точной доводкой `scrollBy` после layout и чистой работой с IME.
- Замораживать завершённый Markdown-префикс во время стрима, кэшировать канонические ключи изображений без `File.canonicalPath` на Main Thread и починить `bubbleLongPress`.
- Унифицировать плавные GPU-анимации ленты через `DeckOpenUiMotion` и `Reduced Motion`.

**Non-Goals:**
- Не менять публичные сигнатуры вспомогательных функций, покрытых существующими тестами (`computeNextImeVisualShiftPx`, `resolveAssistantSlot`, `resolveTurnHeaderMode`, `selectVisibleChronologyRange`, `AgentChatProjection.onText`).
- Не менять формат хранения истории (`VoiceSession.Entry`), `:owl` и `app/play-permissions.txt`.

## Decisions

### 1. Кадровый коалесер стрима (`AgentHub.kt` + `AgentChatBridge.kt`)
- В `AgentHub` заводится лёгкий `DeckStreamCoalescer` на вкладку (или per-tab `StringBuilder` + `Job` с окном `33L` мс): `LinkEvent.Text` накапливает дельты в буфер и сбрасывает в `t.chat.onText(batched)` не чаще раза в 33 мс; любые структурные события (`Working`, `Step`, `StepUpdate`, `PlanUpdate`, `Ask`, `Question`, `Image`, `Done`, `Failed`, `Cancel`, `Reset`) сначала синхронно вызывают `flushText(t)`.
- В `AgentChatProjection.onText(chunk)` объединяются обе записи `state` в один вызов `reduceActive(ChatEvent.TextDelta(tid, chunk), now, status = ChatStatus.STREAMING, clearError = true)` — ровно 1 Snapshot-инвалидация на батч.

### 2. Иммутабельная проекция ленты (`DeckFeedProjector.kt`)
- `@Immutable sealed interface DeckFeedItem` (`key: String`, `contentType: String`):
  - `UserTurn`, `SystemNote`, `TurnHeader`, `ToolsMore`, `ToolsLess`, `ToolStep`, `InterimNote`, `WorkflowPlan`, `AssistantBubble`, `TrailingThinking`, `InputPrompt`, `ErrorBanner`.
- `DeckFeedProjector` хранит кэш последних построенных `MessageSlice` по `msg.id` (ключ инвалидации: `msg === prevMsg && plan === prevPlan && chronology === prevChronology && durationMs == prevDuration && isLastAssistant == prevIsLast && tabBusy == prevTabBusy && groupOpen == prevGroupOpen && showAll == prevShowAll && planExpanded == prevPlanExpanded && openToolCards == prevOpenToolCards`).
- Когда стримится последнее сообщение, все предыдущие сообщения возвращают готовые кэшированные `List<DeckFeedItem>` за `O(1)` без аллокаций и фильтрации `ToolPart`!
- `DeckRenderBlock` и `DeckImageItem` помечаются `@Immutable`; канонический ключ картинки вычисляется строковой нормализацией (`Uri`/путь) без блокирующего `File.canonicalPath` на UI-потоке.

### 3. Детерминированный `DeckScrollController` (`DeckScrollController.kt`)
- `enum class DeckScrollMode { PinnedToBottom, UserBrowsing, ReturningToBottom }`.
- `NestedScrollConnection` отслеживает `NestedScrollSource.UserInput`:
  - любое заметное движение пальца вверх (`available.y > 0f`) мгновенно переводит `mode = UserBrowsing` и отменяет активный авто-скролл;
  - движение вниз до самого конца (`!listState.canScrollForward`) возвращает `mode = PinnedToBottom`.
- Пиннинг к низу выполняется через `LaunchedEffect` на `snapshotFlow` (после измерения нового контента) и делает мягкую точную доводку `listState.scrollBy(remainingPx)` (или `scrollToItem(lastIdx, lastItemBottomOffset)` только при появлении нового элемента), не используя `Int.MAX_VALUE / 2` и не конфликтуя с внешним `StickToBottomState`.
- Визуальный сдвиг под IME (`imeOverlapPx`) хранится в `@Stable` контроллере и обновляется синхронно без гонки с `userScrollTracker`, сохраняя функцию `computeNextImeVisualShiftPx` для обратной совместимости тестов.

### 4. Префиксная заморозка Markdown (`DeckMedia.kt` + `AgentDeckView.kt`)
- Pure-функция `splitFrozenMarkdownPrefix(markdown: String): Pair<List<String>, String>` делит длинный стримящийся Markdown по двойному переносу строки `\n\n` **вне** незакрытых code-fence (` ``` ` / `~~~`), отдавая завершённые верхние блоки (`frozenBlocks`) и один живой хвост (`liveTail`).
- `DeckAssistantBubble` рендерит каждый замороженный блок под `key(message.id, blockIdx, partIdx)` с `streaming = false` (кэшируется и пропускается Compose), а `liveTail` — с `streaming = true`.

### 5. Skippability, `bubbleLongPress` и GPU-анимации
- В `app/compose-stability.conf` добавляются `dev.ai.elements.core.model.*`, `dev.ai.elements.core.chat.InputRequest`, `dev.ai.elements.core.chat.ChatStatus`.
- `@Stable class DeckFeedActions(...)` объединяет коллбэки ленты без пересоздания лямбд.
- `deckCoords` и `deckSize` в `AgentDeck` выносятся в не-наблюдаемый `DeckLayoutAnchor` holder (0 рекомпозиций корня на ресайз/IME).
- `bubbleLongPress` использует `val latestOnLongPress by rememberUpdatedState(onLongPress)`.
- `DeckTurnHeaderPill` убирает `animateContentSize` (фиксированная высота `28.dp`, плавный GPU crossfade через `DeckOpenUiMotion.effectsFast`).
- `DeckImageFrame` заменяет `shadowElevation = 4.dp` на чистую тональную рамку, а `DeckImagePeekCarousel` добавляет ключ `rememberSaveable(first.source)`.
- Анимация появления новых элементов ленты использует `DeckOpenUiMotion` и уважает `LocalOpenUiReducedMotion`.

## Risks / Trade-offs

- **Задержка 33 мс при коалесинге текста:** 33 мс меньше 2 кадров на 60 Гц и визуально воспринимается как мгновенная печать; при любом нетекстовом событии (`Step`, `Done`, `Ask`) буфер сбрасывается за 0 мс, так что порядок событий в хронологии никогда не нарушается.
- **Префиксная заморозка Markdown при ссылочных сносках `[1]`:** сноски (`citations = sources`) передаются и в замороженные блоки, и при завершении стрима (`streaming == false`) блок рендерится целиком в едином `MarkdownContent`, сохраняя 100% точность разметки (таблицы/списки/цитаты).
