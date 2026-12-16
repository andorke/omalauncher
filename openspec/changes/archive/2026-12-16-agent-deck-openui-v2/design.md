# Design

## Context

`AgentDeck` уже рендерит блоки ```` ```openui ```` нативно через `com.openui:openui-compose:1.3.0` внутри `DeckAssistantBubble` (`maxWidth = 324.dp`, углы `16/16/16/5.dp`). В v1 все 15 компонентов лежат в одном файле `DeckOpenUiComponents.kt` (~1010 строк) и используют базовые `tween(150)` без централизованной системы движения, тактильного отклика и части мобильных GenUI-примитивов.

## Goals / Non-Goals

**Goals:**
- Вынести физику движения, пресс-модификатор, odometer-текст и векторные Canvas-глифы в отдельный модуль `DeckOpenUiMotion.kt` (нулевые рекомпозиции в анимационном кадре за счёт `graphicsLayer`/`Canvas` и поддержка `Reduced Motion`).
- Исправить все критичные и высокие пункты аудита `ui-ux-pro-max` в существующих компонентах v1, не ломая ни одной существующей сигнатуры OpenUI Lang.
- Добавить 9 новых компонентов в `DeckOpenUiComponentsV2.kt` (чистое разделение, чтобы не раздувать `DeckOpenUiComponents.kt`), зарегистрировать их в `DeckOpenUiLibrary` и обновить `OPENUI_DECK_PROMPT`.
- Сохранить строгий контракт гранулярной рекомпозиции (`LocalOpenUIRenderObserver`): изменение `$var` обновляет только читающий его лист и зависимые вычисляемые поля.

**Non-Goals:**
- Никаких изменений в `:owl`, `Compiler.LEVEL`, `app/play-permissions.txt` или системных разрешениях.
- Никаких десктопных многоколоночных таблиц, каруселей с конфликтом свайпов, модальных листов и декоративных шапок карточек.
- Без добавления комментариев в новый исходный код (строгое соблюдение `CommentPolicyTest`).

## Decisions

### 1. Централизованная система движения (`DeckOpenUiMotion.kt`)
- `SpatialSnappy`: `spring(dampingRatio = 0.72f, stiffness = 700f)` — ползунок свитча, поп чекбокса/радио-точки, отпускание кнопки, прокрутка odometer.
- `SpatialStandard`: `spring(dampingRatio = 0.78f, stiffness = 460f)` — скользящая плашка `SegmentedControl` / `TabPanel`, высота столбцов `BarChart`, раскрытие `Accordion`, морф радиуса `ChipGroup`.
- `SpatialExpressive`: `spring(dampingRatio = 0.68f, stiffness = 340f)` — морф `DeckOpenUiBubble ↔ DeckOpenUiCollapsedPill` и `animateContentSize`.
- `EffectsFast`: `spring(dampingRatio = 1.0f, stiffness = 900f)` — цвет заливок, рамок и текста без overshoot.
- `EffectsStandard`: `spring(dampingRatio = 1.0f, stiffness = 480f)` — прозрачность, crossfade подписей, мягкое свечение рамки при стриминге.
- `rememberOpenUiReducedMotion()`: проверяет `Settings.Global.getFloat(contentResolver, ANIMATOR_DURATION_SCALE, 1f) == 0f` внутри `runCatching` (безопасно для JVM unit-тестов без реального Android `ContentResolver`). При `true` все спецификации возвращают `snap()`.
- `Modifier.openUiPressable(...)`: отслеживает `MutableInteractionSource.collectIsPressedAsState()` и применяет `animateFloatAsState(if (pressed) 0.965f else 1f)` внутри `Modifier.graphicsLayer { scaleX = s; scaleY = s }` — нулевой layout pass и нулевой сдвиг соседей.

### 2. Скользящая плашка в `SegmentedControl` и `TabPanel`
- Каждый слот таба записывает свой `IntRect` (`x`, `width`) через `onGloballyPositioned` в локальную `SnapshotStateMap` (или массив) внутри компонента.
- Выбранный индекс задаёт целевые `pillOffsetPx` и `pillWidthPx`, которые анимируются через `animateFloatAsState` (`SpatialStandard`).
- Плашка рисуется внутри `Modifier.drawBehind` родительского контейнера — чтение `State<Float>` происходит строго в фазе отрисовки (Draw phase), обеспечивая 0 рекомпозиций во время скольжения и мгновенную прерываемость при серии быстрых тапов.

### 3. Сигнатуры 9 новых компонентов (обратно совместимые, позиционно-чистые)
Все обязательные параметры идут первыми, необязательные со значениями по умолчанию — в конце:
1. `ActionRow(children: OpenUIChildren)`
2. `ChipGroup(options: List<String>, selected: OpenUIBinding<List<String>>, multi: Boolean = true, onChange: OpenUIActionPlan? = null)`
3. `TextInput(label: String, value: OpenUIBinding<String>, placeholder: String? = null, error: String? = null, multiline: Boolean = false)`
4. `Callout(tone: String, title: String, body: String? = null)`
5. `Sparkline(points: List<Double>, label: String? = null, value: String? = null, delta: String? = null, tone: String? = null)`
6. `Accordion(title: String, expanded: OpenUIBinding<Boolean>, children: OpenUIChildren, subtitle: String? = null)`
7. `TabPanel(tabs: List<String>, active: OpenUIBinding<Int>, children: OpenUIChildren)`
8. `OptionCard(title: String, selected: OpenUIBinding<String>, value: String, subtitle: String? = null, badge: String? = null, onChange: OpenUIActionPlan? = null)`
9. `ProgressStepper(steps: List<String>, activeIndex: Int)`

### 4. Файловая структура
- `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiMotion.kt` — motion-токены, reduced-motion, `openUiPressable`, `OpenUiOdometerText`, векторные Canvas-глифы.
- `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiComponents.kt` — обновлённые 15 v1-компонентов + общие цветовые/форматирующие хелперы (`internal`).
- `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiComponentsV2.kt` — 9 новых `@OpenUIComponent` v2.
- `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiLibrary.kt` — регистрация всех 24 компонентов + `BarPoint` + обновлённый `OPENUI_DECK_PROMPT`.
- `app/src/main/kotlin/dev/omalauncher/ui/home/openui/DeckOpenUiRenderer.kt` — `AnimatedContent` + `animateContentSize` морф свёртки/раскрытия, стриминговый акцент рамки, тактильный отклик на confirm-strip.
- `app/src/main/res/values*/strings_agent_deck.xml` — новая строка для доступного описания кнопки очистки поля ввода (`deck_openui_clear`) и подписи раскрытия (`deck_openui_expand`) во всех 15 локалях.

## Risks / Trade-offs

- **KSP генерация для `OpenUIBinding<List<String>>`:** проверяется сразу компиляцией `:app:kspFossDebugKotlin` и юнит-тестом; при любых ограничениях типа `List<String>` в `openui-ksp` fallback — строковый биндинг со списком, но по `TypeModel$ListOf` KSP должен сгенерировать кодек нативно.
- **Объём системного промпта `OPENUI_DECK_PROMPT`:** удержать описание всех 24 компонентов в компактной однострочной сигнатурной форме (~1.6–2 КБ), чтобы не раздувать контекст агентов на телефоне.
