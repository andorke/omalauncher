# Design

## Context

Мотивация и границы изменения описаны в `proposal.md`. Кодовая база `main @ 1631fba0` использует Kotlin 2.4.21, Jetpack Compose `1.13.0-alpha03`, Material 3 `1.5.0-alpha29`, `minSdk = 29`, `compileSdk = 37`, два варианта сборки (`foss` и `play` с проверкой `app/play-permissions.txt`).

Ключевые ограничения окружения и кодовой базы:
- `HardcodedTextTest` запрещает нелокализованные строковые литералы в UI; новые строки обязательны в `res/values/strings_style.xml` и во всех 14 локалях (`ar`, `de` — строчные и `du`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`).
- `CommentPolicyTest` фиксирует потолок числа комментариев в исходниках (`comment-baseline.txt`) — новые комментарии без внешней причины (Android/устройство/библиотека) запрещены.
- Существующая спецификация `openspec/specs/agent-deck-viewport/spec.md` требует непрерывности видимых блоков чата при движении клавиатуры и укладывания в бюджет кадров на Pixel 10 Pro (9/10 повторов).
- Текущая компоновка Home (perched 3D Clay / 2D LED Гусь на верхней грани `AgentDeck`, интегрированная шапка с 4 пилюлями, 2×5 сетка папок, 5-слотовый док, `PromptBar` + Orb) и режим `Omarchy` должны остаться инвариантными.

## Goals / Non-Goals

**Goals:**
- Свести все цвета, радиусы и поверхности Nothing-режима к единому источнику правды поверх системной палитры Pixel (Material You) без двойного тинта.
- Поддержать 3 переключаемых режима поверхности (`monet`, `oled`, `glass`) и 3 режима полярности (`auto`, `dark`, `light`) с реактивным обновлением из `onConfigurationChanged` и удобным живым свитчером в `HomeMenu` и `StyleScreen`.
- Построить цельную, но сдержанную пружинную хореографию на GPU для всех значимых переходов лаунчера с уважением `ANIMATOR_DURATION_SCALE` и нулевой фоновой нагрузкой в покое.
- Закрыть все 6 оставшихся узких мест производительности 120 Гц (Baseline Profile, AGSL `DotField`, zero-alloc `OneSearchDrawer`, разгрузка `HomeGrid` и `AgentDeck`, стабильный `drawerBarActive`, GPU `Frost` и троттлинг `WallpaperManager`).

**Non-Goals:**
- Не перепроектировать геометрию Home, не менять 3D Clay / 2D LED маскотов и не ломать существующий режим `Omarchy`.
- Не менять формат `home/dock.json`, `shortcuts`, `layout.toml`, язык виджетов OWL (`Compiler.LEVEL`, `owl/`) и документацию агентов внутри телефона.
- Не использовать скрытые API `Quickstep` / `RemoteAnimationRunner` для системного возврата окна стороннего приложения в иконку (недоступно без системной подписи/root) и не добавлять новые Android-разрешения.

## Decisions

### D1. Единый источник цветов поверхностей (`NothingSurfaceColors`) и отказ от двойного тинта

**Решение:**
Ввести две новые настройки в `Style.kt` (добавляются в `StyleFile.ALL`, без поломки старых `style.toml`):
- `Style.THEME_MODE = Setting.Choice("theme.mode", "auto", listOf("auto", "dark", "light"), ...)`
- `Style.NOTHING_SURFACE = Setting.Choice("nothing.surface", "monet", listOf("monet", "oled", "glass"), ...)`

В `ExpressiveTheme.kt` заменить текущую смесь `lerp(base.background, palette.background, 0.45f)` и разбросанные по экранам `lerp(..., primary, 0.09..0.56f)` на типизированный `@Immutable data class NothingSurfaceColors`, предоставляемый через `LocalNothingSurfaceColors` и анимируемый через `animateColorAsState` (`tween(220, FastOutSlowInEasing)`, мгновенно при `reduceMotion`):

| Токен `NothingSurfaceColors` | `monet` (дефолт · Вариант A) | `oled` (Вариант B) | `glass` (Вариант C) |
|---|---|---|---|
| `backdrop` | `Color.Black` (dark) / `scheme.background` (light) | `Color.Black` (dark) / `#F2F2EF` (light) | Прозрачный / `backdrop` с системными обоями |
| `deckFill` | `scheme.surfaceContainerLow` | `#0F1012` (dark) / `#FFFFFF` (light) | `scheme.surfaceContainerLow.copy(alpha = 0.78f / 0.82f)` |
| `cardFill` (OpenUI / assistant) | `scheme.surfaceContainer` | `#17181B` (dark) / `#ECECE8` (light) | `scheme.surfaceContainer.copy(alpha = 0.80f / 0.84f)` |
| `headerPillFill` (матовые пилюли) | `scheme.surfaceContainerHigh` | `#1E1F24` (dark) / `#E3E3DF` (light) | `scheme.surfaceContainerHigh.copy(alpha = 0.88f)` |
| `promptBarFill` | `scheme.surfaceContainerHigh` | `#17181B` (dark) / `#FFFFFF` (light) | `scheme.surfaceContainerHigh.copy(alpha = 0.84f)` |
| `folderFill` / `menuFill` | `scheme.surfaceContainer` | `#141518` (dark) / `#F8F8F5` (light) | `scheme.surfaceContainer.copy(alpha = 0.84f)` |
| `drawerBg` (без просвечивания) | `scheme.surfaceContainerLowest` | `#000000` (dark) / `#F2F2EF` (light) | `scheme.surfaceContainerLowest.copy(alpha = 0.94f)` |
| `userBubbleFill` / `Fg` | `scheme.primaryContainer` / `onPrimaryContainer` | `scheme.primaryContainer` / `onPrimaryContainer` | `scheme.primaryContainer.copy(alpha = 0.92f)` / `onPrimaryContainer` |
| `border` / `borderStrong` | `scheme.outlineVariant` / `scheme.outline` | `White/Black @ 12%` / `22%` | `White/Black @ 16%` / `28%` |
| `signal` | `scheme.primary` (или выбранный `ACCENT_SOURCE`, вкл. Nothing Red) | `scheme.primary` | `scheme.primary` |

Одновременно расширить `NothingTokens` в `Theme.kt`:
- `CardRadius = 24.dp` (едино для `AgentDeck`, `Folders`, `OneSearchDrawer`, `HomeMenu`, `SmartspaceProSheet`)
- `InnerRadius = 16.dp` (OpenUI карточки, пузыри чата, вложенные панели)
- `PillRadius = 999.dp` (пилюли хедера, `PromptBar`, чипы, кнопки)

**Альтернативы:**
- Оставить один фиксированный вариант (только Monet или только OLED) — отклонено: пользователь явно запросил удобное переключение тем, а три режима поверхности дают и нативный Pixel Monet по умолчанию, и глубокий OLED, и стекло без дублирования экранов.
- Оставить ручные `lerp(..., primary)` по файлам — отклонено: создаёт «грязный» двойной тинт поверх Monet и ломает предсказуемость контраста.

### D2. Реактивное следование системной теме и палитре Pixel

**Решение:**
- В `Palette` (`Theme.kt`) добавить:
  - `var systemPaletteEpoch by mutableIntStateOf(0)` — увеличивается при каждом `Palette.refreshSystemAccent(context)` в `App.onCreate`, `App.onConfigurationChanged` и `MainActivity.onConfigurationChanged`.
  - `var systemDark by mutableStateOf(...)` — читается из `context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES` и обновляется в тех же хуках.
- Вычисляемая функция `resolveEffectiveLight(appearance, themeMode, paletteIsLight, systemDark)`:
  - В режиме `Appearance.Nothing`: `auto` → `!systemDark`; `dark` → `false`; `light` → `true`.
  - В режиме `Appearance.Omarchy`: `auto` → `paletteIsLight` (сохраняет 100% текущее поведение произвольных Omarchy-тем); `dark` → `false`; `light` → `true`.
- В `OmalauncherExpressiveTheme`: ключ `remember(...)` включает `Palette.systemPaletteEpoch`, `effectiveIsLight`, `nothingSurface`, `accentSource`, `useDynamic`. Когда `effectiveIsLight` меняется в Nothing-режиме (например, Pixel переключился в тёмную тему по расписанию), `MainActivity` синхронно обновляет `SystemBarsEffect`, `OverlayThemeHints`, а `ThemeStore` при использовании встроенных тем `nothing-dark`/`nothing-light` держит `Palette` согласованной без перезапуска Activity.

**Альтернативы:**
- Перезапускать Activity при смене системной темы — отклонено: ломает открытую сессию агента, терминал и даёт визуальную вспышку.

### D3. Живой переключатель тем (`NothingLookPicker`) в `HomeMenu` и `StyleScreen`

**Решение:**
Создать переиспользуемый компонент `app/src/main/kotlin/dev/omalauncher/ui/NothingLookPicker.kt` (по образцу `AccentSwatchRow` и `IconShapePickerRow`):
- Две компактные сегментные строки в единой эстетике Nothing × M3 Expressive (с плавно скользящей подложкой выбранного сегмента на `TabPillSpring`, `tactilePress` и `HapticFeedbackType.TextHandleMove`):
  1. **Поверхность (`Style.NOTHING_SURFACE`):** `Monet` · `OLED` · `Glass` (отображается в режиме `Appearance.Nothing`).
  2. **Тема (`Style.THEME_MODE`):** `Auto` · `Dark` · `Light`.
- Подключить компонент в **двух местах** без добавления кнопок на сам Home:
  1. `HomeMenu.kt` (долгий тап по пустому месту Home) — размещается компактно (`compact = true`) прямо над `AccentSwatchRow` и `IconShapePickerRow`. Сделаем затемнение `HomeMenu` достаточно лёгким (`scrim ~0.38f`), чтобы пользователь сразу видел, как перекрашивается Home за меню.
  2. `StyleScreen.kt` (Настройки → Стиль) — сразу под выбором `Appearance` (`Omarchy` / `Nothing`) и рядом с `AccentSwatchRow`.
- При выборе нового значения вызывается `styleStore.update { ... }` и `LocalDotField.current?.trigger(0.5f, 0.35f)` — плавное перетекание цветов сопровождается мягкой волной по полю точек.

**Альтернативы:**
- Вынести кнопку смены темы в шапку `AgentDeck` или статус-бар — отклонено: нарушает требование сохранить текущую компоновку Home и добавляет визуальный шум.

### D4. Pixel-perfect полировка `AgentDeck`, папок, дока и `OneSearchDrawer`

**Решение:**
1. **`AgentDeckView.kt`:**
   - Убрать цветной верхний градиент `topGlow` (`:479, :926`), заменить верхний fade на чистый градиент из `surfaceColors.deckFill` (100% → 92% → 0%, `80.dp`).
   - Все 4 пилюли интегрированной шапки (`AGY ∨`, `10%`, `CompactGlanceChip`, `Expand`) получают плотную матовую заливку `surfaceColors.headerPillFill`, тонкую границу `surfaceColors.border` (`1.dp`) и форму `CircleShape` / `RoundedCornerShape(999.dp)`.
   - Иконка погоды в `CompactGlanceChip` переводится на нейтральный `scheme.onSurface` вместо акцентного/красного цвета; в чипе агента повышается контраст текста и стрелки.
   - Внешний контейнер деки использует `NothingTokens.CardRadius` (`24.dp` вместо `18.dp`).
   - User-пузыри чата: чистый `surfaceColors.userBubbleFill` (`primaryContainer`) без цветного бордера, `InnerRadius = 16.dp` (с острым правым нижним `4.dp` для Telegram-группировки). Assistant и OpenUI-карточки: `surfaceColors.cardFill` + `1.dp` `surfaceColors.border`, `16.dp`.
2. **`Folders.kt` и `PixelDockStrip.kt`:**
   - В `Folders.kt` (`AppGlyph` внутри превью папки) применить `clip(LauncherStyle.iconShape.toShape(iconSize))` с лёгким внутренним отступом (`1.dp`) для адаптивных/квадратных иконок, а контейнеру открытой папки — `NothingTokens.CardRadius` (`24.dp`) и `surfaceColors.folderFill`.
   - В `PixelDockStrip.kt` заменить пунктирный `Canvas` (`:429-445`) на новый `HomePageIndicator`: центрированная строка точек с активной капсулой (`14.dp × 4.dp`, цвет `signal`) и неактивными точками (`4.dp × 4.dp`, цвет `borderStrong`), плавно интерполируемой от `pagePosition: () -> Float` (`pager.currentPage + pager.currentPageOffsetFraction`). Если страница одна — индикатор скрывается без лишнего отступа.
   - Сверить горизонтальный padding и расчёт `dockSlotCentersPx` с `HomeGrid` для 5 колонок, чтобы оси сетки и дока совпадали с точностью до 1 px.
3. **`OneSearchDrawer.kt`:**
   - Фон листа: непрозрачный `surfaceColors.drawerBg` (`24.dp` верхние углы) с корректным scrim позади, чтобы Home не просвечивал.
   - В ячейках приложений (`OneSearchAppCell`) убрать лишнее двойное декоративное кольцо вокруг иконки.
   - Добавить нижний `Brush.verticalGradient` fade (`32.dp`) над `PromptBar` в `drawWithContent`, чтобы подписи нижней строки не обрезались резко.
   - Повысить контраст чипа `agent ∨` до `headerPillFill` + `onSurface`.

### D5. Система выразительных анимаций (`MotionSpecs` + `LocalReduceMotion`)

**Решение:**
Расширить `app/src/main/kotlin/dev/omalauncher/ui/Motion.kt` единым реестром `MotionSpecs` и `CompositionLocal` `LocalReduceMotion` (читает `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` с `ContentObserver` или обновлением в `onResume`).

Каталог анимаций (все пространственные переходы — только в `graphicsLayer` / `drawWithContent`, без по-кадрового `re-measure`, и с мгновенным завершением при `reduceMotion == true`):
1. **Return-to-Home settle:** `LauncherState.homeReturnEpoch` инкрементируется в `MainActivity.onResume` только когда `away == true` (возврат из внешнего Activity, а не из внутренних диалогов). В `Launcher.kt` рабочий контейнер запускает `Animatable(0.965f) → 1.0f` (`HomeReturnSpring`: damping `0.86f`, stiffness `420f`) и `alpha 0.92f → 1.0f`.
2. **AgentDeck Split ↔ Full (GPU):** `HomeGrid` фиксирует контейнер деки под полный размер и анимирует единый `splitProgress: Float` (`0f` = Split, `1f` = Full) через `DeckSheetSpring` (`damping 0.90f, stiffness 460f`). Видимая высота деки и скругление задаются через `graphicsLayer { clip = true; shape = ... }` / `drawWithContent` + `clipRect`, perched Гусь плавно интерполирует размер (`84.dp ↔ 62.dp`) и вертикальный вылет, пилюли хедера синхронно сдвигаются (`HeaderChipSpring`), а сетка папок под декой плавно уходит (`scale 1.0f → 0.94f`, `alpha 1.0f → 0.0f`).
3. **OneSearchDrawer + PromptBar непрерывный морфинг:** отвязать переключение структуры `PromptBar` от `drawerProgress > 0.35f` (`LauncherState.kt:33`). Вместо этого `drawerBarActive = drawerInputActive || drawerFullyOpen`, а `PromptBar` читает `drawerProgressProvider: () -> Float` внутри `graphicsLayer` для плавного кросс-фейда иконок, сдвига хинта и смены контейнера строго 1:1 с движением пальца.
4. **Микро-каскад выдачи `OneSearch`:** при появлении отфильтрованных результатов / переключении секции первые до 6 видимых карточек входят через `translateY(10.dp → 0)` + `alpha(0 → 1)` с задержкой `22ms` на шаг (общий бюджет `<= 150ms`), только один раз на новый запрос (ключ по `query` / открытию), без повторного срабатывания при скролле.
5. **Интерактивный `HomePageIndicator`:** активная капсула плавно перетекает между соседними точками напрямую от `pager.currentPage + pager.currentPageOffsetFraction` (вычисление в фазе Draw внутри `Canvas`, 0 рекомпозиций на кадр!).
6. **`HomeMenu` reveal:** заменить жёсткий `if (!state.homeMenuOpen) return` на анимированное состояние с `MenuRevealSpring` (`scale 0.92f → 1.0f`, `alpha 0f → 1f`) и мягким scrim (`180ms` enter / `130ms` exit), убирая дерево из композиции сразу после завершения закрытия.
7. **`NothingLookPicker` сегменты:** плавающая активная пилюля на `TabPillSpring` (`damping 0.72f, stiffness 520f`) + `tactilePress` + haptic.
8. **Кросс-фейд темы и поверхности:** `animateColorAsState` (`220ms`, `FastOutSlowInEasing`) на токенах `NothingSurfaceColors` + dot-ripple в `DotField`.
9. **Голосовой Orb в `PromptBar`:** живая синусоидальная пульсация кольца и масштаба (`scale 1.0 ↔ 1.06`) запускается `LaunchedEffect(voiceActive)` только когда активна запись/распознавание; в покое цикл остановлен (0 кадров в простое).
10. **Вход новых сообщений и OpenUI карточек:** `MessagePopSpring` (`translateY 12.dp → 0`, `scale 0.97 → 1.0`, `alpha 0 → 1`) применяется только к свежедобавленному ID сообщения при неактивной IME-анимации, без вмешательства в уже видимые элементы во время клавиатуры и стриминга (строгое соблюдение `agent-deck-viewport`).
11. **Тактильность контролов:** `tactilePress` + haptic на 4 пилюлях шапки `AgentDeck`, кнопках `PromptBar`, чипе агента в `OneSearch` и пунктах `HomeMenu`.

### D6. Инженерные оптимизации 120 FPS

1. **Baseline Profile + `profileinstaller`:**
   - Добавить `androidx-profileinstaller = "1.4.1"` в `gradle/libs.versions.toml` и `implementation(libs.androidx.profileinstaller)` в `app/build.gradle.kts` (библиотека не добавляет Android-разрешений — проверить задачей `checkPlayPermissions` и `lintPlayDebug`).
   - Добавить курируемый `app/src/main/baseline-prof.txt` с горячими классами и методами холодного старта, Compose-композиции Home, `AgentDeckView`, `OneSearchDrawer`, `Folders`, `PixelDockStrip`, `DotField`, `ExpressiveTheme`, `StyleScreen`.
2. **GPU `DotField` (AGSL `RuntimeShader` на API 33+):**
   - На `Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU` реализовать `DotFieldAgsl.kt` с одним AGSL-фрагментным шейдером: вычисляет решётку `mod(coord - shift, spacing)`, антиалиасинг `smoothstep` круга, радиальную виньетку `dotAlpha` и до 4 активных рипплов за один проход в GPU (`drawRect(ShaderBrush(shader))`). Выделяется 0 MB bitmap на main thread, `withFrameNanos` работает только при непустом списке рипплов.
   - На API 29–32: перенести вызов `DotFieldGeometry.buildCachedBitmap` из `Canvas` (main thread) в `LaunchedEffect(w, h, bgArgb, fgArgb)` на `Dispatchers.Default`, рисуя фоновый цвет до готовности bitmap.
3. **Zero-alloc `OneSearchDrawer`:**
   - В `OneSearchDrawer.kt:793` и `:841` заменить `onGloballyPositioned { val loc = IntArray(2); view.getLocationOnScreen(loc); ... }` на `var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }` и `Modifier.onGloballyPositioned { coords = it }`, вычисляя экранный `android.graphics.Rect` лениво только в момент `onClick` (аналогично `ShortcutTile.kt:81`).
4. **Разгрузка `HomeGrid`:**
   - Уменьшить `beyondViewportPageCount` с `2` до `1` (`HomeGrid.kt:876`).
   - Перенести запись `layout.nativeReserved` из `SideEffect` (`HomeGrid.kt:439`) в `LaunchedEffect(deckPage, deckMode, grid.cellH, grid.rows, grid.pad.top)` (убирает чтение `animatedBaseDeckHeight.value` на каждом кадре в композиции `HomeGrid`).
   - Заменить по-кадровый `Modifier.layout` re-measure на GPU-анимацию `splitProgress` (D5.2).
5. **Аппаратный `Frost` (API 31+) и троттлинг `WallpaperManager`:**
   - В `Frost.kt` на `Build.VERSION.SDK_INT >= Build.VERSION_CODES.S` добавить GPU-путь размытия через `android.graphics.RenderEffect.createBlurEffect` / `RenderNode` (или `graphicsLayer { renderEffect = ... }` для отрисовки backdrop-слоя в режиме `glass`), оставив `FrostCache` (C/Kotlin box blur) фоллбэком для API 29–30 и для виджетов OWL, требующих обрезанный bitmap.
   - В `Home.kt:281-296` добавить троттлинг `wallpapers.setWallpaperOffsets`: пропускать промежуточные IPC-вызовы при `abs(offset - lastSent) < 0.002f` и интервале `< 16ms`, гарантируя отправку финального значения при `pager.isScrollInProgress == false`.

## Risks / Trade-offs

- **[Risk] `CommentPolicyTest` провалится при добавлении комментариев в новый/изменённый код** → Mitigation: писать самодокументируемый код без поясняющих комментариев; использовать комментарии только для фактов об Android/API (и не увеличивать baseline в `comment-baseline.txt`).
- **[Risk] `HardcodedTextTest` и неполные переводы в 14 локалях** → Mitigation: вынести все новые подписи `NothingLookPicker` и описания доступности в `res/values/strings_style.xml` и добавить переводы во все 14 `values-*` (немецкий в нижнем регистре и на `du`), проверять тестом `HardcodedTextTest`.
- **[Risk] Перенос `AgentDeck` Split↔Full на GPU clip может затронуть интерактивные тач-области под скрытой частью карточки** → Mitigation: при `Split` ограничивать pointer hit-area контейнера деки фактической текущей высотой, чтобы палец по папкам ниже деки всегда попадал в сетку папок; проверить клики по верхней строке папок и скролл ленты.
- **[Risk] Конфликт анимации входа сообщений с требованиями `agent-deck-viewport` при движении IME** → Mitigation: отключать входную анимацию, когда активна анимация клавиатуры или стриминг текущего блока, и анимировать только свежедобавленные сообщения в спокойном состоянии.
- **[Risk] AGSL-шейдер `DotField` на разных GPU Adreno/Mali/Tensor (Pixel 10 Pro PowerVR/Mali)** → Mitigation: использовать стандартный AGSL без нестандартных расширений, оборачивать создание `RuntimeShader` в `runCatching` с автоматическим откатом на асинхронный bitmap-путь.
- **[Risk] `androidx.profileinstaller` может неожиданно подтянуть транзитивные разрешения в Play-манифест** → Mitigation: прогнать `:app:lintPlayDebug` и задачу проверки `app/play-permissions.txt` сразу после добавления зависимости.
- **[Trade-off] Ограничение Android без `Quickstep`** → Настоящий системный возврат окна стороннего приложения в конкретную иконку недоступен стороннему лаунчеру без системной подписи; вместо этого используем быстрый GPU `return-to-home` settle в `onResume`, который даёт тактильное ощущение Pixel Launcher без хаков.

## Migration Plan

- **Совместимость `style.toml`:** `Style.THEME_MODE` (`"auto"`) и `Style.NOTHING_SURFACE` (`"monet"`) — новые ключи с дефолтами. Согласно `StyleFile.kt`, добавление новых настроек не требует инкремента `StyleFile.VERSION` и не ломает старые файлы.
- **Совместимость `AppearanceSnapshot`:** поля `themeMode` и `nothingSurface` добавляются опционально с фоллбэком на дефолты через `j.optString(...)`, чтобы существующие сохранённые снимки Omarchy корректно восстанавливались при переключении `Nothing ↔ Omarchy`.
- **Поведение существующих установок в Nothing-режиме:**
  - Пользователи на `Appearance.Nothing` с системным акцентом автоматически получают чистую палитру Pixel Monet (`nothing.surface = "monet"`) и автоследование системной теме (`theme.mode = "auto"`), с возможностью в один тап переключиться на `OLED` / `Glass` или зафиксировать `Dark` / `Light` в `HomeMenu` или `StyleScreen`.
  - Пользователи на `Appearance.Omarchy` не замечают неожиданных смен темы: `theme.mode = "auto"` в Omarchy сохраняет выбранную Omarchy-тему как раньше.
- **OWL и ManagedFiles:** язык виджетов (`Compiler.LEVEL`, `owl/`), `ManagedFiles` и rootfs-шаги не затрагиваются, обновления документации агентов внутри телефона не требуется.
- **Откат:** изменения полностью локализованы в Kotlin/ресурсах/Gradle; откат сводится к реверту коммитов без миграции данных пользователя.
