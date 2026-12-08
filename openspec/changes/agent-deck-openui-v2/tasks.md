# Tasks

## 1. Motion-система и общие визуальные примитивы (`DeckOpenUiMotion.kt`)

- [x] 1.1 Создать `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiMotion.kt` с 5 spring-токенами M3 Expressive (`SpatialSnappy`, `SpatialStandard`, `SpatialExpressive`, `EffectsFast`, `EffectsStandard`) и `rememberOpenUiReducedMotion()` с безопасным фоллбэком для JVM-тестов
- [x] 1.2 Реализовать `Modifier.openUiPressable(...)` на GPU (`graphicsLayer`), `OpenUiOdometerText(...)` с направленным перелистыванием цифр и векторные `Canvas`-глифы (`OpenUiCheckGlyph`, `OpenUiChevronGlyph`, `OpenUiToneIcon`, `OpenUiClearGlyph`, `OpenUiStatusShape`)

## 2. Апгрейд существующих компонентов v1 и оболочки `DeckOpenUiRenderer`

- [x] 2.1 Обновить `DeckOpenUiComponents.kt`: скользящая spring-плашка в `SegmentedControl` (draw-phase), odometer-цифры и расширенные тач-таргеты `44.dp` с haptic в `StepperRow`/`TimerRow`/`ActionFooter`, эластичный `SwitchRow` с контрастным thumb для светлой/тёмной тем, path-drawn `CheckRow`, волновой `BarChart` с направленным слайдом подписи, формы статусов и пол шрифта в `MetricTile`, стили `ghost`/`danger` у `ActionButton`
- [x] 2.2 Обновить `DeckOpenUiRenderer.kt`: плавный морф `DeckOpenUiBubble ↔ DeckOpenUiCollapsedPill` через `AnimatedContent` + `animateContentSize`, стриминговая подсветка рамки с уважением `Reduced Motion`, векторный чек в чипе и press-фидбэк на кнопках подтверждения

## 3. Новые GenUI v2 компоненты (`DeckOpenUiComponentsV2.kt`)

- [x] 3.1 Реализовать Tier 1 компоненты: `ActionRow`, `ChipGroup`, `TextInput`, `Callout`, `Sparkline` (с интерактивным скраббингом на `Canvas` и error-shake в `TextInput`)
- [x] 3.2 Реализовать Tier 2 компоненты: `Accordion`, `TabPanel` (со скользящей плашкой и направленным слайдом), `OptionCard` (с анимированной радио-точкой), `ProgressStepper` (с заполняемыми линиями и пульсирующим активным шагом)

## 4. Библиотека, промпт и локализации

- [x] 4.1 Зарегистрировать все 9 новых компонентов в `DeckOpenUiLibrary`, обновить `OPENUI_DECK_COMPONENT_NAMES` и компактный `OPENUI_DECK_PROMPT` в `DeckOpenUiLibrary.kt`
- [x] 4.2 Добавить новые UI-строки (`deck_openui_clear`, `deck_openui_expand`) в `app/src/main/res/values/strings_agent_deck.xml` и переводы во все 14 папок `values-*` (`ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`)

## 5. Тесты и CI-проверки

- [x] 5.1 Расширить `app/src/test/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiTest.kt`: проверка паритета всех 24 компонентов + `BarPoint` с `OPENUI_DECK_PROMPT`, парсинг сценариев со всеми 9 новыми компонентами v2, проверка поведения `ChipGroup`/`TextInput`/`Accordion`/`TabPanel`/`OptionCard`/`Sparkline` и тест гранулярной рекомпозиции через `LocalOpenUIRenderObserver`
- [x] 5.2 Прогнать проверки из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (включая `CommentPolicyTest`, `HardcodedTextTest`, `DeckOpenUiTest` и `checkPlayDebugPermissions`)
