# Tasks

## 1. Пул сессий OpenUI и отказ от Binder IPC на скролле

- [x] 1.1 Добавить в `DeckOpenUiActions.kt` декодирование пользовательских действий `@Collapse` и `@RunPhone` из `OpenUIActionEvent.Custom` и покрыть тестом в `DeckOpenUiTest.kt`
- [x] 1.2 Реализовать ограниченный LRU-пул `OpenUiSessionPool` и `OpenUiRevealRegistry` в `DeckOpenUiRenderer.kt`, перевести `DeckOpenUiBubble` на `OpenUIView(session)` и `LocalOpenUiReducedMotion.current` без `isSystemReducedMotion(context)`, сделать оболочку `AnimatedContent`/`animateContentSize`/`animateColorAsState` ленивой до реального переключения состояния и проверить в `DeckOpenUiTest.kt`, что повторный attach/detach не перепарсивает сессию и сохраняет состояние

## 2. Разделение OpenUI-слотов в ленте `LazyColumn`

- [x] 2.1 Добавить `DeckFeedItem.OpenUiCard` (`contentType = "assistant-openui"`) в `DeckFeedProjector.kt` с сохранением ключа `a-<msgId>` для ответов без OpenUI, подключить пул сессий, `OpenUiRevealRegistry`, константный `AssistantBubbleShape` и стабильные коллбеки в `AgentDeckView.kt`, и проверить тестом в `DeckFeedStabilityTest.kt`

## 3. Оптимизация анимаций, модификаторов и `Canvas`-отрисовки OpenUI

- [x] 3.1 Переписать `Modifier.openUiPressable` в `DeckOpenUiMotion.kt` на `ModifierNodeElement` без `Modifier.composed`, перевести `OpenUiCheckGlyph`, `OpenUiChevronGlyph`, `OpenUiStatusShape`, `OpenUiToneIcon` на `drawWithCache`, убрать `onGloballyPositioned`-цикл в `OpenUiSlidingTabBar`, добавить ленивые хелперы анимации и ленивый `OpenUiOdometerText`
- [x] 3.2 Обновить `DeckOpenUiComponents.kt` и `DeckOpenUiComponentsV2.kt`: одноразовая draw-phase анимация входа `BarChart` и `Sparkline` через `OpenUiRevealRegistry` + `drawWithCache` без per-frame аллокаций `Path`/`PathMeasure`, изоляция пульсации `ProgressStepper` в `ActiveStepPulseDot` (`graphicsLayer`), удаление дубля `collectIsPressedAsState`/`animateDpAsState` в `ActionButton` и ленивые анимации для `ChipGroup`, `SwitchRow`, `CheckRow`, `OptionCard`, `ShareBar`, `TabPanel`; добавить регрессионный тест отсутствия рекомпозиции `ProgressStepper` и сохранения гранулярности в `DeckOpenUiTest.kt`

## 4. Итоговая верификация

- [x] 4.1 Прогнать `:owl:test`, `:owl:owlJar`, `:app:assembleFossDebug`, `:app:lintFossDebug`, `:app:lintPlayDebug` и юнит-тесты (`DeckOpenUiTest`, `DeckFeedStabilityTest`, `AgentDeckRoutingTest`, `CommentPolicyTest`, `HardcodedTextTest`) в worktree и убедиться в отсутствии ошибок
