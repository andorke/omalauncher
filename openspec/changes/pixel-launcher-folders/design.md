# Design

## Context

Мотивация и наблюдаемые проблемы описаны в `proposal.md`. Ниже зафиксировано фактическое состояние кода в ветке `main` (`effafc74`) и технические ограничения, определяющие архитектуру решения.

### Наблюдаемые причины рывков и лагов в текущем коде

1. **Искажённый якорь и петля обратной связи.**
   - `PixelDockStrip.kt:492-514`: `onGloballyPositioned` висит на `Box(54.dp)`, а видимый `IconBadge` внутри — `48.dp`. В паре с `tactilePress` (сжатие до `0.92×` на `ACTION_DOWN`) при открытии происходит мгновенный скачок диаметра `44.2.dp → 54.dp` (+22%).
   - `Folders.kt:133-209`: в `FolderTile` измерение `badgeBounds` находится внутри `tactilePress`, а родители (`HorizontalPager` в `HomeGrid.kt:863-868`, док в `Launcher.kt:319-323`) масштабируются от `folderLift`.
   - `FolderLayer.kt:131-135, 415-419`: `resolveAnchor` читает живые `homeFolderBounds`/`dockFolderBounds` поверх замороженного `entry.anchor`, а `anchor` входит в ключ `remember` для `FolderGeometry`, сдвигая карточку на лету.
2. **Излом производной и двойной bounce.**
   - `Motion.kt:26`: `FolderMorphSpring` (`dampingRatio = 0.72f`) перелетает за `1.0`.
   - `Folders.kt:496-497, 563-612`: `c = raw.coerceIn(0f, 1f)` обрубает скорость перемещения в `0` в момент пика, одновременно включая кусочный `folderContainerBounceScale` и накладывая `clipPath(morphPath)` поверх `graphicsLayer(scale = bounce)`.
   - `Folders.kt:450`: закрытие идёт фиксированным `tween(210ms)` без адаптации к `progress` и без сохранения скорости при прерывании.
3. **Несогласованная математика превью и ячеек.**
   - `Folders.kt:758-768`: `hasLbl` сравнивает `rH > 64.dp`, хотя `ShortcutTile.kt:107,163` применяет `.padding(4.dp)` до `showsLabel()` (реальный порог `72.dp`); `iconOffsetY = -9.dp` игнорирует `fontScale`; подстановка `s` внутрь стартового аргумента `lerpFloat` даёт параболический воббл по Y; стаггер `folderPreviewTravel` задерживает 4-ю иконку за уходящим краем клипа; в классическом стиле (`!medallion`) `FolderTile` рисует на `1.0 * badge`, а `folderPreviewSlotRect` всегда считает `0.75 * badge`.
4. **Рекомпозиции всего лаунчера и хич `Opening → Open`.**
   - `state.folders.hasOpen` (обычный геттер `active != null`, без `derivedStateOf`) читается в теле композиции `DesktopScreen` (`Launcher.kt:325, 380, 771`), `HomeScreen` (`Home.kt:174, 376, 584`) и передаётся как `Boolean` в `TiledPage` (`HomeGrid.kt:883`). Каждый переход `null → Opening`, `Opening → Open` и `Open → null` запускает рекомпозицию всего дерева рабочего стола, сетки (включая `beyondViewportPageCount = 2`), дока и строки ввода.
   - В `Folders.kt:426-448, 751` переход `Opening → Open` перезапускает `LaunchedEffect` и меняет ветку `.offset`.
   - `FolderLayer.kt:406-412` мутирует состояние `session` прямо внутри тела `@Composable`.
5. **Пробелы по жизненному циклу и корнер-кейсам.**
   - `FolderLayer.kt:440-441` вызывает `closeAfterLaunch` на кадре тапа до старта системного перехода запуска; `MainActivity.onStop()` → `state.closeNow()` (`LauncherState.kt:183`) папки не закрывает.
   - `Folders.kt:500-507, 567-574, 596-604` обнуляет `imeLift` мгновенно при `naming = false` (до ухода клавиатуры) и не клэмпит верх карточки к `safeTop`.
   - Нет пагинации (`FolderGeometry` сжимает `scale` иконок при большом списке), нет `PredictiveBackHandler`, нет пружинного hover-кольца, `safeBottom`/`safeLeft`/`safeRight` не учитывают `SideRail` и `displayCutout` в ландшафте, нет стабильной привязки закрытия при сдвиге индексов дока `dock:1 → dock:0`.

## Goals / Non-Goals

**Goals:**
1. Нулевой визуальный скачок на 0-м и последнем кадрах открытия/закрытия для всех стилей (`Nothing` с любой `ExpressiveIconShape`, классический Omarchy) и обоих видов папок (экран и док).
2. Непрерывная 120 Гц физика уровня Pixel Launcher с сохранением импульса при любых прерываниях, GPU-клипом в `graphicsLayer` и 0 рекомпозиций на кадр внутри `FolderPanel`.
3. Полная изоляция производительности лаунчера: 0 рекомпозиций `DesktopScreen`, `HomeScreen`, `HomeGrid`, `TiledPage`, `AgentDeckView`, `PixelDockStrip`, `PromptBar` при открытии, анимации и закрытии папок; нулевой простойный расход при закрытых папках.
4. Компоновка Pixel Launcher: заголовок внизу карточки + горизонтальная пагинация (`4×4` / `3×3`) с индикатором страниц и перетаскиванием между страницами.
5. Полное покрытие всех корнер-кейсов: запуск приложений (`onStop`), `PredictiveBackHandler`, плавный IME при переименовании, пружинный hover-отклик, авторасформирование, сдвиг индексов дока, ландшафт (`SideRail`), складные экраны, `ANIMATOR_DURATION_SCALE == 0`, D-pad и TalkBack.

**Non-Goals:**
1. Изменение форматов `home/dock.json`, `shortcuts`, `layout.toml`, языка OWL или `Compiler.LEVEL`.
2. Добавление новых типов содержимого в папки дока или перетаскивания из меню приложений.
3. Изменение существующих незакоммиченных правок в `devicecontrol/`, `AgentDeckView.kt`, `GlanceStore.kt`, `AgentHub.kt`, `Runtime.kt`.

## Decisions

### 1. Полная изоляция рекомпозиций всего лаунчера («ноль лагов во всём Omalauncher»)

Чтобы открытие и анимация папки никогда не дёргали `DesktopScreen`, `HomeScreen`, `AgentDeckView`, `Goose3D`, `HorizontalPager`, `TiledPage`, `PixelDockStrip` и `PromptBar`:

1. **Убрать все чтения `state.folders.hasOpen` из фазы композиции вне `FolderLayer`:**
   - `Modifier.homeSwipe` (`Gestures.kt`): перевести проверку блокировки жеста в лямбду `enabled: () -> Boolean` (или проверять `state.folders.hasOpen` внутри `onDragStarted`/`onDelta`), чтобы `DesktopScreen`, `HomeScreen`, `PromptBar`, `PixelDockStrip` и `SideRailLayer` не подписывались на состояние папок в композиции.
   - `Home.kt:174`: вместо `val editing = state.editing != null || state.folders.hasOpen` в композиции передать в `TerminalTiles` провайдер `() -> Boolean` (или обновлять через `LaunchedEffect` + `snapshotFlow` в изолированном эффекте без рекомпозиции `HomeScreen`).
   - `Home.kt:584`: убрать `!state.folders.hasOpen` из `overlayAvailable` — `HomeGrid.kt:664` уже проверяет `folderOpenNow()` внутри `pointerInput(pager)`.
   - `HomeGrid.kt:883`: передавать `folderOpen: () -> Boolean` в `TiledPage` вместо `Boolean` (вызывается только в ветке `carried != null`).
2. **Состояние `FolderSession` с тонкой гранулярностью:**
   - `hasOpen` и `hasVisible` сделать через `derivedStateOf(structuralEqualityPolicy())`.
   - Прогресс каждой панели (`panelProgress: MutableFloatState` внутри записи или per-key `folderBadgeProgress(key): Float`) читается **исключительно** в `graphicsLayer` / `drawBehind` / `layout` placement фазах.
   - В `FolderTile` и `DockFolderCircle` скрытие бейджа и затухание подписи/точки работают строго внутри `graphicsLayer { ... }` (0 рекомпозиций самих тайлов на старте, в процессе и в конце анимации).
   - Убрать `markOpened` рекомпозицию: `FolderPanel` не зависит от различия `Opening` vs `Open` — его `Animatable` запускается от `targetOpen: Boolean = !isClosing` один раз и не пересоздаётся по завершении открытия.
3. **Нулевой простойный расход:**
   - При `!session.hasVisible && shortcutCarry == null` `FolderLayer` по-прежнему ничего не компонует (0 `Animatable`, 0 `pointerInput`, 0 подписок на `WindowInsets.ime`).
   - Внутри открытого `FolderPanel` исключить любые per-frame аллокации (`Path`, `Rect`, лямбды, пересчёт списков иконок) и мутации в теле `@Composable`.

*Альтернатива:* держать `FolderLayer` постоянно смонтированным в композиции для «прогрева». Отклонено: постоянное дерево с `BoxWithConstraints`/`WindowInsets.ime` добавляет постоянный фон-оверхед и лишние узлы в обычной работе лаунчера; устранение каскадных рекомпозиций рабочего стола и перевод клипа на GPU снимает задержку 1-го кадра без фоновой цены.

### 2. Единый источник правды геометрии: `FolderLayoutMath.kt`

Создать чистый файл `ui/home/FolderLayoutMath.kt` (без Android-контекста, 100% покрытый JVM-тестами), которым пользуются **одновременно** `FolderTile`, `DockFolderCircle`, `ShortcutTile` и `FolderPanel`:

1. **Слоты превью `1..4` (`folderPreviewSlotRect`):**
   - Принимает `badgeRect: Rect`, `index: Int`, `previewCount: Int`, `medallion: Boolean`.
   - При `medallion = true` использует `inner = badge * 0.75f` и раскладки 1/2/3/4; при `medallion = false` (классический стиль) — `inner = badge` (2×2), строго совпадая с тем, что рисует `FolderTile`.
2. **Точный `iconRect` внутри `ShortcutTile` (`shortcutIconRectInCell`):**
   - Общая константа отступа `TILE_CONTENT_PAD = 4.dp`, порог подписи `TILE_LABEL_MIN_INNER_HEIGHT = 64.dp` (т.е. `cellHeight - 8.dp > 64.dp`), фиксированная высота слота подписи `labelSlotHeightPx` (масштабируемая по `fontScale` из единой формулы, используемой в `ShortcutTile` через `heightIn` / измеренное значение) и множитель `0.72f` для внутреннего глифа при `bare && mono`.
3. **Прямолинейный shared-element расчёт (`folderPreviewItemTransform`):**
   - Стартовая точка: `startCenter = previewSlot.center`, `startScale = previewSlot.width / openIconRect.width`.
   - Конечная точка: `endCenter = openIconRect.center`, `endScale = 1f`.
   - На кадре `t ∈ [0, 1]`:
     - `scale = lerp(startScale, 1f, t)`
     - `targetCenter = lerp(startCenter, endCenter, t)`
     - `translation = targetCenter - (tileCenter + (openIconRect.center - tileCenter) * scale)`
   - Гарантия: при `t = 0` центр и размер визуальной иконки совпадают с `previewSlot` до `0.0 px`, при `t = 1` — с `openIconRect` до `0.0 px`, а траектория центра — строго прямая без параболического воббла и без стаггера, отстающего от края клипа.

*Альтернатива:* оставить приблизительные эвристики `-9.dp` в `Folders.kt` и подкручивать коэффициенты визуально. Отклонено: расходится при изменении `fontScale`, плотности сетки, классической темы и размера док-бейджа.

### 3. Точный немасштабированный якорь и синхронная передача от бейджа к панели

1. **Точка измерения якоря:**
   - `PixelDockStrip`: перенести `onGloballyPositioned` на сам `Box` вокруг `IconBadge(48.dp)` (а не на `54.dp` внешний контейнер).
   - `FolderTile`: хранить немасштабированный `boundsInRoot()` путём компенсации текущего `folderLift` родителя (`unscaleRectAroundCenter(rawRect, viewportCenter, 1f - 0.025f * currentLift)`) — либо измерять на узле до `tactilePress` и смещать на известную позицию бейджа из `FolderLayoutMath`.
   - Для папок (`FolderTile` и `DockFolderCircle`) заменить агрессивный `0.92×` `tactilePress` + bouncy `PressReboundSpring(0.56)` на мягкий press-отклик без прыжка (как в Pixel Launcher: лёгкий визуальный отклик ~`0.96×` с немедленной передачей фактического визуального `visualAnchorRect` в `OpenFolder` и мгновенной отменой rebound-пружины при открытии — либо вообще чистый press без усадки при тапе). Рекомендуемый вариант: `scale = 0.96f` при удержании, при `onTap` фиксировать **текущий визуальный rect** как `startRect`, а для `closeTargetAnchor` хранить **немасштабированный** `restRect` — так при `t = 0` вообще нет никакого скачка ни на 0.5 px, а закрывается папка ровно в покоящееся место!
2. **Заморозка геометрии:**
   - `OpenFolder` хранит `openStartRect: Rect` (момент нажатия), `restAnchorRect: Rect` (немасштабированное место возврата) и `stableId: Any`.
   - `FolderGeometry` вычисляется от `restAnchorRect` и не пересоздаётся от покадровых колебаний `folderLift`.
   - Для закрытия используется актуальный `restAnchorRect` (если, например, в доке удалили соседнюю папку и оставшиеся сдвинулись), с защитным fallback на сохранённый `restAnchorRect`.
3. **Синхронное скрытие бейджа и плавное угасание подписи:**
   - Ввести `FolderVisualDriver` (лёгкий `@Stable` объект в `FolderSession` с картой `key -> progress: Float` и флагом `rendered: Boolean`), который обновляется в `graphicsLayer` панели без рекомпозиции.
   - Бейдж исходной папки получает `alpha = 0f` только пока соответствующая панель реально активна/рисуется (`progress > 0f || activeDrawn`); подпись `TileLabel` и `notificationDot` на `FolderTile`/`DockFolderCircle` плавно гаснут по `alpha = 1f - (progress / 0.22f).coerceIn(0f, 1f)`.

### 4. Физика анимации, GPU-клип и хореография (`FolderAnimationManager`)

1. **Единая C²-гладкая пружинная модель (без `coerceIn` стенки и без `folderContainerBounceScale`):**
   - `FolderOpenSpring = spring(dampingRatio = 0.94f, stiffness = 430f, visibilityThreshold = 0.001f)` — быстрый старт (~270–300 мс полного оседания), практически нулевой перелёт (< 0.3%), абсолютно гладкая посадка без резкого слома скорости.
   - `FolderCloseSpring = spring(dampingRatio = 0.98f, stiffness = 620f, visibilityThreshold = 0.001f)` — быстрое, собранное закрытие (~200–220 мс), естественно ускоряющееся при прерывании с малого `progress`.
   - При развороте закрывающейся папки или прерывании открытия тот же `Animatable` вызывает `animateTo(target, spec)` — Compose автоматически сохраняет текущее значение и скорость (`velocity`).
   - При `LocalMotionDurationScale` / системном `ANIMATOR_DURATION_SCALE == 0f` `Animatable.animateTo` завершается мгновенно, вызывая `onClosed` без зависаний.
2. **Аппаратный GPU-клип и морф формы:**
   - Вместо `drawWithContent { morphPath.rewind(); clipPath(morphPath) }` + отдельного `graphicsLayer(scale = bounce)` используется **один** корневой контейнер карточки с параметрическим `Outline` в `graphicsLayer { shape = morphShape; clip = true; shadowElevation = ... }` (или единый GPU-слой с аппаратным скруглением и одной чистой тенью).
   - Для `Nothing` + `ExpressiveIconShape` (`Cookie4`/`Cookie7`/`Arch`): в `t ∈ [0, 0.24]` мягкий переход формы/альфы декоративной подложки к `RoundedCornerShape(28.dp)`, без резкой смены силуэта на 0-м кадре.
   - Для классического стиля (`!medallion`): морф из реального прямоугольника плитки (`tileFrame`) с его рамкой, без появления фантомного круга.
3. **Многопанельные закрытия:**
   - Поднять лимит одновременно закрывающихся панелей в `FolderSession.closing` с `1` до `3` (старшие сверх лимита завершаются чисто), чтобы быстрые переключения `A → B → C` не обрывали закрытие A.
4. **Плавная реконфигурация размера открытой папки:**
   - При добавлении/удалении приложения внутри открытой папки целевой `panelRect` плавно интерполируется (`spring(0.92f, 500f)`), а не прыгает мгновенно.

### 5. Компоновка Pixel Launcher: нижний заголовок + горизонтальная пагинация

1. **Нижний заголовок (footer):**
   - Порядок внутри карточки сверху вниз:
     1. Сетка приложений (`HorizontalPager` по страницам)
     2. Компактный индикатор страниц (точки; отображается только при `pageCount > 1`)
     3. Нижняя полоса названия папки (`FolderNameFooter`: текст или `BasicTextField` при `naming = true`, с иконкой подтверждения/карандаша и нейтральной поддержкой стиля `Nothing` и классической темы).
   - Позиционирование карточки (`FolderGeometry`): учитывает `safeLeft`, `safeTop`, `safeRight`, `safeBottom` (в ландшафте `SideRail` исключает нижний `PromptBarHeight` и добавляет боковой отступ `sideWidth` + `displayCutout`).
2. **Пагинация (`FolderPagedGrid`):**
   - Ёмкость страницы: `maxCols = 4, maxRows = 4` (16 приложений на страницу) при стандартной ширине экрана; `maxCols = 3, maxRows = 3` (9 на страницу) на компактной сетке (узкий экран, cover screen, двухстраничный режим `per == 2` или когда 4×4 не помещается без сжатия ниже `0.88×` стандартной ячейки).
   - Для 1-страничных папок (`count <= maxCols * maxRows`) размер сетки адаптируется компактно (`2×1` для 2, `3×1`/`2×2` для 3–4, `3×2`, `3×3`, `4×3`, `4×4`), как в Pixel Launcher.
   - Для многостраничных папок используется `HorizontalPager` внутри карточки:
     - закрытие со страницы `p > 0`: элементы текущей страницы `p` плавно гаснут (`alpha` `1 → 0` на `[0.55..1.0]`), а лёгкий превью-слой первых 4 иконок страницы `0` плавно проявляется и сворачивается ровно в слоты бейджа;
     - перетаскивание внутри многостраничной папки: удержание переносимой иконки у левого/правого края карточки (`~28.dp`, `~420ms`) перелистывает `HorizontalPager` на соседнюю страницу и переносит элемент в её диапазон индексов;
     - жест выноса за край карточки работает с любой страницы (уход пальца вверх/вниз за пределы карточки или за левый/правый край на первой/последней странице).

### 6. Ключевые корнер-кейсы

1. **Запуск приложения и `MainActivity.onStop()`:**
   - При тапе по иконке внутри папки вызывается `runtime.open(shortcut, anchorView = view, sourceBounds = bounds)` **без** мгновенного `closeAfterLaunch()`.
   - В `FolderSession` добавляется флаг `pendingLaunchClose` и метод `closeImmediately(liftProgress)`.
   - `LauncherState.closeNow()` (вызывается в `MainActivity.onStop()`) вызывает `folders.closeImmediately(...)`, бесшумно и без анимации сбрасывая открытую/закрывающуюся папку и `folderLift = 0f` уже после того, как лаунчер ушёл в фон.
   - Если `runtime.open` запускает внутренний экран лаунчера (например, редактирование OWL-виджета или `openInfo` / `NativeWidgetPicker`), он сам переводит экран или закрывает папку мягко, без мигания.
2. **Предиктивный жест «Назад» (`PredictiveBackHandler`):**
   - Подключается из `androidx.activity.compose` (уже в `androidx-activity = 1.13.0`) при `session.hasOpen && !session.naming && !state.homeMenuOpen && session.selectedKey == null`.
   - Поток `BackEventCompat` обновляет локальный `MutableFloatState` (`backProgress: 0..1`, `backEdge: Left/Right`), который читается только в `graphicsLayer` карточки (масштаб `1.0 → 0.90`, лёгкое смещение `±14.dp` по стороне свайпа, ослабление скрима `1.0 → 0.72`).
   - При завершении жеста `session.dismiss()` подхватывает текущее состояние и плавно сворачивает папку в бейдж; при `CancellationException` (отмене свайпа) `backProgress` пружинит обратно к `0f`.
3. **Плавный IME при переименовании:**
   - `imeLift` зависит от **реального** `WindowInsets.ime.getBottom(density)` (пока клавиатура видна или уезжает вниз, включая короткое окно после `naming = false`), а не обнуляется булевым флагом `if (naming)`.
   - Клэмп: `panel.top + imeLift >= safeTop + margin`, чтобы карточка никогда не заезжала под вырез камеры и статус-бар.
   - Отслеживание скрытия клавиатуры системной кнопкой (`snapshotFlow { ime.getBottom(density) == 0 }` после того, как IME реально открывалась) автоматически переводит `naming = false`.
   - Тап вне панели при `naming = true`: фиксирует имя, вызывает `stopNaming()` + `keyboard?.hide()` (карточка плавно едет вниз вместе с IME, без телепорта); повторный тап вне панели закрывает папку.
4. **Hover-кольцо (Home + Dock) и стабильность ключей дока:**
   - В `DockFolderCircle`, `FolderTile` и `ShortcutTile` (когда `arrange.grouping && arrange.swapWith == item.key`) добавляется плавный `animateFloatAsState` (spring `0.78f, 520f`) для расширения кольца-превью `1.0 → 1.16` (на `ShortcutTile` проявляется полупрозрачное кольцо будущей папки).
   - В `DockFolder` добавляется стабильный идентификатор в рантайме (либо `OpenFolder` при удалении последней иконки фиксирует `removedEmpty = true` и `restAnchorRect`), а `DockFoldersState.removeApp` очищает устаревшие записи `dockFolderBounds` и синхронизирует `DockFolderRef.index` у оставшихся папок.
5. **Чистые эффекты, жизненный цикл и доступность:**
   - Убрать `session.dismiss()` / `session.markClosed()` из тела `@Composable` в `FolderLayer.kt:406-412` — перенести в `LaunchedEffect(folderExists, entry.id)`.
   - Блокировать открытие папки при `pager.isScrollInProgress`, `state.overlayActive`, `state.drawerDragging` или `state.drawerShown`.
   - В `FolderLayer` добавить `LaunchedEffect(width, height)` (при смене размеров/ориентации/экрана, если папка уже была открыта с другим размером окна) → `session.closeImmediately(folderLift)` без проигрывания анимации в старый `anchor`.
   - Для TalkBack: на открытом слое выставить `semantics { isTraversalGroup = true }` и `clearAndSetSemantics` / `hideFromAccessibility` (Compose 1.13 `invisibleToUser` / `contentDescription` + блокировка обхода фонового слоя при `hasOpen`), объявление номера страницы при перелистывании (локализованная строка во всех 15 локалях `values*`).

## Risks / Trade-offs

- **[Увеличение числа одновременно закрывающихся панелей до 3 нагружает GPU при спам-тапах]** → Каждая панель использует лёгкий аппаратный `graphicsLayer`-клип без софтверного `Path`, а при `closing.size > 3` самая старая запись завершается сразу.
- **[Запуск приложения без мгновенного закрытия папки: если система не вызывает `onStop` (например, системный диалог выбора приложения / Work Profile заблокирован)]** → Это как раз желаемое поведение Pixel Launcher: папка остаётся открытой, если пользователь остался в лаунчере; при реальном уходе в приложение `MainActivity.onStop()` гарантированно вызывает `state.closeNow()` → `folders.closeImmediately(...)`. Для внутренних действий лаунчера (редактирование OWL, настройки, AppInfo, выбор виджетов) явный `session.dismiss()` / `closeImmediately()` сохраняется.
- **[Перенос `homeSwipe` и `TerminalTiles` на ленивые провайдеры может задеть существующие жесты рабочего стола или терминала]** → Контракт жестов (`DrawerMotionTest`, `ScreenLockTest`, `CoverScreenTest`) остаётся прежним; добавляются регрессионные проверки и отдельный аудит чтений состояния.
- **[Обновление существующих тестов `AgentDeckRoutingTest` (которые проверяют старые `folderContainerBounceScale` / `folderPreviewTravel` со стаггером)]** → Тесты переписываются на новые контракты (0-px совпадение, непрерывная монотонность, отсутствие стенки и воббла, пагинация, нижний footer), не снижая покрытие.
- **[Новые строки доступности для индикатора страниц папки нарушат локализацию или `HardcodedTextTest`]** → Любая новая строка добавляется в `res/values/strings_home.xml` и во все 14 папок `res/values-*` (ar, de, es, fa, fr, in, it, ja, pt, ru, tr, uk, vi, zh) с соблюдением правил для немецкого и проверкой `HardcodedTextTest`.
- **[Политика комментариев `CommentPolicyTest`]** → Не добавлять поясняющих комментариев в код; при удалении лишних комментариев обновить baseline строго вниз, никогда вверх.

## Migration Plan

1. **Данные существующих установок не меняются:** `home/dock.json`, `SharedPreferences("shortcuts")`, `layout.toml` и OWL-виджеты остаются в текущем формате без новых `Versioned`-миграций, rootfs-шагов, `ManagedFiles` и повышения `Compiler.LEVEL`.
2. **Откат:** чистый откат ветки `feat/pixel-launcher-folders`; пользовательские папки экрана и дока полностью совместимы в обе стороны.
3. **Изоляция разработки:** вся реализация и проверки ведутся в отдельном worktree `.worktrees/pixel-launcher-folders` на ветке `feat/pixel-launcher-folders`, без касания основного checkout и чужих незакоммиченных правок.
