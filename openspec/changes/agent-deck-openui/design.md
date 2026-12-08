# Design

## Context

См. `proposal.md` — Why. В Omalauncher лента `AgentDeck` (`AgentDeckView.kt`) строится на Jetpack Compose (`1.13.0-alpha03`), Material 3 (`1.5.0-alpha29`), Kotlin `2.4.21` и AGP `9.5.3` (`compileSdk 37`, `minSdk 29`, два варианта сборки `foss` и `play`). Сообщения агентов приходят потоково через `AgentLink` → `AgentHub` → `AgentChatProjection` (`AgentChatBridge.kt`), где текст ответа режется в `DeckMedia.kt` (`parseDeckMarkdownSegments` → `groupDeckRenderBlocks`) на `DeckRenderBlock.Markdown` и `DeckRenderBlock.Images` и рендерится в `DeckAssistantBubble`.

Живая проверка Maven Central и исходников `thesysdev/openui` (`packages/kotlin-lang`) подтвердила публикацию `com.openui:openui-compose:1.3.0`, `com.openui:openui-ksp:1.3.0` и Gradle-плагина `com.openui:1.3.0`, собранных ровно под нашу связку Kotlin `2.4.21` + AGP `9.5.3` + Compose `1.13.x`. Внутри `openui-compose` уже реализованы:
- `StateStore` — по отдельной ячейке `MutableIntState` на каждый ключ `$var` и каждое поле формы;
- `ReadSet` + `NodeHost` — отслеживание точного набора ячеек, прочитанных конкретным компонентом;
- `NodeTree.reconcile` — пропуск поддеревьев со ссылочно-неизменным `OpenUIElement` (`n.element === el`);
- `LocalOpenUIRenderObserver` — хук `didRender(node.info)` для детерминированного тестирования числа перерисовок каждого узла.

## Goals / Non-Goals

**Goals:**
- Встроить нативный `com.openui:openui-compose:1.3.0` (с KSP-кодогенерацией компонентов и действий без рефлексии и без R8-правил) в оба варианта сборки (`foss` и `play`).
- Обеспечить нулевой визуальный шум на карточках: рендер прямо внутри `DeckAssistantBubble` (`RoundedCornerShape(16.dp, 16.dp, 16.dp, 5.dp)`, `widthIn(max = 324.dp)`, `bubbleFill`/`bubbleBorder`), без шапок, тулбаров и бейджей.
- Гарантировать гранулярную рекомпозицию: взаимодействие с одним контролом обновляет только его и напрямую связанные вычисляемые поля, без пересоздания карточки, без скачков `LazyColumn` и без сброса при прокрутке.
- Протянуть безопасную шину действий (`@ToAssistant`, `@OpenUrl`, `@RunPhone` с белым списком и `ApprovalMode`, `@Collapse` в однострочный чип) и компактный промпт каталога в `composeVoicePrompt`.
- Не ломать существующие установки, транскрипты, `OWL`, `HardcodedTextTest`, `CommentPolicyTest` и `app/play-permissions.txt`.

**Non-Goals:**
- Никакого WebView-бандла (`@openuidev/browser-bundle`) в ленте.
- Без `Focus Sheet`, `Quick Card` над `PromptBar` и закрепления/конвертации в `*.owl` в v1 (для более высоких карточек используется уже существующая кнопка `⤢` разворачивания `AgentDeck`).
- Без изменений языка `OWL` (`Compiler.LEVEL`), без новых Android-разрешений и без новых файлов в rootfs.

## Decisions

### 1. Использование `com.openui:openui-compose:1.3.0` + KSP вместо самописного парсера (с зафиксированным планом Б)
- **Выбор:** подключаем официальный `com.openui:openui-compose:1.3.0` и `com.openui:openui-ksp:1.3.0` (через плагин `com.openui` `1.3.0` либо явные `ksp` + `implementation` в `app/build.gradle.kts`, если плагин конфликтует с многовариантными flavor-задачами `foss`/`play`).
- **Почему:** идеальное совпадение версий Kotlin `2.4.21` и AGP `9.5.3`, полная спецификация `openui-lang` (`@Each`, `@Sum`, `@Filter`, `OpenUIBinding<T>`, стриминг с forward references, лимиты глубины/размера) и готовый гранулярный `StateStore`/`ReadSet`/`NodeTree` с `LocalOpenUIRenderObserver`.
- **Альтернатива:** свой парсер подмножества `openui-lang` (~400–600 строк Kotlin) — остаётся резервным вариантом только если на шаге интеграции Gradle выявится неустранимый конфликт KSP/AGP 9.5.3 с `foss`/`play` или `lintPlayDebug`.

### 2. Архитектура гранулярной рекомпозиции (чтобы карточка не перерисовывалась целиком)
Чтобы `openui-compose` реально перерисовывал только изменённые листья, фиксируем 5 жёстких правил реализации компонентов в `ui/home/openui/`:
1. **Изоляция биндингов на уровне листа:** каждый интерактивный элемент — отдельный `@OpenUIComponent` со своим `OpenUIBinding<T>` (`StepperRow` с `qty: OpenUIBinding<Int>`, `SegmentedControl` с `selected: OpenUIBinding<String>`, `SwitchRow` с `checked: OpenUIBinding<Boolean>`, `CheckRow` с `checked: OpenUIBinding<Boolean>`, `SliderRow` с `value: OpenUIBinding<Double>`, `BarChart` с `selected: OpenUIBinding<Int?>`). Контейнер `Stack` и соседние компоненты не читают чужие `$var`.
2. **Запрет чтения общего `state.snapshot` в контейнерах:** состояние читается исключительно внутри конкретного листового `@Composable` через его `OpenUIBinding.value`. Для слайдера локальный жест держит `remember { mutableFloatStateOf(...) }` на время драга и синхронно пишет в `binding.value`, не ломая непрерывность перетаскивания.
3. **Фаза рисования для `BarChart`:** столбцы рисуются в `Canvas` / `drawBehind` с `animateColorAsState` и `animateDpAsState`; тап по столбцу меняет только `selected.value`, не пересоздавая `ShareList` и шапку.
4. **Стабильность ключей и время жизни состояния в `AgentChatProjection`:**
   - В `AgentChatProjection` добавляются две карты по ключу `OpenUiBlockKey(messageId: String, blockIndex: Int)`:
     - `openUiStates: MutableMap<OpenUiBlockKey, String>` (последний JSON-снимок `OpenUIState.toJson()`, сохраняется через `onStateUpdate` без рекомпозиции родительского `Message`);
     - `openUiCollapsed: SnapshotStateMap<OpenUiBlockKey, String>` (текст однострочного чипа-итога после `@Collapse`, при повторном тапе ключ удаляется и карточка мгновенно раскрывается с прежним `OpenUIState`).
   - В `AgentDeckView` каждый блок OpenUI оборачивается в `key(message.id, block.blockIndex)`, чтобы `LazyColumn` сохранял инстанс и при уходе/возврате на экран восстанавливал состояние из `AgentChatProjection`.
5. **Автоматическая проверка рекомпозиции:** отдельный тест через `LocalOpenUIRenderObserver` фиксирует, что при инкременте `StepperRow` #1 счётчик `didRender` растёт только у `StepperRow` #1 и итогового `ActionFooter`, а у `StepperRow` #2, `SegmentedControl` и `SwitchRow` остаётся `0`.

### 3. Минималистичный каталог компонентов (`DeckOpenUiLibrary`, ~12 компонентов + 1 модель)
Все компоненты оформлены в токенах `MaterialTheme.colorScheme` (та же визуальная система, что `AgentDeckView.kt` и `DeckWorkflowCard.kt`) без шапок, иконок-тулбаров и лишних рамок:
- **Структура:** `Stack(children)` (вертикальный стек `spacedBy(9.dp)`), `ListRow(title, subtitle?)`, `KeyVal(label, value, tone?)`, `MetricGrid(columns, items: List<MetricTile>)` + `MetricTile(label, value, status?)` (статусы `ok` / `warn` / `err` → цветная точка 6.5dp).
- **Интерактивные контролы:** `StepperRow(title, unitPrice?, value: OpenUIBinding<Int>, min?, max?, suffix?)`, `SegmentedControl(options: List<String>, selected: OpenUIBinding<String>, onChange?)`, `SwitchRow(label, checked: OpenUIBinding<Boolean>, onChange?)`, `CheckRow(label, checked: OpenUIBinding<Boolean>)`, `SliderRow(label, min, max, step?, suffix?, value: OpenUIBinding<Double>, onChange?)`.
- **Данные и утилиты:** `BarChart(bars: List<BarPoint>, selected: OpenUIBinding<Int?>)` + `@OpenUIModel data class BarPoint(label, value, detail?)` (со встроенной строкой выбранного столбца), `ShareBar(label, valueLabel, fraction)`, `TimerRow(seconds: OpenUIBinding<Int>, running: OpenUIBinding<Boolean>, stepSeconds?)`.
- **Действия:** `ActionButton(label, action, emphasis?)`, `ActionFooter(label, value, buttonLabel, action)` (единый компактный футер с тонким разделителем сверху).
- **Зарегистрированные кастомные действия (`@OpenUIAction`):**
  - `@Collapse(summary: String)` — переводит текущий блок в однострочный чип `✓ <summary>`;
  - `@RunPhone(command: String, args: List<String> = emptyList(), confirm: Boolean = false)` — выполняет разрешённую команду телефона (белый список) и при необходимости обновляет целевой `$var` / статус локально.

### 4. Разбор ```` ```openui ```` в `DeckMedia.kt`, TTS и длинное нажатие
- В `DeckMedia.kt` `parseDeckMarkdownSegments` распознаёт открытие/закрытие fence-блока с языковой меткой `openui` (регистронезависимо, ` ```openui ` или ` ~~~openui `). Если ответ ещё стримится и закрывающий fence не пришёл, накопленный хвост отдаётся как `DeckContentSegment.OpenUi(source, closed = false)`.
- `groupDeckRenderBlocks` сохраняет порядок: вводный Markdown (если есть), блоки `DeckRenderBlock.OpenUi(source, blockIndex, closed)` и общую карусель `DeckRenderBlock.Images` — не ломая существующий сценарий с текстом и фото из `agent-deck-feed`.
- Функция `stripOpenUiBlocks(markdown)` вырезает fenced-блоки `openui` перед передачей текста в `speakableText(...)` в `AgentDeckView.kt` (и в речевом воспроизведении), чтобы TTS никогда не зачитывал код.
- В существующем контекстном меню долгого нажатия на пузырь (`AgentDeckView.kt`) при наличии `DeckRenderBlock.OpenUi` добавляется пункт «Исходник OpenUI» (копирование/просмотр сырого текста блока), оставляя саму карточку идеально чистой.
- **Деградация при ошибке:** если `!isStreaming` и `OpenUIView` сообщает фатальные ошибки без валидного корня (или исходник пуст), блок безопасно рендерится как обычный компактный блок кода в `DeckAssistantBubble`.

### 5. Безопасная шина действий `@RunPhone` и `ApprovalMode`
- `@ToAssistant` → `AgentHub.sendPrompt(...)` в активную вкладку: короткое человекочитаемое сообщение + компактный JSON контекста/формы.
- `@OpenUrl` → системный `LocalUriHandler`, строго `http`/`https` (дублирует встроенную проверку `openui-compose`).
- `@RunPhone` → диспетчер `DeckOpenUiActions` с жёстким белым списком безопасных команд (чтение/переключение без произвольного shell): `airpods`, `volume`, `modes`, `proxy`, `shizuku.reconnect`, `share`, `notify`, `launch` (без `shell`, без `sms`, без `calls`, без `put`/`get`).
- Перед выполнением мутирующих команд (`confirm = true` или мутирующий глагол) проверяется `tab.approvalMode`: при `ApprovalMode.Ask` (или `Safe` для мутаций) показывается нативное подтверждение до исполнения; при `ApprovalMode.Auto` команда запускается сразу, а UI обновляет только свою целевую ячейку (`loading → ok/error`).
- Выполнение `@RunPhone` идёт через внутренний Kotlin-метод на `PhoneBridge` (без лишнего прохода через proot), поэтому работает быстро и даже при остановленном Linux там, где команда чисто Android-ная (`airpods`, `volume`, `share`, `modes`, `launch`).

### 6. Системный промпт агентов и синхронизация со схемой
- Поскольку `openui-compose` не генерирует промпт в рантайме (см. README `v1 gaps: No prompt()`), добавляем в `AgentLink.kt` компактный блок инструкции `OPENUI_DECK_PROMPT` (~250 токенов), добавляемый в `composeVoicePrompt`:
  - список точных имён и сигнатур 12 компонентов + `@ToAssistant` / `@RunPhone` / `@Collapse`;
  - правило «используй ```` ```openui ```` только когда интерактивность реально экономит ходы (корзина, KPI девайса, графики, формы, пульты); не добавляй декоративные заголовки и дублирующийся текст»;
  - запрет использовать незарегистрированные компоненты.
- Юнит-тест `DeckOpenUiPromptTest` проверяет, что все имена компонентов и кастомных действий в `OPENUI_DECK_PROMPT` 1:1 совпадают с `DeckOpenUiLibrary` (защита от рассинхронизации).

### 7. Обновление существующих установок и совместимость с OWL / Play
- **Сохранённые данные:** сообщения с ```` ```openui ```` сохраняются в обычном тексте `VoiceSession.Entry` — старые транскрипты читаются без миграции `Versioned`, а новые сообщения на более старой версии просто выглядят как обычный code-блок.
- **Управляемые файлы / rootfs:** не меняются (`Bootstrap.kt` и `ManagedFiles.kt` не затрагиваются).
- **OWL:** модуль `:owl`, `Compiler.LEVEL` и `app/src/main/assets/widgets/` не меняются.
- **Варианты `foss` и `play`:** код и зависимости одинаковы, новых разрешений в `AndroidManifest.xml` и `app/play-permissions.txt` нет.
- **Локализация:** все новые строки UI (пункт меню исходника, подписи ошибок/подтверждения) добавляются в `res/values/strings_agent_deck.xml` и все 14 папок `values-*`.

## Risks / Trade-offs

- **[Конфликт Gradle-плагина `com.openui:1.3.0` с productFlavors `foss`/`play` или KSP 2.3.14]** → Сначала пробуем плагин `com.openui`; если он создаёт конфликт задач с `foss`/`play`, подключаем `com.google.devtools.ksp` `2.3.14` + `implementation("com.openui:openui-compose:1.3.0")` + `ksp("com.openui:openui-ksp:1.3.0")` напрямую; если и KSP несовместим с нашим Gradle/AGP окружением, переключаемся на тонкий локальный парсер `openui-lang` с тем же `StateStore`/гранулярным контрактом (без изменения спеки).
- **[Стриминг длинного `openui`-блока дёргает скролл ленты]** → Используем существующий `rememberStickToBottomState` из `AgentDeckView.kt`: автоследование работает только когда пользователь внизу ленты, а при чтении истории позиция сохраняется.
- **[Модель галлюцинирует несуществующий компонент или проп]** → `openui-compose` мягко пропускает/предупреждает (`OpenUIError`), а при полном отсутствии валидного корня после завершения стриминга карточка откатывается в аккуратный кодовый блок без падения UI.
- **[Злоупотребление карточками на простые вопросы вроде «который час»]** → В `OPENUI_DECK_PROMPT` явно ограничиваем использование OpenUI только многоэлементными интерактивными случаями; короткие ответы остаются текстом 1–2 фразы.
- **[Политика комментариев `CommentPolicyTest`]** → Новые файлы Kotlin (`ui/home/openui/*`) пишутся без комментариев и без KDoc на `@OpenUIComponent`/`@OpenUIAction` (KDoc для `openui-ksp` необязателен, а промпт-каталог живёт в Kotlin-константе с проверкой паритета тестом); baseline в `comment-baseline.txt` не повышается.
