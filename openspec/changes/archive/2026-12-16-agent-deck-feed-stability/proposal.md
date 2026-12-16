# Proposal

## Why

Аудит пайплайна ленты `AgentDeck` выявил пять конкретных источников рывков, подвисаний и срывов скролла в живом чате:

1. **Шторм рекомпозиций при стриминге:** каждый `LinkEvent.Text` в `AgentHub` синхронно вызывает `AgentChatProjection.onText(...)` (40–100+ раз/сек) без кадрового батчинга, делает две отдельные записи в `ChatState`, и заставляет `LazyColumn` пересобирать и фильтровать всю историю сообщений `O(N)` на каждый токен.
2. **Конфликт автоскролла и клавиатуры:** `LaunchedEffect(tailKey)` в `AgentDeckView` перезапускается на каждый символ и дёргает `listState.scrollToItem(lastIdx, Int.MAX_VALUE / 2)` в обход `StickToBottomState.selfScrolling`, а draw-фаза `.graphicsLayer` мутирует `shiftState[0]` одновременно с `userScrollTracker`.
3. **Тяжёлый парсинг и дисковые вызовы на Main Thread:** `DeckAssistantBubble` при каждом новом токене заново прогоняет regex-парсер и вызывает `File.canonicalPath` на UI-потоке, перепарсивая весь растущий ответ с начала вместо заморозки готовых абзацев.
4. **Нестабильные типы и лишние рекомпозиции:** внешние неизменяемые модели `ai-elements` не объявлены в `app/compose-stability.conf`, в `LazyColumn` создаются свежие лямбды на каждый рендер, а `deckCoords`/`deckSize` в корне `AgentDeck` хранятся в `MutableState`.
5. **Точечные баги UX и конфликты анимаций:** `bubbleLongPress` захватывает устаревший `Message` без `rememberUpdatedState`, `DeckTurnHeaderPill` совмещает `animateItem` с `animateContentSize`, `DeckImageFrame` держит дорогой `shadowElevation` в скролле, а `DeckImagePeekCarousel` теряет ключ `rememberSaveable`.

## What Changes

1. Ввести кадровый коалесер стриминга текста (`DeckStreamCoalescer`, окно ~33 мс с мгновенным сбросом на событиях шагов/вопросов/завершения) и атомарный `AgentChatProjection.onText` (1 запись в `ChatState` вместо 2).
2. Вынести построение плоской модели ленты из тела `LazyColumn` в кэширующий проектор (`DeckFeedProjector.kt`) с `@Immutable sealed interface DeckFeedItem` и кэшем нормализованных путей изображений (0 `File.canonicalPath` на UI-потоке).
3. Внедрить детерминированный `DeckScrollController` (`DeckScrollController.kt`) с конечным автоматом `PinnedToBottom / UserBrowsing / ReturningToBottom`, мягкой доводкой после measure/layout без `Int.MAX_VALUE / 2`, жёсткой защитой позиции чтения пользователя и чистой синхронизацией IME.
4. Добавить префиксную заморозку растущего Markdown (`splitFrozenMarkdownPrefix`) в `DeckAssistantBubble`, чтобы завершённые абзацы/code-блоки выше не перепарсивались и не перерисовывались во время стрима хвоста.
5. Обеспечить skippability Compose: расширить `app/compose-stability.conf`, ввести `@Stable class DeckFeedActions`, убрать `deckCoords`/`deckSize` из `MutableState` корня, починить `bubbleLongPress` через `rememberUpdatedState`, убрать `animateContentSize` из `DeckTurnHeaderPill` и `shadowElevation` из `DeckImageFrame`, унифицировать GPU-анимации ленты с `DeckOpenUiMotion` и `Reduced Motion`.
6. Покрыть всё тестами (`DeckScrollControllerTest`, `DeckFeedStabilityTest`) и прогнать полный CI-набор.

## Capabilities

### New Capabilities
- `agent-deck-feed-stability`: кадровый коалесинг стриминга, иммутабельная проекция элементов ленты, детерминированный контроллер автоскролла, префиксная заморозка Markdown и 120 FPS GPU-анимации без лишних рекомпозиций.

### Modified Capabilities
- `agent-deck-feed`: усиление требований к стабильности скролла при стриме/клавиатуре, изоляции рекомпозиций исторических сообщений и плавности анимаций.

## Impact

- Затронутые файлы: `app/compose-stability.conf`, `app/src/main/kotlin/dev/omalauncher/voice/AgentHub.kt`, `app/src/main/kotlin/dev/omalauncher/voice/AgentChatBridge.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/DeckFeedProjector.kt` [new], `app/src/main/kotlin/dev/omalauncher/ui/home/DeckScrollController.kt` [new], `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/DeckMedia.kt`, `app/src/test/kotlin/dev/omalauncher/ui/home/DeckFeedStabilityTest.kt` [new].
- Не затрагиваются: `:owl`, `Compiler.LEVEL`, `app/play-permissions.txt`, формат транскрипта и сохранённых данных пользователей.
