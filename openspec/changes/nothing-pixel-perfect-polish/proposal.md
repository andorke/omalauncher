# Proposal

## Why

В актуальном `main` (`1631fba0`) Omalauncher уже получил сильную функциональную основу (perched 3D Clay / 2D LED Гусь на верхней грани `AgentDeck`, интегрированный Glance-чип, OpenUI v2, переработанные Pixel-папки), но визуальный слой Nothing-режима всё ещё не дотягивает до pixel-perfect качества и 120 Гц плавности Pixel Launcher: поверхности дважды подкрашиваются поверх Pixel Dynamic Color, системная тема Dark/Light не подхватывается автоматически, переключение баланса поверхностей и режима темы недоступно в интерфейсе, радиусы и маски иконок разъезжаются, части переходов не хватает единой пружинной хореографии, а 6 конкретных горячих точек (`DotField` bitmap на UI-потоке, `OneSearchDrawer` `onGloballyPositioned`, `HomeGrid` `beyondViewportPageCount = 2` и по-кадровый `Modifier.layout`, перестройка `PromptBar` на `0.35f`, отсутствие Baseline Profile) создают микрофризы на 120 Гц.

## What Changes

- **Системная тема Pixel и удобный переключатель тем (`nothing-pixel-theming`):**
  - Устранение двойного тинта поверх Material You (`lerp(..., primary, ...)` поверх `MaterialTheme.colorScheme` в `ExpressiveTheme`, `AgentDeckView`, `PromptBar`, `Folders`, `OneSearchDrawer`, `DotField`) — чистые тональные роли Pixel Monet (`surfaceContainerLow/Container/High/Highest`, `outlineVariant`, `primaryContainer`, `primary`).
  - Автоматическое следование системной тёмной/светлой теме Pixel (`Style.THEME_MODE` = `"auto"` | `"dark"` | `"light"`, дефолт `"auto"` в Nothing-режиме) и мгновенное реактивное обновление динамической палитры из «Обои и стиль» через `Palette.systemPaletteEpoch` при `onConfigurationChanged`.
  - Три переключаемых режима поверхности Nothing × Pixel (`Style.NOTHING_SURFACE` = `"monet"` | `"oled"` | `"glass"`, дефолт `"monet"`): нативные тональные контейнеры Pixel Monet, глубокий Pure OLED с акцентом Pixel, и дымчатое стекло Smoked Glass.
  - Встроенный живой переключатель темы, поверхности и акцента `NothingLookPicker` в двух уже существующих местах без засорения Home: в `HomeMenu` (долгий тап по пустому месту Home с мгновенным превью прямо за меню) и в `StyleScreen` (Настройки → Стиль), с плавным перетеканием цветов и радиальной dot-волной.
- **Pixel-perfect визуальная доводка при 100% сохранении компоновки Home и маскотов (`nothing-pixel-visual-polish`):**
  - Единая концентрическая геометрия радиусов через `NothingTokens` (`24.dp` карточки → `16.dp` внутренние блоки → `999.dp` пилюли): `AgentDeck`, `OpenUI`-карточки и чат-пузыри, `OneSearchDrawer`, `PromptBar`, `Folders`, `HomeMenu`.
  - Чистая шапка `AgentDeck` с perched 3D Clay / 2D LED Гусем: снятие цветного пятна `topGlow`, чистый градиентный fade в цвет карточки, 4 плотные матовые пилюли (`AGY ∨`, `10%`, `Glance`, `Expand`), нейтральная иконка погоды, чистый `primaryContainer` для user-пузырей без цветных рамок и `surfaceContainer + outlineVariant` для assistant/OpenUI.
  - Круглые маски (`clip(iconShape)`) на мини-иконках в папках (`Folders.kt`), замена пунктирной линии над доком (`PixelDockStrip.kt`) на компактный анимированный pill-dot индикатор страниц, единая 5-колоночная ось сетки и дока.
  - Полировка `OneSearchDrawer`: снятие двойного кольца вокруг иконок, непрозрачный фон без просвечивания Home, нижний градиентный fade списка и контрастный чип выбора агента.
- **Единая пружинная хореография анимаций везде, где уместно (`launcher-expressive-motion`):**
  - Расширение `MotionSpecs` согласованными spatial/effects-пружинами и уважением системного `ANIMATOR_DURATION_SCALE` (режим без анимаций).
  - Pixel-подобный `return-to-home` settle-scale (`0.965f → 1.0f`) в `MainActivity.onResume` после возврата из приложения.
  - Плавный GPU-переход `AgentDeck` Split ↔ Full ↔ IME с синхронным сжатием perched Гуся (`84.dp ↔ 62.dp`), сдвигом пилюль шапки и мягким масштабированием/затуханием сетки папок под декой.
  - Непрерывный 1:1 свайп-морфинг `OneSearchDrawer` и `PromptBar` без перестройки дерева посередине жеста, микро-каскад результатов поиска (`< 160ms` бюджет), пружинное раскрытие `HomeMenu`, интерактивное растяжение pill-dot индикатора страниц от `pager.currentPageOffsetFraction`, живой голосовой Orb (без фоновой нагрузки в покое), тактильный `tactilePress` + haptics на пилюлях шапки, чипах и сегментах `NothingLookPicker`, плавный `animateColorAsState` при смене темы/поверхности и деликатный вход новых сообщений чата без конфликта со стримингом и клавиатурой.
- **Стабильные 120 FPS без фризов (`launcher-120fps-performance`):**
  - Добавление `androidx.profileinstaller` и `app/src/main/baseline-prof.txt` для AOT-прогрева критических путей на `foss` и `play`.
  - Перенос `DotFieldCanvas` на GPU через AGSL `RuntimeShader` (API 33+) с фоллбэком на асинхронный `Dispatchers.Default` bitmap-кэш для API 29–32.
  - Устранение аллокаций `IntArray(2)` / `Rect` и `getLocationOnScreen` в `OneSearchDrawer` `onGloballyPositioned` на каждом пикселе скролла (ленивый расчёт по сохранённым `LayoutCoordinates` только при тапе).
  - Оптимизация `HomeGrid`: `beyondViewportPageCount = 1`, вынос `layout.nativeReserved` из `SideEffect` в `LaunchedEffect`, отказ от по-кадрового `Modifier.layout` re-measure при анимации высоты `AgentDeck`.
  - Устранение переключения `drawerBarActive` на `0.35f` посреди свайпа drawer.
  - Аппаратный GPU-blur (`RenderEffect`) для `Frost` на API 31+ и троттлинг Binder IPC `WallpaperManager.setWallpaperOffsets`.
- **Границы изменения:**
  - Текущая компоновка домашнего экрана (perched Гусь сверху `AgentDeck`, интегрированная шапка, 2×5 сетка папок, 5-слотовый док, `PromptBar` + голосовой Orb) и оба маскота (3D Clay и 2D LED Гусь) сохраняются без перепроектирования.
  - Режим `Omarchy`, существующие пользовательские `style.toml`, форматы папок/дока/виджетов и язык OWL (`Compiler.LEVEL`) не ломаются и не требуют деструктивных миграций.
  - Нативный системный возврат окна приложения в конкретную иконку на жесте Home (`Quickstep` / `RemoteAnimationRunner`) вне скоупа: Android не отдаёт этот API сторонним лаунчерам без системной подписи/root; компенсируется плавным `return-to-home` settle внутри окна лаунчера.

## Capabilities

### New Capabilities
- `nothing-pixel-theming`: Цветовая система Nothing OS × Pixel Dynamic Color без двойного тинта, автоследование системной теме Dark/Light, три режима поверхности (`monet`, `oled`, `glass`), реактивное обновление палитры и встроенный переключатель в `HomeMenu` и `StyleScreen`.
- `nothing-pixel-visual-polish`: Концентрическая геометрия радиусов `NothingTokens`, чистая шапка и чат `AgentDeck` с perched Гусем, круглые маски мини-иконок папок, pill-dot индикатор страниц вместо пунктира, 5-колоночное выравнивание сетки и дока, полировка `OneSearchDrawer`.
- `launcher-expressive-motion`: Единая пружинная хореография анимаций всего лаунчера (return-to-home settle, Split↔Full деки, морфинг drawer и `PromptBar`, интерактивные page dots, `HomeMenu`, `NothingLookPicker`, голосовой Orb, новые сообщения, смена тем) на GPU и с уважением `ANIMATOR_DURATION_SCALE`.
- `launcher-120fps-performance`: Инженерные оптимизации 120 Гц — Baseline Profile + `profileinstaller`, AGSL-шейдер `DotField`, zero-alloc скролл `OneSearchDrawer`, разгрузка `HomeGrid` и `AgentDeck` layout, стабильный `drawerBarActive`, GPU `Frost` и троттлинг `WallpaperManager` IPC.

### Modified Capabilities
<!-- Ни одно принятое требование из openspec/specs/ не меняется; ограничения agent-deck-viewport по непрерывности клавиатуры и бюджета кадров полностью соблюдаются. -->

## Impact

- **Темизация и настройки:** `Style.kt`, `StyleStore.kt`, `AppearancePreset.kt`, `ThemeStore.kt`, `Theme.kt`, `ExpressiveTheme.kt`, `AccentPicker.kt`, новый `NothingLookPicker.kt`, `StyleScreen.kt`, `HomeMenu.kt`, `App.kt`, `MainActivity.kt`.
- **Экраны Home и анимации:** `Motion.kt`, `AgentDeckView.kt`, `AgentDeckStatusBar.kt`, `PromptBar.kt`, `OneSearchDrawer.kt`, `Folders.kt`, `PixelDockStrip.kt`, `HomeGrid.kt`, `Home.kt`, `Launcher.kt`, `LauncherState.kt`.
- **Рендеринг и сборка:** `DotField.kt`, `Frost.kt`, `app/build.gradle.kts`, `gradle/libs.versions.toml`, `app/src/main/baseline-prof.txt`.
- **Локализация:** `app/src/main/res/values/strings_style.xml` и переводы во всех 14 локалях (`ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`) — без нарушения `HardcodedTextTest` и `CommentPolicyTest`.
- **Тесты:** JVM-тесты `StyleTest`, `AppearancePresetTest`, `DotFieldTest`, `DrawerMotionTest`, `NothingLookTokensTest` (новый), `NothingMotionPolicyTest` (новый), `OneSearchGeometryTest` (новый), `HardcodedTextTest`, `CommentPolicyTest`.
- **Разрешения и варианты сборки:** новых Android-разрешений не добавляется (`app/play-permissions.txt` не меняется); `foss` и `play` работают одинаково.
