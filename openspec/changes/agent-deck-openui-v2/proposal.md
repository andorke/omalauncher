# Proposal

## Why

Первая версия OpenUI в `AgentDeck` (`agent-deck-openui`) внедрила 15 базовых нативных Compose-компонентов и гранулярную рекомпозицию, но аудит через `ui-ux-pro-max` (`2.15.0`), `motion-design` и `material-3` показал три конкретных пробела:

1. **Эргономика и доступность на телефоне:** кнопки `−/+` в `StepperRow` и `TimerRow` имеют размер `24.dp` (ниже Android-минимума), нет тактильного press-отклика и haptics, подписи `9.5–10.sp` слишком мелкие, в `SwitchRow` используется жёсткий `Color.White`, а статус в `MetricTile` передаётся только цветом.
2. **Анимации без физической выразительности:** `SegmentedControl` просто меняет цвет фонов вместо скользящей пружинной плашки, числа в `StepperRow`/`ActionFooter` прыгают без прокрутки, `CheckRow` не рисует галочку по пути, `BarChart` не имеет волнового входа и направленной подписи, а свёртка карточки в чип (`@Collapse`) переключается скачком без морфинга и учёта `Reduced Motion`.
3. **Нехватка ключевых GenUI-примитивов для мобильных сценариев:** агент не может вывести 2–3 кнопки в ряд (`ActionRow`), переносимые чипы-фильтры (`ChipGroup`), поле ввода комментария/промокода (`TextInput`), семантическое предупреждение (`Callout`), график-тренд (`Sparkline`), раскрываемую секцию деталей (`Accordion`), компактные вкладки (`TabPanel`), карточки выбора варианта (`OptionCard`) и пошаговый прогресс (`ProgressStepper`).

## What Changes

1. Ввести централизованную физику анимаций Material 3 Expressive (`DeckOpenUiMotion.kt`): 5 spring-токенов (`Spatial.Snappy/Standard/Expressive` и `Effects.Fast/Standard`), GPU-анимации через `graphicsLayer`/`Canvas` (0 лишних рекомпозиций), `openUiPressable` + выборочный `HapticFeedback`, поддержку `Reduced Motion` и векторные `Canvas`-глифы вместо сырых текстовых символов.
2. Проапгрейдить существующие компоненты и оболочку `DeckOpenUiRenderer`: скользящая пружинная плашка в `SegmentedControl`, odometer-прокрутка цифр в `StepperRow`/`ActionFooter`, эластичный `SwitchRow`, прорисовка галочки в `CheckRow`, волновой `BarChart` с направленной подписью, плавный морф `DeckOpenUiBubble ↔ DeckOpenUiCollapsedPill`, увеличенные тач-таргеты (`44–48.dp`), пол типографики `>= 10.5–11.sp` и формы статус-индикаторов в `MetricTile`.
3. Расширить `ActionButton` вариантами `ghost` и `danger` и добавить 9 новых `@OpenUIComponent`: `ActionRow`, `ChipGroup`, `TextInput`, `Callout`, `Sparkline`, `Accordion`, `TabPanel`, `OptionCard`, `ProgressStepper` (итого 24 компонента + 1 модель `BarPoint`).
4. Синхронизировать `DeckOpenUiLibrary`, `OPENUI_DECK_PROMPT`, локализации во всех 15 `strings_agent_deck.xml` и покрыть новую функциональность, включая тест гранулярной рекомпозиции, в `DeckOpenUiTest.kt`.

## Capabilities

### New Capabilities
- `agent-deck-openui-v2`: система движения M3 Expressive, эргономические исправления и расширенный каталог из 24 нативных GenUI-компонентов в `AgentDeck`.

### Modified Capabilities
- `agent-deck-openui`: расширение каталога компонентов, требований к анимациям, доступности, тач-таргетам и системному промпту агентов.

## Impact

- Затронутые файлы: `app/src/main/kotlin/dev/omalauncher/ui/home/openui/` (`DeckOpenUiMotion.kt` [new], `DeckOpenUiComponents.kt`, `DeckOpenUiComponentsV2.kt` [new], `DeckOpenUiLibrary.kt`, `DeckOpenUiRenderer.kt`), `app/src/main/res/values*/strings_agent_deck.xml` (все 15 локалей), `app/src/test/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiTest.kt`.
- Не затрагиваются: `:owl`, `Compiler.LEVEL`, `app/play-permissions.txt`, Android-разрешения, rootfs/proot и формат существующих v1 `openui`-блоков (100% обратная совместимость).
