# Proposal

## Why

Папки приложений на домашнем экране и в доке визуально дёргаются при открытии, закрытии и прерывании жестов, а при большом числе приложений сжимают иконки в одну перегруженную сетку. Одновременно открытие и закрытие папки запускает каскад рекомпозиций всего рабочего стола (`DesktopScreen`, `HomeScreen`, `HomeGrid`, `TiledPage`, `PromptBar`, `PixelDockStrip`), что создаёт просадки кадров на 120 Гц и риск лагов во всём лаунчере.

## What Changes

- Полная переработка анимации, компоновки и жизненного цикла папок экрана и дока до уровня Pixel Launcher (модель `FolderAnimationManager` + `FolderPagedView` на Jetpack Compose):
  - **Точный 0-й кадр без скачков**: единая математика геометрии превью и открытых иконок, захват якоря строго по `IconBadge` без искажения от `tactilePress` и `folderLift`, заморозка якоря на время анимации, плавное угасание подписи папки и точки уведомления на сетке.
  - **Непрерывная 120 Гц физика без «стенки» на `1.0`**: отказ от связки `FolderMorphSpring(0.72) + coerceIn + folderContainerBounceScale + tween(210)` и раздельного перезапуска `Opening → Open`; единая пружинная модель с сохранением скорости при прерывании, аппаратный GPU-клип в `graphicsLayer` и синхронный shared-element полёт 4 превью-иконок без отставания от клипа.
  - **Компоновка Pixel Launcher**: перенос названия папки в нижнюю часть карточки (под сетку и индикатор страниц) и горизонтальная пагинация для больших папок (`4×4`, на компактной сетке `3×3`) с точками-индикаторами, свайпом страниц, автоперелистыванием при перетаскивании к краю и корректным закрытием со 2+ страницы.
  - **Все корнер-кейсы**: отложенное бесшумное закрытие после запуска приложения в `MainActivity.onStop()` (без мигания до старта анимации Android), предиктивный жест «Назад» (`PredictiveBackHandler`), плавный `imeLift` при переименовании без телепорта при уходе клавиатуры и с клэмпом к `safeTop`, пружинное hover-кольцо наведения для создания/сброса в папку (экран и док), устойчивость ключей дока при удалении последней иконки, чистое авторасформирование 1-иконочной домашней папки, блокировка открытия во время свайпа страниц/оверлея/меню, поддержка ландшафта (`SideRail` и вырез камеры), складных экранов (`Cover ↔ Unfolded`, `per == 2`), `ANIMATOR_DURATION_SCALE == 0`, D-pad и TalkBack.
  - **Изоляция производительности всего лаунчера**: полное устранение рекомпозиций `DesktopScreen`, `HomeScreen`, `HomeGrid`, `TiledPage`, `AgentDeckView`, `PixelDockStrip` и `PromptBar` при открытии, анимации и закрытии папок; нулевой простойный оверхед при закрытых папках и 0 рекомпозиций на кадр внутри `FolderPanel`.
- **Границы изменения**:
  - Не меняются форматы хранения `home/dock.json`, `shortcuts`, `layout.toml`, язык OWL и `Compiler.LEVEL`; существующие папки экрана и дока сохраняются без миграций.
  - Не добавляются новые виды элементов в папки дока (Linux, OWL, ярлыки приложений) и не добавляется перетаскивание из меню приложений в папки.
  - Не затрагиваются существующие несвязанные правки в `devicecontrol/`, `AgentDeckView.kt`, `GlanceStore.kt`, `AgentHub.kt` и `Runtime.kt`.

## Capabilities

### New Capabilities
- `launcher-folders`: Единая модель, анимация морфа, пагинация, перетаскивание, жизненный цикл, доступность и изоляция производительности папок приложений на домашнем экране и в доке на уровне Pixel Launcher.

### Modified Capabilities
<!-- None: в openspec/specs/ пока нет принятой спецификации папок. -->

## Impact

- `app/src/main/kotlin/dev/omalauncher/ui/home/`: `Folders.kt`, `FolderLayer.kt`, `FolderSession.kt`, `FolderLayoutMath.kt` (новый), `PixelDockStrip.kt`, `ShortcutTile.kt`, `HomeGrid.kt`, `Home.kt`, `Launcher.kt`, `LauncherState.kt`, `Gestures.kt`, `TerminalTiles.kt`.
- `app/src/main/kotlin/dev/omalauncher/ui/Motion.kt`, `app/src/main/kotlin/dev/omalauncher/MainActivity.kt`.
- Локализованные строки доступности (если понадобятся, например для индикатора страниц папки) во всех `app/src/main/res/values*/strings_home.xml`.
- Юнит-тесты JVM: новый `FolderLayoutMathTest.kt`, расширенные `FolderSessionTest.kt`, `DockFolderHostTest.kt`, `AgentDeckRoutingTest.kt`.
- Новых зависимостей и Android-разрешений не требуется (`PredictiveBackHandler` уже есть в `androidx.activity:activity-compose:1.13.0`); оба варианта сборки (`foss` и `play`) ведут себя одинаково.
