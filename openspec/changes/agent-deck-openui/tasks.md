# Tasks

## 1. Зависимости и интеграция OpenUI Compose в Gradle

- [x] 1.1 Добавить версии и артефакты `com.openui:openui-compose:1.3.0` и `com.openui:openui-ksp:1.3.0` (и Gradle-плагин `com.openui` `1.3.0` либо `com.google.devtools.ksp` `2.3.14` при конфликте с productFlavors) в `gradle/libs.versions.toml` и `app/build.gradle.kts`
- [x] 1.2 Проверить, что KSP-генерация компонентов работает в обоих вариантах сборки (`fossDebug` и `playDebug`), не добавляет разрешений в `app/play-permissions.txt` и проходит `CommentPolicyTest` (все новые Kotlin-файлы без KDoc и комментариев)

## 2. Разбор блоков `openui`, TTS и состояние в `AgentChatProjection`

- [x] 2.1 Расширить `DeckContentSegment` и `DeckRenderBlock` в `app/src/main/kotlin/dev/omalauncher/ui/home/DeckMedia.kt` поддержкой `OpenUi(source, blockIndex, closed)` в `parseDeckMarkdownSegments` и `groupDeckRenderBlocks` (включая незакрытый стриминговый блок ```` ```openui ```` и сохранение обычных code-блоков без изменений)
- [x] 2.2 Добавить `stripOpenUiBlocks(markdown)` и подключить его перед передачей текста в `speakableText(...)` в `AgentDeckView.kt` (и голосовом воспроизведении), чтобы TTS не читал сырой `openui-lang`
- [x] 2.3 Добавить в `AgentChatProjection` (`app/src/main/kotlin/dev/omalauncher/voice/AgentChatBridge.kt`) хранение `OpenUIState` JSON-снимков и состояния свёртки (`openUiCollapsed`) по ключу `(messageId, blockIndex)` с очисткой при `reset()`

## 3. Минималистичный каталог Compose-компонентов и гранулярная рекомпозиция

- [x] 3.1 Создать `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiComponents.kt` с набором `@OpenUIComponent` / `@OpenUIModel` без лишних шапок, тулбаров и бейджей: `Stack`, `ListRow`, `KeyVal`, `MetricGrid`, `MetricTile`, `StepperRow`, `SegmentedControl`, `SwitchRow`, `CheckRow`, `SliderRow`, `BarChart` (`BarPoint`), `ShareBar`, `TimerRow`, `ActionButton`, `ActionFooter`
- [x] 3.2 Обеспечить изоляцию чтения `OpenUIBinding<T>` на уровне отдельных листовых компонентов, плавное перетаскивание `SliderRow` без прерывания жеста и отрисовку `BarChart` с анимацией цвета/высоты без перекомпоновки соседних блоков
- [x] 3.3 Зарегистрировать библиотеку `DeckOpenUiLibrary` и кастомные действия `@Collapse` и `@RunPhone` (`DeckOpenUiLibrary.kt`) и настроить `DeckOpenUiRenderer.kt` с обёрткой в геометрию `DeckAssistantBubble`, мягкой деградацией невалидного блока после стриминга и однострочным чипом-итогом с разворотом по тапу

## 4. Безопасная шина действий и системный промпт

- [x] 4.1 Реализовать `DeckOpenUiActions.kt`: маршрутизацию `@ToAssistant` в `AgentHub.sendPrompt(...)` с контекстом и состоянием формы, `@OpenUrl` только для `http`/`https`, и `@Collapse` в `AgentChatProjection`
- [x] 4.2 Реализовать белый список безопасных команд `@RunPhone` поверх внутреннего вызова `PhoneBridge` (`airpods`, `volume`, `modes`, `proxy`, `shizuku.reconnect`, `share`, `notify`, `launch`), соблюдение `ApprovalMode` для мутирующих действий и точечное обновление состояния выполнения на месте
- [x] 4.3 Добавить компактный `OPENUI_DECK_PROMPT` в `composeVoicePrompt` (`app/src/main/kotlin/dev/omalauncher/voice/AgentLink.kt`) с перечислением компонентов, действий и правилом минимализма карточек

## 5. Интеграция в `AgentDeckView` и локализация UI-строк

- [x] 5.1 Встроить рендер `DeckRenderBlock.OpenUi` в `DeckAssistantBubble` (`app/src/main/kotlin/dev/omalauncher/ui/home/AgentDeckView.kt`) со стабильным `key(message.id, block.blockIndex)` и сохранением скролла и ритма ленты
- [x] 5.2 Добавить в существующее меню долгого нажатия пузыря пункт просмотра/копирования исходного `openui-lang` (только при наличии блока `OpenUi`), не добавляя кнопок на саму карточку
- [x] 5.3 Добавить все новые UI-строки в `app/src/main/res/values/strings_agent_deck.xml` и переводы во все 14 папок `values-*` (`ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`)

## 6. Тесты, CI-проверки и установка на девайс

- [x] 6.1 Написать unit-тесты на парсинг ```` ```openui ```` (закрытые, стриминговые, обычные code-блоки, восстановление истории), `stripOpenUiBlocks`, сохранение/свёртку состояния в `AgentChatProjection`, белый список и `ApprovalMode` в `DeckOpenUiActions`, и паритет `OPENUI_DECK_PROMPT` с `DeckOpenUiLibrary`
- [x] 6.2 Написать тест гранулярной рекомпозиции через `LocalOpenUIRenderObserver`, подтверждающий, что изменение одного биндинга (`StepperRow` / `SwitchRow` / `BarChart`) обновляет только связанные узлы и не вызывает `didRender` у несвязанных соседей
- [x] 6.3 Прогнать обязательные проверки из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (включая `HardcodedTextTest` и `CommentPolicyTest`) и `./scripts/sanitize-c.sh` *(на macOS `sanitize-c.sh` недоступен — требует Linux `gcc` + `libasan.so`/`LD_PRELOAD`, C-код в задаче не менялся)*
- [ ] 6.4 По явному запросу пользователя установить `app-foss-debug.apk` на подключённый Pixel 10 Pro через `python3 scripts/deploy-foss.py --serial <SERIAL> --apk app/build/outputs/apk/foss/debug/app-foss-debug.apk` и проверить живой рендер и точечное обновление OpenUI-карточки в `AgentDeck`
