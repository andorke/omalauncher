# Tasks

## 1. Кадровый коалесер стриминга и атомарная проекция

- [x] 1.1 Добавить `DeckStreamCoalescer` (~33 мс окно с мгновенным сбросом на структурных событиях) в `app/src/main/kotlin/dev/omalauncher/voice/AgentHub.kt` и объединить двойную запись `state` в `AgentChatProjection.onText` (`app/src/main/kotlin/dev/omalauncher/voice/AgentChatBridge.kt`)
- [x] 1.2 Создать `app/src/main/kotlin/dev/omalauncher/ui/home/DeckFeedProjector.kt` с `@Immutable sealed interface DeckFeedItem` и инкрементальным кэшированием слайсов по `msg.id` (сохраняя `===` для неизменившейся истории) и строковой нормализацией ключей изображений без `File.canonicalPath` на UI-потоке

## 2. Стабильность Compose, `bubbleLongPress` и детерминированный скролл

- [x] 2.1 Расширить `app/compose-stability.conf` внешними неизменяемыми моделями (`dev.ai.elements.core.model.*`, `InputRequest`, `ChatStatus`), пометить `@Immutable` локальные модели (`PlanStep`, `DeckTurnLogEntry`, `OpenUiBlockKey`, `DeckImageItem`, `DeckRenderBlock`), вынести `deckCoords`/`deckSize` из `MutableState` корня и починить `bubbleLongPress` через `rememberUpdatedState`
- [x] 2.2 Создать `app/src/main/kotlin/dev/omalauncher/ui/home/DeckScrollController.kt` с явным конечным автоматом `PinnedToBottom / UserBrowsing / ReturningToBottom`, мягкой доводкой без `Int.MAX_VALUE / 2`, защитой скролла пользователя и синхронизацией IME

## 3. Заморозка Markdown, медиа и 120 FPS GPU-анимации

- [x] 3.1 Добавить `splitFrozenMarkdownPrefix(markdown)` в `app/src/main/kotlin/dev/omalauncher/ui/home/DeckMedia.kt`, убрать `shadowElevation` в `DeckImageFrame` и починить ключ `rememberSaveable(first.source)` в `DeckImagePeekCarousel`
- [x] 3.2 Перевести `CleanConversation`, `DeckAssistantBubble`, `DeckTurnHeaderPill` и `AgentTabFeed` в `app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt` на `DeckFeedProjector`, `DeckFeedActions`, `DeckScrollController`, префиксную заморозку Markdown и единые GPU-анимации `DeckOpenUiMotion` (убрать `animateContentSize` с `DeckTurnHeaderPill` и уважать `Reduced Motion`)

## 4. Тесты и CI-проверки

- [x] 4.1 Создать `app/src/test/kotlin/dev/omalauncher/ui/home/DeckFeedStabilityTest.kt`: тесты на `DeckStreamCoalescer`, `DeckFeedProjector` (0 пересборок истории при стриме), `DeckScrollController` (FSM: палец вверх не перебивается стримом, возврат к низу, IME), `splitFrozenMarkdownPrefix` и Recomposer-тест изоляции рекомпозиций пузырей
- [x] 4.2 Прогнать проверки из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (включая `CommentPolicyTest`, `HardcodedTextTest`, `AgentDeckRoutingTest`, `AgentChatBridgeTest`, `DeckOpenUiTest` и `DeckFeedStabilityTest`)
