# Tasks

Вся работа выполняется строго в отдельном worktree `.worktrees/pixel-launcher-folders`
на ветке `feat/pixel-launcher-folders`, без изменения основного checkout.

## 1. Единая математика геометрии и пагинации (`FolderLayoutMath`)

- [x] 1.1 Вынести чистые расчёты геометрии и пагинации в `app/src/main/kotlin/dev/omalauncher/ui/home/FolderLayoutMath.kt`: раскладка слотов превью `1..4` (`medallion` и классический стиль), точный `shortcutIconRectInCell` (единый с `ShortcutTile`, с учётом `padding(4.dp)`, реального порога подписи, `fontScale` и `bare && mono`), прямолинейный расчёт `folderPreviewItemTransform` с нулевой ошибкой в `t = 0` и `t = 1`, расчёт компенсации `unscaleRectAroundCenter`, конфигурация страниц `4×4` / `3×3` и `FolderGeometry` с нижним footer и безопасными полями (`safeLeft`, `safeTop`, `safeRight`, `safeBottom`). Написать `FolderLayoutMathTest` (0-px совпадение старта и финиша для 1..4 иконок, `medallion` vs classic, `fontScale`, пагинация, ландшафт `SideRail`, отсутствие воббла и отставания от клипа). Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*FolderLayoutMathTest*'` зелёный.
- [x] 1.2 Подключить единые константы и расчёты `FolderLayoutMath` в `ShortcutTile.kt`, `Folders.kt` (`FolderTile`) и `PixelDockStrip.kt` (`DockFolderCircle`), чтобы закрытые превью и открытые ячейки использовали один источник правды. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*FolderLayoutMathTest*'` и существующие UI-тесты зелёные.

## 2. Изоляция рекомпозиций всего лаунчера и модель `FolderSession`

- [x] 2.1 Изолировать `DesktopScreen`, `HomeScreen`, `HomeGrid`, `TiledPage`, `PixelDockStrip`, `PromptBar` и `SideRailLayer` от чтения `state.folders.hasOpen` в фазе композиции: перевести `Modifier.homeSwipe` (`Gestures.kt`) на ленивую проверку `enabled: () -> Boolean`, перевести `TerminalTiles.editing` на ленивый провайдер / изолированный `snapshotFlow`, убрать избыточное `!state.folders.hasOpen` из `overlayAvailable` в `Home.kt`, передать `folderOpen: () -> Boolean` в `TiledPage`. Проверка: `rg -n 'folders\.hasOpen' app/src/main/kotlin/dev/omalauncher/ui/home` не показывает чтений в теле композиции вне `FolderLayer`; `./gradlew :app:testFossDebugUnitTest --tests '*DrawerMotionTest*' --tests '*ScreenLockTest*' --tests '*CoverScreenTest*'` зелёные.
- [x] 2.2 Обновить `FolderSession.kt` и `LauncherState.kt`: перевести `hasOpen`/`hasVisible` на `derivedStateOf(structuralEqualityPolicy())`, добавить замороженные `openStartRect` и `restAnchorRect` в `OpenFolder`, поднять лимит одновременных `closing` до `3`, добавить `FolderVisualDriver` (покадровый прогресс по ключам без рекомпозиции), добавить `closeImmediately(liftProgress)` и вызвать его из `LauncherState.closeNow()` (который срабатывает в `MainActivity.onStop()`), убрать зависимость анимации от смены фазы `Opening → Open`. Обновить и расширить `FolderSessionTest` и `DockFolderHostTest` (быстрые переключения A → B → C до 3 закрытий, прерывания, `closeNow()` / `onStop()`, сохранение `restAnchorRect`, `closeEmpty`). Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*FolderSessionTest*' --tests '*DockFolderHostTest*'` зелёные.

## 3. Точный якорь, синхронный handoff и hover-кольцо (экран и док)

- [x] 3.1 Исправить захват якоря в `PixelDockStrip.kt` и `Folders.kt`: перенести `onGloballyPositioned` в `DockFolderCircle` строго на `IconBadge(48.dp)`, вычислять немасштабированный `restAnchorRect` (с компенсацией `folderLift`) и актуальный `visualStartRect` в `FolderTile` и `DockFolderCircle`, убрать конфликтующий `0.92×` `PressReboundSpring` на тапе папки, перевести скрытие бейджа и плавное угасание подписи папки и точки уведомления (`t ∈ [0..0.22]`) строго в `graphicsLayer` через `FolderVisualDriver`. Добавить блокировку открытия папки при `pager.isScrollInProgress`, `state.overlayActive`, `state.drawerDragging` или `state.drawerShown`. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*FolderSessionTest*' --tests '*FolderLayoutMathTest*'` зелёные.
- [x] 3.2 Добавить пружинную hover-анимацию кольца-превью (`animateFloatAsState` с `spring`) при наведении перетаскиваемой иконки на `DockFolderCircle`, `FolderTile` и `ShortcutTile` (при `arrange.grouping`), а также синхронизацию `dockFolderBounds` и `DockFolderRef.index` при удалении последней иконки папки дока. Добавить тест стабильности сдвига индексов дока при удалении папки в `DockFolderHostTest`. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*DockFolderHostTest*'` зелёный.

## 4. Анимация морфа, GPU-клип, нижний footer и пагинация (`Folders.kt`, `FolderLayer.kt`, `Motion.kt`)

- [x] 4.1 Обновить `Motion.kt` и `FolderPanel` в `Folders.kt`: заменить `FolderMorphSpring(0.72) + coerceIn + folderContainerBounceScale + tween(210)` на единую C²-гладкую пружинную модель (`FolderOpenSpring`, `FolderCloseSpring`) с сохранением скорости при прерываниях и мгновенным завершением при `ANIMATOR_DURATION_SCALE == 0`; перевести обрезку и тень карточки на единый аппаратный `graphicsLayer` (`clip = true` и параметрическая `Shape`, с плавным переходом `ExpressiveIconShape` и без фантомного круга в классическом стиле); реализовать прямолинейную хореографию 4 превью-иконок, фазовое появление иконок `5..N`, подписей и footer, плюс плавную анимацию ресайза карточки при изменении числа приложений. Обновить соответствующие проверки в `AgentDeckRoutingTest.kt`. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*AgentDeckRoutingTest*' --tests '*FolderLayoutMathTest*'` зелёные.
- [x] 4.2 Реализовать компоновку Pixel Launcher в `Folders.kt` и `FolderLayer.kt`: перенести название папки в нижний `FolderNameFooter` (под сетку и точки страниц), добавить горизонтальную пагинацию `HorizontalPager` (`4×4` / `3×3`) с индикатором страниц, автоперелистыванием при перетаскивании к левому/правому краю карточки и корректным закрытием со страницы `p > 0` (затухание текущей страницы + сворачивание 4 превью-иконок страницы 0 в бейдж). Добавить локализованные строки доступности для индикатора страниц во все `app/src/main/res/values*/strings_home.xml` (если требуются) и проверить `HardcodedTextTest`. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*HardcodedTextTest*' --tests '*FolderLayoutMathTest*'` зелёные.

## 5. Корнер-кейсы жизненного цикла, IME, предиктивный «Назад», ландшафт и доступность

- [x] 5.1 Реализовать оставшиеся корнер-кейсы в `FolderLayer.kt`, `Folders.kt`, `Home.kt` и `MainActivity.kt`:
  - убрать мгновенный `closeAfterLaunch` при запуске стороннего приложения из папки (закрытие происходит бесшумно в `MainActivity.onStop()` → `state.closeNow()`);
  - подключить `PredictiveBackHandler` с интерактивным `backProgress`/`backEdge` строго в `graphicsLayer` карточки и скрима;
  - перевести `imeLift` на плавное отслеживание реального `WindowInsets.ime` до полного ухода клавиатуры с клэмпом к `safeTop`, автовыходом из `naming` при скрытии клавиатуры системой и фиксацией имени первым тапом вне панели;
  - перенести очистку исчезнувшей/расформированной папки из тела `@Composable` в `LaunchedEffect` и обработать чистое закрытие 2-иконочной домашней папки при расформировании;
  - добавить корректные `safeLeft`/`safeRight`/`safeTop`/`safeBottom` для ландшафта (`SideRail`), выреза камеры и `per == 2`, а также мгновенное чистое закрытие при изменении размера окна / смене экрана (`Cover ↔ Unfolded`);
  - настроить модальную семантику TalkBack и фокус D-pad для открытой папки.
  Добавить JVM-тесты для IME-клэмпа, расформирования, `safeInsets` ландшафта и предиктивного бэк-трансформа в `FolderLayoutMathTest` и `FolderSessionTest`. Проверка: `./gradlew :app:testFossDebugUnitTest --tests '*FolderLayoutMathTest*' --tests '*FolderSessionTest*' --tests '*DockFolderHostTest*'` зелёные.

## 6. Интеграционные проверки репозитория

- [ ] 6.1 Прогнать все обязательные проверки из `AGENTS.md` внутри worktree `.worktrees/pixel-launcher-folders`:
  - `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar` (включая `HardcodedTextTest` и `CommentPolicyTest`, baseline комментариев не повышен);
  - `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`;
  - `git diff --check` и проверка, что `git status` основного checkout не затронут.
- [x] 6.2 Провалидировать OpenSpec change и сверить фактическое поведение со спецификацией: `./scripts/openspec validate pixel-launcher-folders --strict`.

## Workflow follow-up

- По отдельному запросу пользователя собрать и установить `fossDebug` APK на Pixel 10 Pro (`scripts/deploy-foss.py`) или эмулятор с проверкой `dumpsys gfxinfo dev.omalauncher framestats` и покадровой видеозаписью открытия, закрытия, прерываний, пагинации, IME и предиктивного «Назад».
- По отдельному запросу пользователя выполнить коммиты в ветке `feat/pixel-launcher-folders`, ревью/слияние и архивацию OpenSpec change (`openspec archive`).
