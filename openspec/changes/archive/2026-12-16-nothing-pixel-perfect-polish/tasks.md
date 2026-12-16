# Tasks

## 1. Системная тема Pixel, режимы поверхности и переключатель тем

- [x] 1.1 Добавить настройки `Style.THEME_MODE` (`auto`, `dark`, `light`) и `Style.NOTHING_SURFACE` (`monet`, `oled`, `glass`) в `Style.kt`, `StyleFile.ALL`, `LauncherStyle` и обратно совместимую сериализацию в `AppearancePreset.kt` (`AppearanceSnapshot`); проверить юнит-тестами `StyleTest` и `AppearancePresetTest` (`./gradlew :app:testFossDebugUnitTest --tests '*StyleTest*' --tests '*AppearancePresetTest*'`).
- [x] 1.2 Реализовать реактивное обновление `Palette.systemPaletteEpoch` и `Palette.systemDark` в `Theme.kt`, `App.kt` и `MainActivity.kt`, функцию `resolveEffectiveLight` (автоследование системной тёмной/светлой теме в Nothing и сохранение поведения Omarchy), а также синхронизацию `SystemBarsEffect` и `OverlayThemeHints`; покрыть чистыми JVM-тестами в `NothingLookTokensTest.kt`.
- [x] 1.3 Перевести `ExpressiveTheme.kt` на чистую систему токенов `NothingSurfaceColors` (`LocalNothingSurfaceColors`) с плавным кросс-фейдом (`animateColorAsState`, мгновенно при `LocalReduceMotion`) для режимов `monet`, `oled` и `glass` без двойного подмешивания `primary`, а также обновить `NothingTokens` (`24.dp`, `16.dp`, `999.dp`); проверить юнит-тестами токенов контраста и маппинга в `NothingLookTokensTest.kt`.
- [x] 1.4 Создать переиспользуемый сегментный переключатель `NothingLookPicker.kt` (`Monet / OLED / Glass` + `Auto / Dark / Light` с анимированной ползущей подложкой `TabPillSpring`, `tactilePress`, haptic и триггером `DotFieldController`) и встроить его в `HomeMenu.kt` (долгий тап на Home с живым превью за меню) и `StyleScreen.kt`; добавить все UI-строки в `res/values/strings_style.xml` и переводы во все 14 локалей (`ar`, `de` строчные/`du`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`) и проверить `HardcodedTextTest`.

## 2. Pixel-perfect полировка Home, AgentDeck, папок, дока и OneSearch

- [x] 2.1 Доработать `AgentDeckView.kt` и `AgentDeckStatusBar.kt` при 100% сохранении perched 3D Clay / 2D LED Гуся и интегрированной шапки: убрать `topGlow` и ручной двойной тинт, сделать чистый верхний fade в `deckFill`, 4 плотные матовые пилюли (`headerPillFill + border`), нейтральную иконку погоды, контрастный `AGY ∨`, радиусы `24.dp / 16.dp / 999.dp`, чистый `primaryContainer` для user-пузырей без цветной рамки и `cardFill + border` для assistant/OpenUI; проверить компиляцию и `AgentDeck*` юнит-тесты.
- [x] 2.2 Доработать `Folders.kt` и `PixelDockStrip.kt`: применить маску `clip(iconShape)` с оптическим отступом на мини-иконках в превью папок, привести радиус и фон открытой папки к `NothingTokens.CardRadius` + `folderFill`, заменить пунктирную черту над доком на интерактивный pill-dot индикатор страниц `HomePageIndicator` и выровнять центры 5 слотов дока строго по 5-колоночной оси сетки; обновить и прогнать `DockFolderHostTest` и `FolderLayoutMathTest`.
- [x] 2.3 Отполировать `OneSearchDrawer.kt` и `PromptBar.kt`: использовать `drawerBg` и `promptBarFill` без двойного тинта и просвечивания Home, снять двойное декоративное кольцо с ячеек приложений, добавить нижний градиентный fade `32.dp`, повысить контраст чипа `agent ∨` и перевести `PromptBar` на капсульную геометрию `999.dp`; проверить сборкой и юнит-тестами `DrawerMotionTest`.

## 3. Единая пружинная хореография анимаций (GPU + Reduce Motion)

- [x] 3.1 Расширить `Motion.kt` профилями `HomeReturnSpring`, `HeaderChipSpring`, `MenuRevealSpring`, `PromptMorphSpring`, `OrbVoiceSpring` и провайдером `LocalReduceMotion` (чтение `ANIMATOR_DURATION_SCALE == 0f`); покрыть политику нулевых анимаций и порогов юнит-тестами в `NothingMotionPolicyTest.kt`.
- [x] 3.2 Реализовать `return-to-home` settle-scale (`0.965f → 1.0f` + alpha в `graphicsLayer`) через `LauncherState.homeReturnEpoch` из `MainActivity.onResume` при возврате из внешнего приложения (`away == true`), а также пружинное раскрытие `HomeMenu` (`MenuRevealSpring` + scrim fade) и тактильный `tactilePress` + haptic на пилюлях шапки `AgentDeck`, кнопках `PromptBar`, чипе `OneSearch` и элементах меню.
- [x] 3.3 Перевести переход `AgentDeck` Split ↔ Full на непрерывный GPU `splitProgress` с синхронным масштабированием perched Гуся (`84.dp ↔ 62.dp`), сдвигом пилюль шапки (`HeaderChipSpring`), затуханием/отдалением сетки папок под декой и корректным ограничением pointer hit-area в Split; добавить деликатную входную анимацию новых сообщений чата/OpenUI (`MessagePopSpring`) с отключением во время IME/стриминга и живую пульсацию голосового Orb исключительно при активной записи (0 кадров в простое); проверить `DrawerMotionTest` и `NothingMotionPolicyTest`.
- [x] 3.4 Доработать непрерывный 1:1 морфинг `OneSearchDrawer` и `PromptBar` по `drawerProgress` (убрав переключение `drawerBarActive` на `0.35f` в `LauncherState.kt`) и добавить микро-каскад появления результатов поиска (шаг `22ms`, общий бюджет `<= 150ms`, без повторного запуска при скролле); обновить и прогнать `DrawerMotionTest`.

## 4. Оптимизации 120 FPS (AGSL, Zero-Alloc, HomeGrid, Frost, Baseline Profile)

- [x] 4.1 Перенести `DotFieldCanvas` на AGSL `RuntimeShader` для Android 13+ (API 33+) в `DotFieldAgsl.kt` / `DotField.kt` (сетка, виньетка, параллакс и до 4 рипплов на GPU с `runCatching` фоллбэком) и перенести генерацию растрового кэша для API 29–32 на `Dispatchers.Default` (никогда на UI-потоке); обновить и прогнать `DotFieldTest`.
- [x] 4.2 Устранить аллокации `IntArray(2)` / `Rect` и вызовы `getLocationOnScreen` в `OneSearchDrawer.kt` (`onGloballyPositioned` хранит `LayoutCoordinates`, экранный `Rect` считается лениво при `onClick`) и покрыть расчёт геометрии запусков в `OneSearchGeometryTest.kt`.
- [x] 4.3 Оптимизировать `HomeGrid.kt`, `Frost.kt` и `Home.kt`: выставить `beyondViewportPageCount = 1`, перенести `layout.nativeReserved` из `SideEffect` в `LaunchedEffect`, добавить GPU `RenderEffect.createBlurEffect` путь в `Frost.kt` для API 31+ (с сохранением фоллбэка для API 29–30) и троттлинг `WallpaperManager.setWallpaperOffsets` (дельта `>= 0.002f`, интервал `>= 16ms` + финальный кадр при остановке скролла); проверить чистыми JVM-тестами логику троттлинга и геометрии.
- [x] 4.4 Подключить `androidx.profileinstaller` в `gradle/libs.versions.toml` и `app/build.gradle.kts`, добавить курируемый `app/src/main/baseline-prof.txt` для критических путей лаунчера и проверить, что `app/play-permissions.txt` и `lintPlayDebug` проходят без добавления разрешений.

## 5. Интеграционная проверка и контроль правил проекта

- [x] 5.1 Прогнать полный набор проверок из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` и убедиться, что `CommentPolicyTest` (без повышения `comment-baseline.txt`) и `HardcodedTextTest` зелёные.
- [x] 5.2 Проверить `git diff --stat` и убедиться, что не затронуты `owl/`, `Compiler.LEVEL`, `app/play-permissions.txt` и сохранённые форматы данных пользователя.

## Workflow follow-up

- После завершения реализации и прохождения всех проверок выполнить `openspec verify` и синхронизацию delta-спек перед архивированием change.
