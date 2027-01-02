# Architecture

How Omalauncher is put together, for anyone working on it.

An Android home-screen launcher that runs Arch Linux ARM under proot and acts
as its Wayland compositor. The home screen (widgets, pinned apps, the bar
and its app list) is Jetpack Compose; every Linux window opens as its own Android task,
so it gets a Recents card and behaves like a separate app.

Linux is optional. Without it the launcher still has Omarchy's themes and
wallpapers, Android apps from the bar and the widgets that don't run commands.
Everything else is offered as an install from settings › linux and wherever
it appears: Linux apps, terminal widgets, coding agents, pacman and Files.
Widgets that need Linux (`Program.needsLinux`: cmd, stream and file sources that aren't `optional`, `Terminal`,
run/terminal/app actions, `requires`) show as placeholders in their cells until
it's installed. Removing Linux deletes `files/arch` only.

Launcher data that the guest also uses lives outside the rootfs and is bound
into it by proot (`storage/LauncherData.kt`), so installing or removing Linux
never touches it: `files/omarchy` is `~/.local/share/omarchy` and
`files/widgets` is `~/.config/omalauncher/widgets`.

## Source layout

Paths are under `app/src/main/kotlin/dev/omalauncher/` unless they start with
a module folder; the OWL language is under
`owl/src/main/kotlin/dev/omalauncher/widgets/`.

- the package root: the `Application`, `Runtime` (the one object that holds
  the launcher's services and wires them together), and the activities and
  services the manifest names (but `theme/OmarchyWallpaperService` and
  `widgets/runtime/MediaListener`). Their class names are public (the home-screen
  choice, pinned shortcuts, `am start`), so they stay where they are
- `app/src/main/cpp/wlbridge.c`: JNI for unix sockets with fd passing, shm
  mapping, per-surface pixel stores, and compositing them into a window's
  `ANativeWindow`
- `app/src/main/cpp/scene3d.c`: a 3D scene's work per triangle, a port of the
  Kotlin in owl's `Space3d.kt` that gives the same numbers (`SceneNativeTest`);
  `Scene3d` takes it as its `SceneKernel` and works without one
- `app/src/main/cpp/mesh3d.c`: building a mesh (smooth corner normals, the
  `Bsp` tree, reading OBJ files), in the same library; owl's `MeshKernels`
  holds it, set in `App`, and the Kotlin it ports runs where it isn't set
  (`MeshNativeTest`). The native tests build the C for the machine they run
  on (`HostNative`) and are skipped without a compiler
- `app/src/main/cpp/pixels.c`: frost's blur and icon masks, with the Kotlin
  kept as the fallback (`PixelsNativeTest`)
- `app/src/main/cpp/procstat.c`: `ProcShim`'s count of CPU time, with the
  Kotlin kept as the fallback (`ProcStatNativeTest`)
- `app/src/main/cpp/pty.c` and `vt.c`: the built-in terminal's pseudo-terminal and its screen,
  libghostty-vt (`scripts/fetch-ghostty-vt.sh`); without that library `noterminal.c` stands in and
  there is no built-in terminal
- `app/src/main/cpp/aap.c`: the classic L2CAP socket `android.airpods` talks AAP on
- `terminal/`: the built-in terminal's session, pty and screen (`TerminalSession`, `PtyNative`,
  `Vt`) and its keys; `ui/terminal/` draws it (`NativeTerminalView`, the glyph atlas, box drawing)
- `wayland/`: the Wayland server in Kotlin (wl_compositor, wl_shm,
  wl_subcompositor, wl_seat, wl_output, wl_data_device_manager, xdg_wm_base, xdg-decoration,
  KDE server decoration, and
  text-input-v3 for where a client's text cursor is) and
  `WindowRenderer`, which draws one window into its activity's SurfaceView
  (or, for a widget's `Terminal`, into a TextureView in the tile)
- `linux/`: proot, the rootfs setup and its update steps, pacman, coding
  agents, the optional OpenCode GigaChat-4 loopback bridge (`GigaChat*`,
  `OpenCodeConfigSync`), and the bridges to Android (audio, URLs, /proc)
- `ui/`: Compose. The package itself holds what every screen shares (the
  palette, panels and dialogs, icons, key focus, the keyboard); `home/` is the
  home screen, the bar and its app list, folders and tiles; `settings/` the
  settings pages and first-run setup; `files/` Files and the editor;
  `store/` the widget store and sharing; `voice/` the Voice screen
- `voice/`: what Voice runs on: its session with an agent, the agents' links,
  speech to text (the phone's recognizer or Parakeet) and text to speech
- `assistant/`: durable assistant tasks (`AssistantTaskStore`), isolated
  restricted task execution (`TaskRunner`, `TaskRunPolicy`, `TaskArtifactStore`),
  source reading (`TaskSourceReader`, `TaskDiscovery`), background scheduling
  and recovery (`TaskCoordinator`, `TaskWakeScheduler`, `TaskDelivery`)
- `digitalassistant/`: system digital assistant surface on top of any app
  (`vis/` `VoiceInteractionService`/`VoiceInteractionSession`/`RecognitionService`,
  `VisComposeHost`, `VisTouchRegion`, `VisKeyboardConnection`, `ScreenContextCapture`),
  second-order spring physics and cornerless C²/C¹ liquid geometry (`physics/`),
  versioned settings and overlay state (`state/`), Compose rendering (`ui/`),
  and integration with `VoiceSession`, `AgentHub`, `TaskCoordinator`, and
  `DeviceOverlayHost` (`bridge/`)
- `apps/`: the phone's Android apps, their shortcuts, usage and icon packs
- `net/`: HTTPS with pinning, WebSocket, the local network
- `overlay/`: leftmost feed overlay client (`OverlayClient`, `OverlayProviders`, `OverlayGesture`) speaking the standard Launcher3 `WINDOW_OVERLAY` / `ILauncherOverlay` AIDL protocol (`app/src/main/aidl/com/google/android/libraries/launcherclient/`) with Pixel Launcher's `DragLayer` scroll/fade physics, automatic provider discovery, theme hints and honest connection status in `StyleScreen`
- `storage/`: the launcher's own data directories (`LauncherData`) and the
  phone's folders and shared storage that Files and Linux reach
- `system/`: small Android helpers (notifications, broadcasts, permissions,
  URLs and sharing, the app language)
- `widgets/`: the widget engine (`render/` draws nodes, `runtime/` holds a
  running widget and its `android.*` sources); the language itself, its
  compiler (`lang/`) and the store's checks (`market/`) are in the `owl` module.
  A widget's state and sources live in its `WidgetInstance`, which runs while
  its page or a neighbour is on screen, but the pager composes only the
  current page: a node drawn in Kotlin loses its `remember` state when its
  page is swiped away, and keeps anything lasting in the instance
- `theme/`: Omarchy themes, applied to the launcher and the guest
- `upgrade/`: how installs follow app updates (see below)

## Rendering

A client's commit copies only the damaged rectangles of its shm buffer into
the surface's pixel store, outside the server lock, and hands the buffer back
right away. Each window's `WindowRenderer` runs on its own thread: at vsync it
snapshots the surface tree, redraws only the dirty region of the SurfaceView
(everything, if a surface moved or appeared), posts, and then sends the frame
callbacks. The SurfaceView has a few buffers that take turns, and the whole
window is locked each time: locking only the dirty region makes Android copy
the rest of the frame from the buffer on screen, which cost more than the
drawing. `BufferDamage` keeps what each buffer missed while the others were
drawn, and that is what gets repainted. Hidden windows get no frame callbacks, so their clients stop
drawing.

## Browser tiles

A widget's `Browser` node draws an Android System WebView inside the tile
(`ui/BrowserView.kt`), not a client of the Wayland compositor. Nothing runs in
the guest, so a file with a Browser needs no Linux, and its frames go into the
tile the way any other view's do. What the page may reach is decided there and
nowhere else: https only, no file or content access, script and DOM storage only
when the node asks for `js`, and no JavaScript bridge. Every Browser in the app
shares one WebView profile, so cookies and sign-ins are shared between tiles.
Home's input owner, `TerminalTiles`, takes a Browser tile in as it takes a
terminal: the page's view takes no touch until the tile is tapped
(`TileWebView.dispatchTouchEvent` says so), so a swipe still turns the page and
a long press still lifts the tile. The tap that gives it the tile, a tap
outside it, a page turn and Back are the same code path a terminal's and a
widget's text field are, and the page is what the home screen lifts above the
keyboard. A field in the page keeps the WebView's own IME connection.

## Android widgets

Обычные Android-виджеты размещаются как `NativeWidgetItem` рядом с OWL-плитками,
приложениями и папками. `appwidgets/NativeWidgetHost` принадлежит `Runtime` и
использует один постоянный `hostId`. `MainActivity` запускает системные bind/configure
и связывает прослушивание обновлений с видимостью рабочего стола. `NativeWidgetTile`
показывает настоящий `AppWidgetHostView` через Compose `AndroidView`. Наблюдение
касания в Initial pass выбирает направление после системного порога движения:
горизонтальное получает pager, вертикальное остаётся содержимому. При передаче
жеста страницам Compose отменяет дочернее нажатие; удержание отменяет его перед
выделением плитки. Выделенная плитка редактируется сеткой.
`NativeWidgetContext` сохраняет исходный IntentSender и параметры запуска
RemoteViews, добавляя публичными SDK API разрешение запуска от видимого
отправителя на Android 14+. На Android 16+ используется ALLOW_IF_VISIBLE.
Это применяется и к broadcast-действиям, из которых приложение открывает Activity.
Освобождение view или остановка Activity не удаляют системный экземпляр.

`NativeWidgetCatalog` получает провайдеров доступных профилей через публичный
`AppWidgetManager`. Локальная идентичность провайдера — компонент и serial профиля.
Каталог отделён от OWL; быстрые входы в меню значков используют тот же экран с
фильтром. Новый пункт меню не расширяет OWL `appAction` / `AppHit.actionWords`.
Данные каталога и превью загружаются вне главного потока; профили и признак скрытого
провайдера учитываются при выборе.
Выдача обновляется при открытии, возврате и изменении приложений или состояния профилей.

`NativeWidgetFlow` ведёт выделение ID, привязку, обязательную настройку и размещение.
Текущая попытка сохраняется перед системным экраном; его результат проверяется
по request code, ID, компоненту и профилю. Отмена нового добавления освобождает ID,
отмена повторной настройки оставляет готовую плитку. Прерванное удаление сохраняет
намерение до успешного освобождения ID и всех размещений. Временно заблокированный
профиль не считается удалением. Очистка проверяет только собственный host и
не использует `deleteHost` / `deleteAllHosts`.

`WidgetEngine.nativeStore` хранит записи и незавершённую попытку через `Versioned`
и атомарную запись в `noBackupFilesDir/native-widgets.json`. Отсутствие файла на
старой установке означает пустой реестр. Файл живёт вне Linux, переживает обновление
APK и не переносит системные ID обычным backup на другой телефон. Один неисправный
элемент не отбрасывает исправные записи.

`layout.toml` версии 2 добавляет `{ native_widget = "android-widget:<local key>",
x = 0, y = 0, w = 2, h = 2 }`. В нём нет системного `appWidgetId`: ссылка только
размещает известный локальный экземпляр. Незнакомая ссылка даёт заглушку и запись
в `errors.txt`, без allocate/bind. Читатель формата 1 сохранён, вместе с OWL,
приложениями, папками, дополнительными верхними ключами и секциями экранов.
Неупомянутые зарегистрированные виджеты сохраняются, как OWL-файлы; коллизия
с явно размещённой плиткой освобождает их клетку для обычного поиска свободного места.
Их удаление из UI освобождает ID. Язык OWL и `Compiler.LEVEL` не меняются.

Размеры рассчитывает `NativeWidgetSizing`: учитываются реальная геометрия клетки,
отступы, dp-минимумы, допустимые оси и максимумы. После успешной настройки выбирается
первая свободная область исходной страницы, следующая страница либо новая последняя.
Слишком большой виджет не сжимается ниже ограничений провайдера. Смена ориентации,
сетки или экрана не удаляет экземпляр; при невозможности отобразить его допустимый
размер используется заглушка.
Размещение учитывает область AgentDeck. Если виджет переносится на следующую страницу,
пустая первая страница сохраняет AgentDeck на своём месте; формат 2 сохраняет эту страницу
явно. Восстановление незавершённого размещения ждёт загрузки каталога и геометрии сетки.

## GPU acceleration

Opt-in, in settings › linux. The device node picks the driver. Mali (v10+:
Pixel 7 and newer, recent MediaTek) uses the pinned PanVK-kbase driver on
`/dev/mali0`, from zenithblue-oss/panvk-kbase-android. Adreno 6xx and newer
use the pinned Turnip KGSL driver on `/dev/kgsl-3d0`, the Arch
`vulkan-freedreno` package from lfdevs/mesa-for-android-container
(turnip-26.3.0-devel-20260824). The model comes from
`/sys/class/kgsl/kgsl-3d0/gpu_model`. An older Adreno, or a model that cannot
be read, is not offered. Arch's own Mesa talks to DRM, so it would not see
`/dev/kgsl-3d0`. Both blobs are checked against their sha256 and installed
under `/usr/local`, and both ICD manifests live under
`/usr/local/share/vulkan/icd.d`, which pacman does not own. A download that
fails deletes its temp files on the way out. Turning one on also installs
Mesa and the Vulkan loader with pacman. OpenGL is zink. On both Adreno and Mali the guest
uses a patched Mesa 26.2.4 (`scripts/mesa/0001-egl-wayland-keep-zink-on-shm.patch`, and
`0002-zink-acquire-swapchain-resolve-before-use.patch` for zink acquiring a swapchain image it hasn't):
the compositor only offers `wl_shm`, stock Mesa clears zink after the Wayland
DRM path fails, and the shm buffer stays black while frames still count.
`MESA_LOADER_DRIVER_OVERRIDE=zink` keeps zink set so kopper presents through
Vulkan WSI. The patched libraries live under `/usr/local/omalauncher-mesa`,
off the default linker path. Frames still arrive as wl_shm buffers
(`MESA_VK_WSI_DEBUG=sw`), so the compositor is the same either way.

`linux/Gpu.kt` only switches guest apps to the GPU (`Proot.graphicsEnv`)
after a check passes (vulkaninfo finds PanVK or Turnip, eglinfo gets zink),
and checks again after every system update; if that fails, the ICD manifest
is removed and apps render in software (llvmpipe). Software mode sets `LIBGL_ALWAYS_SOFTWARE=1`, and `VK_ICD_FILENAMES` and `VK_DRIVER_FILES` to
lavapipe's manifest alone (`LAVAPIPE_ICD`), so the loader does not scan the default ICD
directories and a GPU driver left behind can't be picked, while Vulkan apps still run on the CPU. The loader prefers `VK_DRIVER_FILES`, so turning the GPU on
sets both names to the real manifest. The check unsets the software values
before it exports those. Settings offers a
retry. One app can opt out with `GALLIUM_DRIVER=llvmpipe app`. Terminal apps
(foot) draw on the CPU and
don't change.

## Updates

The app writes into the rootfs and keeps state of its own, so an update must
reach existing installs without breaking them. There are four mechanisms:

- **Rootfs steps** (`linux/Bootstrap.kt`): an ordered list of idempotent steps
  (`/etc` configuration, packages, the keymap, cliamp).
  Each one's id is recorded once it succeeds (`files/rootfs-steps.json`). To
  change what a step does on existing installs, give it a new id, for example
  `packages-1` → `packages-2` after changing the package list. A fresh install
  runs every step in the background, with progress in settings › linux and
  the notification. After an update, new offline steps before the first pending network step run before Linux
  starts, and steps that need the network run in the background. Their progress and failures show in settings, and they retry on
  the next start.
- **Launcher-provided files** (`upgrade/ManagedFiles.kt`): shims, desktop
  entries, default configs, default widgets, the style defaults and the widget docs. Every file written is recorded
  with its hash: the launcher's own (default widgets) in
  `files/launcher-managed.json`, the guest's in `files/managed.json`, which
  only syncs while Linux is installed and is forgotten with it.
  - `Owned` files (plumbing) always match the APK.
  - `Seeded` files are defaults the user may edit. They are updated only while
    unchanged since we wrote them, and never brought back once deleted.
  - Files dropped from the APK are deleted if they're unchanged.
  - The sync runs on every start and only hashes files when nothing changed.
- **Saved data** (`upgrade/Versioned.kt`): preferences and JSON files are
  stored as `{"v": N, "data": …}`. A format change bumps `N` and adds a
  migration step to the reader. Entries are parsed one at a time, so a bad
  one is skipped instead of losing the rest. Durable assistant tasks live
  outside `files/arch` in `files/assistant/state.json` (`Versioned` v1,
  single atomic write serialized through `AssistantTaskStore`, read-only
  protection if a newer unknown schema version is detected after a downgrade),
  with source indexes in `files/assistant/source-index.json` (`Versioned` v1)
  and host-written text artifacts under
  `files/assistant/results/<taskId>/<runId>/`. Existing installs upgrade with
  background runs and proactive notifications off by default; removing or
  stopping Linux cancels active task runs and stops scheduling while keeping
  saved task state and results readable in the native task sheet.
- **Widgets**: `Compiler.LEVEL` in the owl module is the language version.
  Widgets that need a newer one declare `meta { owl: N }`, and store entries
  carry it. An older launcher then shows "needs a newer launcher" instead of
  failing. Bump the level with every addition a widget could depend on. The
  store's `index.json` format number only changes for incompatible changes.

**System updates** (`linux/SystemUpdates.kt`) are the user's own: pacman
packages and the tools mise installed (the coding agents). The launcher
checks at most every 6 hours while it's on screen: pacman against a private
copy of the databases in /tmp, so the real ones and pacman's lock are
untouched, plus `mise outdated`. When updates are pending, a dot shows on the
app list's settings gear. "update all" in settings runs `pacman -Syyu` and then
`mise upgrade` as one job. Nothing updates automatically.

**The launcher itself** updates through whatever installed it. The `play`
build flavor asks Google Play when settings opens (`LauncherUpdates.kt` in
`app/src/play`) and lists a newer version in the same updates box; its
"update" opens Play's own update screen. The `foss` flavor (GitHub releases,
F-Droid) has a twin of that class without Play's closed-source library: it
asks GitHub's releases API instead (at most hourly) and "update" opens the
release page. Installs made by an F-Droid client never ask; F-Droid updates
them.

Pinned versions: `ThemeStore.OMARCHY_REF` (the Omarchy commit) and
`CLIAMP_VERSION` in `Bootstrap.kt`. Changing the first makes every install
download the new themes on its next start (`ThemeStore.ensureRelease`, with or
without Linux); rerun `scripts/fetch-theme-colors.sh` with it, since first run
fetches only the picked theme's colors and first background by the names that
script bundles, and the download fetches the files it lists in
`assets/omarchy-files.txt` one by one (about 80 MB, where the repo's tarball
is 180), keeping what arrived across interrupted attempts. Changing the second updates Linux installs through the steps
above.

Guest processes die with the app, so the Wayland protocol, the socket and the
guest environment carry no state across an update. A guest command's leftover
children die when it exits (`--kill-on-exit`), except an app's, whose command
may only start it (`Proot.process`, `Runtime.launchApp`).

Пётр, настройки и рабочий стол используют один `App.runtime`. Первый действительный
вызов ассистента после разблокировки вызывает `Runtime.start()`. Регистрация
службы, служебный показ виртуальных экранов и повторный захват контекста сами
Linux не запускают. `rootfsReady` означает наличие файлов. Вызов агента ждёт
`awaitLinuxReady()` до завершения подготовки proot, провижининга, мостов,
настройки маршрута и загрузки агентов. Остановка, отмена и удаление меняют
поколение запуска. `AgentHub` дополнительно проверяет доступность туннеля
выбранного агента. Состояние `LinuxService` учитывается отдельно от готовности
гостя. Успешный `startForeground` подтверждает работу службы, отказ допускает
повтор из видимой панели.

Settings › Linux can stop an installed Linux (`Runtime.stopLinux`): every
guest process is killed, the foreground service goes, and `Proot.process`
refuses to start another until it's started again. The `linux_stopped`
preference keeps it stopped across restarts; meanwhile the Wayland server and
the bridges stay up, and whatever needs Linux opens its settings.

## Assistant tasks and restricted agent runs

Durable assistant tasks live outside the chat transcript and outside `files/arch`
in `files/assistant/state.json` (`Versioned` v6), with legacy source read indexes in
`files/assistant/source-index.json` (`Versioned` v1) and host-written text
artifacts (`md`, `txt`, `json`, 256 KiB by default, up to 512 KiB for call results) under
`files/assistant/results/<taskId>/<runId>/`. `Runtime` owns the single
`TaskCoordinator` instance; UI (`AgentDeckView`, `AssistantTaskSheet`), the
read-only `omalauncher tasks list/show` bridge, and WorkManager's
`AssistantWakeWorker` all serialize mutations through that single coordinator.

По сроку и по команде «Сейчас» координатор атомарно сохраняет запуск
`CLAIMED`. До передачи во вкладку он привязывает исполнителя и фиксирует
`RUNNING`. После сбоя повторять автоматически можно только заведомо
неотправленное поручение. Если действие могло состояться, нужен результат
или сверка. Незакрытый вопрос, незавершённое чтение и частичный результат
остаются открытыми. В v6 неоднозначные старые итоги доступны для сверки
без повторной отправки.

Когда для ответа нужна деталь с неизвестным источником, `memory_read` с
`scope=context` и `omalauncher tasks context` используют один поиск
по доступным чатам, карточкам звонков и состоянию дел. Поиск по фрагменту
учитывает сохранённые реплики. Связи задают идентификаторы поручения,
попытки и звонка. Это чтение по запросу без фонового копирования истории.
Результат из прошлого не заменяет свежую проверку.

Голосовой инструмент `manage_tasks` читает те же дела через `CallTaskDirectory`.
Выбор действует в пределах одного звонка. Он привязан к владельцу, ревизии,
правам и конкретному запуску. При массовой остановке состав группы фиксируется
в момент запроса. Для активного поручения используется `CallWork`, для фонового
исполнения — отмена корутины запуска в `TaskCoordinator`. Новые попытки и
проверки сохраняют ссылки `retryOf` и `verificationOf`, исходный итог остаётся
в истории. Старые записи читаются без ссылок. Проверка не разрешает команды
изменения телефона. Остановка не гарантирует отмену внешней операции.

Настройки проактивности принадлежат владельцу. `FollowThrough` хранит общую
политику, исключения по устойчивому ключу переписки, предыдущую версию,
отложенные предложения и историю решений. Один обработчик в `TaskCoordinator`
обслуживает агентский мост `omalauncher tasks preferences` и голосовой
`manage_preferences`. Одноразовые напоминания и факты остаются в своих
хранилищах. Смена правил не отменяет выполняющиеся задачи.

Домашний AgentDeck ждёт свободного окна без активного звонка, черновика и
прокрутки. `nextFollowUp` выбирает один вопрос. Общий лимит для чатов и
звонков составляет два показа в день. Включить вопросы голосом можно через
`manage_preferences` с `voice=true` в общих правилах или в конкретном чате.
По умолчанию в звонке Пётр молчит до обращения. После состоявшегося обмена
репликами `SpokenSuggestion` ждёт паузы и резервирует слот. Прерванное
воспроизведение освобождает резерв. Повторный ответ, двойное нажатие или
одновременный выбор с другой поверхности проверяются по одному ключу.
Неоднозначный ответ не запускает действие.

В меню «Дела» владелец выбирает источники. Отдельно подключаются разговор
и все сохранённые разговоры конкретного агента. Миграция v3 → v4 сохраняет
узкую область доступа старого разрешения. Идентификатор `followKey`
отличает две вкладки одного агента. `AgentHubChatProvider` связывает
сохранённую и открытую сессию. Звонок попадает в обзор после записи
сводки. Сырая расшифровка в обзор не поступает.

Чтение отделено от подтверждения. `TaskCoordinator` сохраняет ожидающую
пачку, сверяет владельца, версию правил, состояние источников и актуальность
пачки перед записью. Позиции `committedSources`, изменения задач и
публикации фиксируются вместе. После перезапуска можно повторить чтение.
`TaskDiscovery` изолирует область каждого запроса к модели, заменяет
идентификаторы непрозрачными ссылками и требует дословное основание.
Обнаруженная просьба остаётся кандидатом. Перед выбором `FollowReview`
заново читает доступные факты. Неизвестный исход внешнего действия
разрешает только сверку по исходной операции. Черновик остаётся на устройстве.
Результат сверки доступен в исходном разговоре при совпадении версии,
владельца и действующих разрешений.

Для выбранных календарей и отдельных веток SMS проверяются объявление
Android-разрешения, фактический доступ и привязка аккаунта или собеседника.
Список SMS читается по нажатию без тел сообщений. Остальные подключения
читают локальные файлы через `ExternalSourceAdapters`. Поддержаны ленты
`*.petr.json`, почта `.eml`, `.mbox` и `*.mail.json`, выгрузки переписок
`*.chat.json`, календарей, трекеров, `*.openclaw.json` и `*.vps.json`.
Свежесть здесь зависит от обновления файла поставщиком. `EvidencePage`
проверяет область, версии, полноту и срок сигналов. Доступ на чтение
не даёт прав отправлять сообщения или управлять узлами.
`TaskTrace` фиксирует коды причин и счётчики без содержимого переписок.

В звонке `delegate_task` разделяет новую проверку, ход поручения и чтение
прошлого ответа. Для нового запроса о текущем внешнем факте агент получает
инструкцию проверить источник заново. `active_prior_tasks` содержит только
связи с активной работой. По точному идентификатору `CallWork.control`
возвращает текущий этап, проверенный частичный результат, план, препятствие
или вопрос, если они есть. События шагов не порождают реплик. Прошлые
результаты доступны по запросу через `CallHistory`. Выбор намерения делает
Realtime, исполнитель проверяет ограничения перед запуском.

- **Isolated launch**: `voice/AgentConnectionFactory.kt` extracts the process
  spawning mechanics from `AgentHub.create` so `TaskRunner` opens a separate
  agent process/session with an explicit `RunOrigin` (`USER_MANUAL`,
  `DISCOVERY`, `BACKGROUND_FOLLOW_THROUGH`) without touching active tabs,
  `sessionId`, `PromptQueue`, approval queues, or user turn counters.
- `TaskBackendResolver` проверяет версию CLI вне главного потока.
  Для анализа и черновика `SNAPSHOT_ONLY` нужен проверенный Claude с
  отключёнными инструментами и MCP. `RESTRICTED_RESEARCH` допускает также
  поддерживаемый Codex. При недоступной модели обработка структурированных
  событий продолжается, неподтверждённое чтение моделью остаётся ожидающим.
  AGY, Codex, Claude и OpenCode могут быть источниками независимо от
  исполнителя анализа. Обычный агент вкладки сохраняет свои настройки.
- **Scheduling, gating, and recovery**: background follow-through and task
  notifications are OFF by default on both fresh installs and upgrades. When
  explicitly enabled, `WorkManagerTaskWakeBackend` schedules one unique 1-hour
  periodic job (`omalauncher_assistant_tasks_periodic`) and coalesced event
  re-evaluations without adding Play permissions (`RECEIVE_BOOT_COMPLETED` and
  `WAKE_LOCK` are removed in the merged manifest). WorkManager execution is
  best-effort under Android Doze and battery constraints; overdue triggers
  coalesce into one evaluation. Gating enforces user-interaction priority,
  1 active background run app-wide, max 3 background runs per rolling 24 hours,
  180s / 16 ops / 24 KiB context / 64 KiB output per run, no-progress backoff
  (1h → 6h → pause until new signal/user decision), quiet hours 22:00–09:00,
  and crash recovery reconciling already-written artifacts before claiming new
  work.
- При обрыве транспорта в ограниченной фоновой проверке `TaskCoordinator`
  сохраняет время повтора. `WorkManagerTaskWakeBackend` планирует работу
  с доступной сетью через 30 и 60 секунд. Перед запуском сверяются идентификатор,
  ревизия и время, действуют обычные ограничения и суточная квота.
  Переключение сети меняет проверку готовности `ProxyDaemonSupervisor`.
  Действующий процесс сохраняется до выхода или явной остановки.
- **Stop and rollback**: turning off background follow-through, stopping Linux,
  or removing Linux cancels unique WorkManager jobs and active task runs while
  keeping `files/assistant/` readable in `AssistantTaskSheet`. Downgrading to
  an older APK ignores `files/assistant/`; opening a newer unknown schema
  version switches `AssistantTaskStore` into read-only mode so newer data is
  never overwritten.

## Speech

`voice/Speech.kt` turns speech into text for Voice, the prompt bar and
widgets' dictation. It listens with Parakeet (`Parakeet.kt`) when the user has
downloaded it in the voice settings and the language is one of its 25;
otherwise with the phone's recognizer: Google's on-device one first, then the
default `RecognitionService`, then a "speak now" screen. Parakeet is NVIDIA's
Parakeet TDT 0.6B v3 run by sherpa-onnx on the CPU: the launcher records the
microphone itself, Silero VAD splits phrases and each is decoded whole, with
the unfinished phrase decoded again for the live text. `ParakeetModel.kt`
downloads its 670 MB (resumable, SHA-256 checked) into `noBackupFilesDir`.
sherpa-onnx isn't on Maven: `scripts/fetch-sherpa.sh` builds its AAR from
source into the gitignored `app/libs`, linked against onnxruntime's Android
release. The model loads on a tap with the microphone
already open, and stays loaded while Voice is in sight.

### Локальный голосовой режим GigaEdge

При `-PlocalEdge=true` Gradle выбирает `src/withEdge`, проверяет AAR и добавляет манифесты моделей. Без флага выбирается `src/withoutEdge`. `AssistantVoice` хранит два набора назначений в `assistant-voice/settings` v1. Пётр использует свой набор, рабочий стол и Voice Mode разделяют второй. Источник проверки говорящего независим от движка. До явного выбора `Auto` сохраняет старые флаги `EdgePrefs` из `edge-voice/settings` v1. Явный локальный выбор исключает автоматический переход на сетевой движок.

1. `EdgePack` получает локальный ZIP через системный диалог либо через `ModelFiles` из настроенного при сборке HTTPS-каталога. Список файлов, размеры и SHA-256 берутся из APK. Установка в `noBackupFilesDir` проверяет граф до переключения активного каталога. Пакеты ASR и VITS независимы.
2. Ручной ввод вытесняет обучение и ожидание позывного. Один поток читает микрофон по 512 отсчётов при 16 кГц. Во время запуска модели он буферизует до четырёх секунд. `EdgeCapture` по выбору применяет Enhance и передаёт PCM в BSP. У Петра и на рабочем столе финал сегмента пополняет черновик, а отправка требует нажатия стрелки. В отдельном VoiceScreen учитывается его настройка паузы. Сброс и отмена отбрасывают старые результаты. При сбое аудио не передаётся другому движку.
   У каждого сеанса захвата Edge, Parakeet и wake word свой `RecordingStop`.
   Остановка закрывает приём звука и вызывает `AudioRecord.stop()` отдельно
   от чтения и декодирования. Системный распознаватель получает `stopListening()`.
   При ошибке или таймауте текст остаётся на проверку с учётом защиты владельца.
3. `VoiceScreen`, `PromptBar` и `AssistantAgentBridge` проверяют привязку к вкладке и ожидающему вопросу до отправки. Локальный маршрут применяет FST из BSP и разрешает только типизированные операции `PhoneBridge`. Диктовка виджетов использует только распознавание.
4. `EdgePlayback` передаёт фрагменты VITS в общий `AudioTrack`, пока звучит очередь одного голоса. Окончание фразы определяется по позиции вывода. Следующую фразу можно синтезировать во время воспроизведения предыдущей. Синтезатор остаётся в памяти до 10 секунд простоя. `SpeechPauses` ограничивает непрерывную цифровую тишину 420 мс без изменения темпа речи. При остановке меняется поколение очереди, запоздалые события не влияют на следующий ответ.
   `Readout` связывает чтение с прерыванием. В активном голосовом диалоге `Speech` принимает новую фразу через GigaAM. Пока детектор слушает, экран остаётся в режиме озвучки. Частичное распознавание новой речи прерывает чтение. Остаточное эхо дополнительно отсеивается по словам ответа. Вне диалога `WakeListening` требует позывной. При одновременном вводе и выводе нужен системный AEC с микрофоном `VOICE_COMMUNICATION` или проверяемый маршрут локального аудиопотока в наушники. Потеря маршрута обрывает захват. Кнопка в `PromptBar` прерывает чтение и сохраняет задачу агента.
5. `Profile` хранит шаблоны DTW и признаки WeSpeaker с разными ключами AES-GCM в Android Keystore. Для профиля владельца идентификатор привязки включает версию модели и случайный идентификатор. Владелец подтверждает управление защитой через Android. `VoiceAttempt` привязывает каждую команду к настройкам и поколению экрана. При смене источника, блокировке или неуверенном результате запрос прекращается. Проверка не гарантирует обнаружение записи или синтеза.
6. `WakeListening` проверяет DTW и начало фразы локальным ASR. Если к паузе распознаватель ещё не подтвердил слово, детектор завершает распознавание префикса. После подтверждения отдельного слова микрофон продолжает приём команды. `WakeHandoff` передаёт окну уровень звука, промежуточный текст без слова активации и один финальный результат. При проверке владельца промежуточный текст скрыт. Кнопка отправки завершает распознавание в том же потоке, а отмена отзывает текущий запрос и возобновляет ожидание слова. Поздние события отбрасываются по идентификатору запроса. Скрытый Пётр вызывается через `VoiceInteractionService.showSession`, видимый получает событие напрямую. `onShow` при вызове по слову не создаёт вторую запись. Защищённое окно до совпадения показывает нейтральное состояние. `AssistantAgentBridge` запрашивает контекст после допуска и проверяет адресата перед отправкой.
7. Фоновая служба микрофона объявлена только в FOSS. В первых двух режимах гашение экрана останавливает ожидание. В третьем остаётся локальная детекция без обработки команд. В новой конфигурации с доступной службой выбран третий режим, без неё доступен только рабочий стол. Записанная область сохраняется. Меню агента, настройки и действие остановки в уведомлении используют один переключатель `assistant-voice/wake-enabled` (`Versioned` v1). Отсутствие значения означает, что после успешной записи позывного ожидание включено. Временная пауза, системная остановка службы и ручная диктовка не меняют этот выбор.
8. `WakeListening.sync` сверяет намерение пользователя с доступностью микрофона, ролью, профилем, моделью, областью, блокировкой и управлением устройством. Это происходит в том числе при готовности службы ассистента, возврате на рабочий стол и разблокировке. Служба повторяет проверку при фактическом старте, включая перезапуск Android. Если система запретила старт, следующая попытка возможна при возврате в приложение. Работа в фоне зависит от ограничений Android.
9. `AgentTab` и `QueuedPrompt` получают выбор озвучки при отправке. Защищённая очередь с разовым допуском остаётся в памяти, авторизация не восстанавливается с диска. Для чтения из AgentDeck в режиме совместимости остаётся прежний путь. Явный выбор использует `Speaker` с идентификатором сообщения.
10. `QueuedPrompt` сохраняет метку защищённого хода. Старые элементы без метки читаются как прежде. При наличии метки даже с неизвестным значением `AgentLink` и `AgentHub` отключают ранние разрешения. `VoiceSession` требует ручное решение и сохраняет вопросы с вариантами. Из сравнения голоса разрешение не создаётся.

## Two builds

The app has two build flavors. `foss` (GitHub releases, F-Droid, the default)
may do what Google Play doesn't allow: it asks for permissions Play restricts,
like the call log. `play` is what goes on the Play Store. Apart from the
updater (see Updates), both builds run the same code:

- **The manifest decides.** A permission only the foss build has goes in
  `app/src/foss/AndroidManifest.xml`, which Gradle merges over the main one.
  Code checks `context.declares(permission)` (`system/Permissions.kt`) and does
  without it when it isn't declared. Code never checks the flavor
  (`BuildConfig.FLAVOR` is only for announcements aimed at one build).
- **Play's permissions are listed.** `app/play-permissions.txt` lists every
  permission the play build asks for, libraries' included.
  `checkPlay<Variant>Permissions` compares it with the merged manifest and fails
  `assemble`, `bundle` and `lint` of a play variant when they differ, so a
  restricted permission can't reach Play by mistake. A change to that file is a
  change to the Play listing's permissions.
- **Widgets are the same in both.** Widgets move between the builds through the
  store, so OWL and its level don't change between them. What the play build
  can't do shows up as data that isn't there (`android.calls`' `log` is
  false), the way a permission the user refused does. The widget docs say
  which fields only the foss build fills.
- **Settings follow the manifest.** The permissions screen shows a row only for
  a permission the build declares.

A flavor-specific class (`app/src/foss` and `app/src/play`) is only for code
the other build can't ship, like Play's closed-source update library.

## Where to change what

Each recipe lists what a complete change touches. Tests go next to the code
they cover, in `owl/src/test` or `app/src/test`.

- **A coding agent**: an `Agent` entry in `linux/Agents.kt` (with an
  `OwnInstaller` when mise has no package for it, like Hermes); its description
  as `linux_agent_<id>` in every `strings_linux.xml`; an SVG in `art/icons/`,
  turned into PNGs by `scripts/make-icons.sh`; an `activity-alias` in
  `AndroidManifest.xml` so its window gets its own icon and label; a case in
  `AgentsTest`. Voice talks to it only with an entry in `voice/AgentLink.kt`.
  OpenCode's optional GigaChat-4 bridge (`linux/GigaChatController.kt`,
  `GigaChatBridge.kt`, `GigaChatAuth.kt`, `OpenCodeConfigSync.kt`) stores
  versioned settings and AndroidKeyStore-encrypted credentials in
  `noBackupFilesDir` outside `files/arch`, trusts `res/raw/russian_trusted_root.crt`,
  serves a per-boot-authenticated loopback endpoint on `127.0.0.1` exposed to
  `Proot` via `OMALAUNCHER_GIGACHAT_URL`/`OMALAUNCHER_GIGACHAT_TOKEN`, and
  merges only `provider.gigachat` into `.config/opencode/opencode.json` when
  enabled in `ui/settings/AgentsScreen.kt`.
- **OWL syntax, a node or a builtin**: the compiler in `lang/` (`Schema.kt`
  for what's allowed where, plus `SINCE` with the level, `Compiler.kt`,
  `Builtins.kt`); drawing in `widgets/render/`; state in
  `widgets/runtime/WidgetInstance.kt`; the page in
  `assets/widgets/docs/` and the line in `docs/versions.md`; `LangTest`.
  See AGENTS.md for when to bump `Compiler.LEVEL`.
- **An `android.*` source for widgets**: a file in `widgets/runtime/`, wired in
  `WidgetServices.kt` and `WidgetInstance.kt`; its name in the compiler as
  above; `assets/widgets/docs/android.md`. If it reads something private, add
  a warning to `market/Review.kt` so store reviewers check the widget, and
  update the privacy policy (`store/omalauncher.txt`). A new Android
  permission is asked through `ui/AskPermission.kt` and listed on the
  permissions screen (`ui/settings/PermissionsScreen.kt`). It goes in
  `app/play-permissions.txt` too, or, if Play restricts it, in
  `app/src/foss/AndroidManifest.xml` only (see Two builds).
- **A stock widget** (`assets/widgets/*.owl`): these are `Seeded` files, so
  an edit reaches every install that hasn't changed its copy. Raise the
  `version` in its `meta { }` and keep its `strings { }` sets in every app language.
- **An `omalauncher` command** (the guest's way to the phone): the script
  `assets/omalauncher.sh` (its usage text and the argument check in its last
  `case`), the answer in `linux/PhoneBridge.kt` (the `when (args[0])` and
  `COMMANDS`, which `omalauncher version` lists), the paragraph about it in
  the guest's AGENTS.md (`WidgetEngine.kt`) and the README.
  `OmalauncherScriptTest.commandsAgree` fails until the script, its usage and
  `PhoneBridge` list the same commands. Errors go back as `usage:`,
  `denied:` or `error:` answers, which the script turns into exit codes 2, 3
  and 1; keep those meanings, since scripts depend on them. Commands never
  ask for permissions.
- **UI text**: `res/values/strings_<area>.xml` and the same key in each
  `values-*` folder.
- **A message to users** (a contest, news): no app change. Edit
  `announcements.json` in the omarchy-widgets repo, published next to the
  store's catalog; settings shows it once in a dialog (`net/Announcements.kt`,
  `ui/home/AnnouncementDialog.kt`). Old launchers read new files, so only add
  fields; a message that needs a newer launcher sets `minVersionCode`. Times
  need their `Z`. A debug build reads `files/announcements.json` instead.
- **What Linux gets set up with**: a rootfs step in `linux/Bootstrap.kt` (a
  changed step needs a new id), or a file the launcher writes, listed in
  a `managed()` list (like the one in `linux/Agents.kt`, collected in
  `Runtime.kt`), synced by `upgrade/ManagedFiles.kt`. See "Updates" above.
- **A saved format** (preferences, JSON in `files/`): it is stored through
  `upgrade/Versioned.kt`: bump its version and add a migration; never drop the old reader.
- **Assistant tasks and proactive follow-through**: models, lifecycle, store,
  sources, restricted runner, coordinator and scheduler live in `assistant/`;
  `Runtime` owns the single `TaskCoordinator` instance; `AgentDeckView` shows
  the compact ready-help indicator and opens `AssistantTaskSheet` without
  changing empty-chat suggestions; `PhoneBridge` and `assets/omalauncher.sh`
  expose read-only `omalauncher tasks list` and `omalauncher tasks show <id>`.
- **Digital Assistant ("Goose Petr")**: `digitalassistant/` hosts a single
  `VoiceInteractionSession` window in both `play` and `foss` builds without
  `SYSTEM_ALERT_WINDOW` (`play-permissions.txt` unchanged). `VisTouchRegion`
  passes through touches outside Petr's silhouette (`TOUCHABLE_INSETS_REGION` +
  `FLAG_NOT_TOUCH_MODAL`), `VisKeyboardConnection` holds input focus until IME
  dismissal completes.
  При подтверждённом другом HOME стрелка запускает приватную
  `AssistantDeckActivity` через `VoiceInteractionSession.startAssistantActivity`.
  Сессия выдаёт одноразовый идентификатор. При подключении экран повторно
  проверяет HOME, разблокировку и активную сессию. После первого кадра Activity
  сессия закрывает системное окно через `hide()`. Отказ или просроченный идентификатор оставляет панель на месте.
  `GooseAssistantStage` рисует компактную панель. `AssistantDeckScreen` в Activity
  размещает штатные `AgentDeckView` в режиме `Full` и `PromptBar` на том же
  `Runtime`. Настройка размера на Home сохраняется. Переход
  `Opening → Full → Closing` использует геометрию исходного края. Через
  `AssistantStageState` передаются позиция чтения и состояние редактора.
  Оба окна работают с черновиком и вложениями ассистента в текущей вкладке.
  Редактор, повтор и карточки передают запрос в `AssistantAgentBridge`.
  Действия карточек сохраняют текст и файлы редактора. Поиск приложений
  остаётся на Home. Кнопка `SettingsButton` открывает стек `SettingsPages`
  внутри Activity. Пока он открыт, чат закрыт для касаний и ввода.
  Скрытие VIS при передаче сохраняет активное подключение к агенту.
  После закрытия Activity сессия освобождает его и не показывает панель
  заново. При блокировке или уходе в Home экран закрывается.
  При своём или неизвестном HOME доступен только компактный режим.
  After an APK update, Android can keep the selected assistant but lose its
  service binding. On `MY_PACKAGE_REPLACED`, `AssistantUpdateReceiver` waits
  two seconds for `onReady`. If our service is still selected and unbound,
  it switches between the manifest's enabled default and explicit enabled
  so Android rechecks that component. It leaves disabled states untouched.
  Preferences live in `files/digital-assistant.json` (`Versioned` v1 with
  read-only downgrade protection).

### Виртуальные экраны у Петра

1. Сессии и фокус принадлежат DeviceControlSession. В FOSS первая виртуальная
   задача вызывает бокового Петра поверх текущего приложения без микрофона
   и захвата экрана. Системное окно с GooseAssistantStage остаётся единственным
   владельцем жестов и ввода. Вызов ассистента раскрывает того же Петра.
   Первый запуск раскрывает витки в этой же сцене. Запись, ввод и подтверждение
   имеют приоритет. Возврат из просмотрщика и новые задачи в группе сохраняют
   ручное сворачивание. До первого бокового кадра управление доступно из
   уведомления. Когда Android запретил уведомления и окна нет, меню AgentDeck
   даёт доступ к настройкам и остановке задач. Список приложений остаётся
   только у Петра, одно приложение на виток. Видимое превью
   получает кадры выбранной сессии, на время VdViewerActivity уступает ей
   подписку и ввод. Закрытие панели не останавливает задачи.
2. В FOSS DeviceOverlayHost рисует рамку, жесты и подтверждения основного
   экрана. Хост публикует уведомление о виртуальных задачах независимо от
   запуска VdSessionService. Служба использует тот же ID уведомления.
   Пока боковой Пётр виден, прогресс идёт в тихий канал. После скрытия Петра
   возвращается обычный канал с Live Update. Вопросы и подтверждения остаются
   в отдельном канале. При снятии дисплея Android закрывает его содержимое.
   Явная передача на основной экран выполняется до снятия дисплея.
   Уведомления обоих режимов передают явное действие и ID в закрытый
   SessionActionReceiver. При блокировке сохраняются правила выполнения в фоне.

### Общая сессия AgentDeck и «Прилива»

1. У каждой вкладки `AgentTab` одна история `AgentChatProjection` и два черновика.
   Рабочий стол редактирует `draft`, обе позиции Петра используют `assistantDraft`.
   Поиск приложений читает `state.query`. Новый сеанс очищает оба черновика.
   Подтверждение отправки очищает только принятую редакцию своего поля.
   Вложениями рабочего стола владеет вкладка. Результат камеры или выбора
   файлов возвращается в исходный набор вложений. При смене сессии вкладка
   освобождает его и отклоняет поздние результаты. Крестик очищает только текст.
2. Обе панели получают блоки через `DeckFeedProjector`. Карточка плана
   завершает блоки своего ответа и берёт шаги из `messagePlans` по ID сообщения.
   Сообщения, план, вопросы и статус используют соседство видимых блоков
   для формы баблов. У раскрытой истории маркеры идут вдоль одной линии.
   Боковая и нижняя панели Digital Assistant разделяют `AssistantHistory` активной вкладки и
   позицию чтения до смены вкладки или сеанса. Озвучка двигает клюв Петра,
   текст остаётся в том же Markdown-бабле. Обе поверхности используют
   `ReplyMarkdown` для печати поступающего ответа. В проекции всегда доступен
   полный полученный текст. Ключ карточки внутри
   проекции состоит из ID сообщения и номера блока. Совпадающий исходник
   в двух ходах не связывает их выбор. Только проекция хранит снимок OpenUI,
   редакцию, свёрнутый итог, закрепление и ожидающее подтверждение. Каждый
   Compose-хост владеет своим пулом рендера. При чужом изменении пул заменяет
   одну запись, при повторе собственного снимка сохраняет сессию.
3. Разрешение забирает первый обработчик с актуальным экземпляром запроса.
   Закрытие окна само по себе не запускает действие. Новый ход, выход из
   вкладки и разрыв подключения сбрасывают неподтверждённые команды.
   При восстановлении истории и сбросе чата проекция инвалидирует карточки,
   очищает закрепление и цель перехода, увеличивает номер поколения.
4. Нажатие на Петра передаёт в `MainActivity` одноразовый идентификатор.
   Сама цель хранится в `AgentHub`. При создании и повторном вызове окна
   проверяются вкладка, поколение и сообщение. `Home` выбирает страницу,
   `CleanConversation` находит блок в актуальной ленте. Обычный Home
   не запрашивает переход. В режиме закрепления интерактивен один экземпляр.
5. Имя модели доступно из телеметрии. Меню открывается только при полном
   списке ACP `configOptions` с типом `select`, категорией или ID `model`
   и известным текущим значением. `session/set_config_option` отправляется
   на границе ходов. Очередь ждёт ответа с целевым ID и номером запроса.
   После 12 секунд без подтверждения можно повторить выбор или заново
   подтвердить предыдущую модель. Уровень рассуждений задаётся отдельно.
   В истории поле `model` необязательно. Старые сообщения без него
   не получают подпись от текущей модели.
6. Пока Linux недоступен, открытие истории не запускает агент и опрос квоты.
   Обрыв без активного запроса меняет статус подключения. Во время хода
   ошибка попадает в ленту. Черновик и вложения остаются до приёма запроса.
7. В Split `HomeGrid` резервирует прямоугольник чата в сетке. Размер по умолчанию
   оставляет две строки. При нехватке места чат уступает строки плиткам
   до минимальной высоты. Занятые клетки ограничивают перетаскивание.
   `WidgetLayout` сохраняет выбранный размер для экрана при отпускании.
   Клавиатура и Full меняют только видимую область. Стрелка раскрывает
   чат полностью, повторное нажатие возвращает его к сохранённому размеру.
8. Следующая реплика видна в ленте под своим ID. Обычная отправка ждёт
   завершения хода. Для явного уточнения `AgentHub` привязывает реплику
   к поколению вкладки, сессии и ходу. AGY получает ещё один `session/prompt`
   в открытой сессии. Codex получает `turn/steer` с `expectedTurnId`.
   После записи строки в поток процесса `AgentConnectionFactory` сообщает
   `CorrectionSent` с ID уточнения. Лента отличает отправку от ответа агента.
   До подтверждения уточнение остаётся в очереди. Отказ и потеря подтверждения
   сохраняют реплику для ручного решения. Повторного запуска при восстановлении
   нет. Старые очереди читает `PromptQueue` через `Versioned`.

### Живой звонок Петра

Пётр разговаривает через `gpt-realtime-2.1` с низким уровнем рассуждения,
семантическим определением пауз и ручным управлением ответами в клиенте.
`RealtimeVoiceEngine` задаёт стиль обычной беседы и сообщения результата.
`CallStartCue` даёт одну реплику на группу затянувшихся поручений текущего
хода. Быстрый результат, вопрос исполнителя или новая реплика владельца
отменяют устаревшее подтверждение. Короткая справка, сравнение и чтение
текста допускают разную длину ответа.

1. Жест Digital Assistant открывает «Прилив», если голосовой режим включён, есть личный ключ и разрешение микрофона, а политика владельца допускает потоковую речь. При выключении или без ключа открывается прежний AgentDeck. Диктовка, позывной и запросы экрана сохраняют свои точки входа. За ветвление отвечает `OmalauncherVoiceInteractionSession`.
2. `Runtime.voiceCalls` хранит один `PetrCall` независимо от окна ассистента. При доступном фоновом режиме `PetrCallService` держит уведомление и право на запись до отбоя. `voice/live/PetrCall` владеет WebSocket к `gpt-realtime-2.1`, звуком и адресатом `CallOrigin`. `GooseAssistantStage` показывает Петра у края и снизу, подставляя кнопки звонка в существующую панель. В звонке и диктовке двойной тап по Петру открывает компактную ленту `AssistantHistoryList` внутри того же окна. Перетаскивание и уход за край проходят через обычную физику ассистента. Общий `PromptBar` в окне ассистента и на рабочем столе получает активный звонок из `OmalauncherVoiceInteractionService`. Капсула управления стоит рядом с текстовым вводом. Пока идёт звонок, параллельная диктовка отключена. Возврат, смена положения, виртуальные экраны и уведомление сохраняют сессию. `CallTurns` разделяет генерацию и доигрывание очереди `AudioTrack`. После сигнала VAD устойчивая независимая речь прерывает вывод. Для короткой реплики `PlaybackOverlap` проверяет совпадение со словами Петра. Клиент обрезает ответ по позиции плеера, сохраняет новый ход и не перезапускает задачу. При отключении микрофона останавливается `AudioRecord`, непроверенный ввод удаляется. При блокировке `OmalauncherVoiceInteractionSession` убирает окно и сбрасывает снимок. Уже начатый разговор продолжается с доступным уведомлением, даже если Android уничтожил окно. Захват начинается параллельно с подключением, когда политика звонка разрешает запись. До подтверждения Realtime аудио отбрасывается. `CallAudio` при временной потере аудиофокуса ставит вывод на паузу и сохраняет состояние микрофона. Профиль шумоподавления зависит от фактического входа и выхода. В стандартной сборке под блокировкой `PetrCall` временно убирает личный контекст из инструкций и оставляет только `wait_for_user`. Локально он проверяет разблокировку перед работой инструментов, чтением чата, объявлением результатов и повторным включением записи. Открыть тот же звонок после разблокировки можно из уведомления.
   В персональной сборке с `petrLockedVoice` класс `CallLockPolicy` разрешает
   полную работу в звонке при выключенном экране только с активным сервисом
   микрофона и уведомлением. Состояние экрана по-прежнему управляет скрытием
   панели и доступом к снимкам. Работающие агенты сохраняют текущую сессию
   и могут закончить уже принятое поручение после отбоя. Для системного
   вызова с экрана блокировки `PetrKeyguardActivity` показывает тот же
   `PetrCallScreen` без ленты и виртуальных экранов. Вызов после первого
   входа в профиль Android не сбрасывает блокировку. Параметр сборки
   независим от `petrDeckOptIn`. Персональный режим не проверяет голос
   говорящего. Он не меняет настройки диктовки и активации по позывному.
   Входы через гарнитуру и локальное слово используют один `PetrCallOwner`.
   Для системного голосового поиска с гарнитуры персональная сборка FOSS
   принимает команды через закрытый привилегированным разрешением alias.
   `WakeListening` обрабатывает кадры по 32 мс пакетами, ведёт столбец DTW
   на образец и подключает GigaAM только для кандидата. После финального
   совпадения он отдаёт микрофон звонку, вместе с ним передаёт фразу
   после позывного и проверяет исходную сессию. Старые профили сохранены.
   Поддержка Sound Trigger и GigaEdge UDS в эту сборку не входит.
3. При старте звонка `CallAgent.Session` готовит через `AgentHub.openCallAgent` отдельный сеанс AGY ACP или временный поток Codex. Последовательные поручения используют один канал. Второй канал того же агента создаётся при пересечении двух задач. Два места в общей очереди исполнения `CallSlots` разделяют текущий звонок и продолжающиеся поручения прошлых звонков. Остальные ждут в порядке приёма в пределах общего лимита десяти незавершённых дел. Срок исполнения включает ожидание. Отмена закрывает только затронутый канал. Работают правила исходной вкладки и её каталог. Для звонков по умолчанию используются доступные профили Gemini Helium High в AGY и GPT-6.2 Sol Medium в Codex. Если уровень не поддерживается, сохраняется настройка исполнителя. При разрешённом чтении голос получает шесть свежих сообщений, закреплённую карточку и три последних итога. Отдельная выборка дополняет их до шести содержательных реплик, даже когда последние сообщения содержат только итоги звонков. После перезапуска `AgentHub` восстанавливает выбранную вкладку из `selected-tab.json` через `Versioned`, если агент по-прежнему установлен. Для поиска и чтения предыдущих страниц голос и исполнитель используют одну проекцию чата. Исполнитель получает обновлённую выборку при смене контекста и читает остальное через `phone_agentdeck_read`. `TaskCoordinator` регистрирует цель и версию поручения до ожидания соединения. Активные запуски видны в «Делах» до и после отбоя. `DeviceSessionUiState.taskId` связывает просмотр с владельцем экрана. Остановка из карточки, просмотра или уведомления экрана завершает конкретный запуск и прерывает его канал. Штатное освобождение экрана закрывает ресурсы клиента без сигнала об остановке пользователем. Отдельный каталог запросов ведёт к `CallTools`, который ограничивает инструменты текущим поручением и проверяет принадлежность виртуального экрана. Разрешение действует один раз. Вопрос о недостающих данных озвучивается, ответ привязан к задаче и вопросу. При обычном отбое принятое поручение может завершиться и обновить ту же карточку, пока жив процесс и действуют права. Если в начале звонка нет поддерживаемого исполнителя или Linux недоступен, можно использовать локальный резерв `QuickPhoneAction`. Повтор через другой канал запрещён.
4. `CallOutcome` разделяет подтверждённое выполнение, принятие заявки в обработку, отдельный шаг экрана, неопределённость, отказ и отмену поручения. Фильтр приватности влияет на пересказ. Последние 32 результата доступны по ID до отбоя. Панель дел открывается через меню домашнего AgentDeck. В разговоре виден только статус. История открывается из сводки в переписке. Повторный запрос состояния читает уже полученный результат. `CallDelivery` раздельно отмечает исход поручения и воспроизведение. Пока звук не начался, допустима одна повторная попытка озвучки. После прерывания начатой фразы Пётр ждёт запроса. `CallSummary` ограничивает временный контекст. Для пересказа необязателен локальный Giga600M, у проверенных действий есть шаблоны. `CallReceipt` публикует запись только после отбоя и проверяет исходную вкладку, поколение и сеанс. `CallStamp` версионирует дополнительные поля записи типа `note`. Обновление по ID заменяет один элемент ленты. Прежние записи читаются без новых полей. `AgentHubChatProvider` исключает карточки звонка из автоматического чтения истории.
5. После отбоя результат самостоятельного поручения обновляет существующую карточку. `CallStamp` версии 3 сохраняет хронологию, ссылки на поручения, их исходы и отметки проигрывания. Для чтения в новом звонке `CallHistory` сопоставляет ссылки из разрешённой переписки с запусками `TaskCoordinator` того же владельца и агента. Состояние и результат доступны через `memory_read` с областью `tasks`. Версия 2 читается без хронологии, версия 1 без ссылок. При утрате процесса неподтверждённое завершение показывается как неизвестное. Автоматического перезапуска аудио или поручения нет.
6. `LiveProfile` версии 4 находится в зашифрованном файле в `noBackupFilesDir`. В персональной сборке с `petrDeckOptIn` голос читает историю исходной вкладки, включая обновления старых профилей. Для остальных установок сохраняется прежний выбор. Передача фактов агенту регулируется отдельно. Удаление ключа сохраняет факты.
7. `CallChannel` ожидает готовности AGY или Codex. Сроки отдельных запросов подключения задаёт `RpcLink`. Если запрос подключения истёк до готовности, разрешена одна новая попытка в том же контексте. Автоматического повтора отправленной команды нет.
8. Для независимых решений `CallSequence` держит страницу вопросов в памяти. `SpokenQuestion` принимает адресный ответ с нового голосового хода, когда вопрос прозвучал целиком или владелец перебил уже слышимую часть. Потеря маршрута вывода и отмена до начала звука вопрос не подтверждают. Перед продолжением `TaskCoordinator` атомарно сохраняет решение в текущем запуске. Интерактивная часть может опережать выполнение, но в каждой серии за раз выполняется одно решение. Менять разрешено только ожидающий пункт. Отбой и таймаут вопроса закрывают ввод, явная отмена снимает очередь. После сбоя нужна сверка с источником. Состояние задач версии 2 читает предыдущие версии без решений.
9. При сворачивании полного звонка `CallFold` передаёт последнюю видимую позу той же сцене `GooseAssistantStage`. Рамкой доступа к экрану управляет Android. Её отсутствие не говорит о недоступности снимка. `AssistantScreenPreview` показывает полученный кадр независимо от системной индикации.
10. При разрешённой передаче контекста `ScreenRequest` собирает данные текущего окна и системный снимок для одного вызова. Новый запрос, потеря фокуса или закрытие окна отзывают незавершённое чтение. В начале звонка `CallScreen` добавляет к контексту Realtime одно сообщение без отдельного голосового ответа. Явная просьба посмотреть экран получает новый кадр для одного поручения. Агент читает временный JPEG в собственном каталоге. Без доступного агента кадр читает Realtime. История и диагностика звонка не хранят изображения.

11. При первом появлении компактного звонка `CrownArrival` и `CrownWave`
    рисуют волны по краям и переносят корону к текущей позе Петра.
    При ранней речи целью становится корона голосовой волны. Захват,
    закрытие или смена поверхности прекращают вход. Подложка и обработка
    касаний остаются у `GooseAssistantStage`.

Исполнитель передаёт проверенный факт или фрагмент для чтения через
`call-text`. Внутри звонка `CallWork` связывает каждую часть с задачей,
версией цели и порядковым номером. Точный повтор получает прежнюю
квитанцию. При пропуске исполнитель получает номер ожидаемой части.
Черновики агента остаются вне голосового контекста.

`CallDelivery` хранит доступные результаты. Перед следующим ответом
`PetrCall` передаёт в Realtime компактную выборку. Ход пользователя
имеет приоритет перед отдельным сообщением о результате. При чтении
`CallReadings` продвигает позицию после сверки текста и воспроизведения
отрезка. `SpokenReply` отличает короткую вводную реплику от ответа.
При перебивании `CallAudio` даёт позицию каждого элемента по проигранным
сэмплам. `CallProtocol` связывает ошибки с исходящими событиями и
удерживает следующую генерацию до подтверждения правки истории.

### Диагностика поручений

1. Состояние дела хранит `TaskCoordinator`. `TaskTrace` записывает подтверждения
   действий по ходу вызова, включая исходы без карточки и работу после отбоя.
   Публикация сводки, её запись, уведомление и воспроизведение — разные события.
   Если один ответ объединил несколько дел, проигрывание ответа не доказывает
   произнесение конкретного результата.
2. Запись идёт в фоне через `Versioned` в `noBackupFilesDir/task-trace.json`.
   Буфер вмещает 512 событий, файл — до 3584 событий и 2 400 000 байт.
   Окно хранения составляет семь суток от последней активности дела.
   Для активного дела сохраняется последняя опорная запись. При переполнении
   первыми уходят события прогресса. Потери отмечаются в отчёте. Более новую
   версию файла старый клиент оставляет без изменений. Если запись не удалась,
   события остаются в ограниченном буфере процесса. Следующий сброс повторяет
   запись, а очистка удаляет также очередь и отложенные данные.
3. «Что произошло» в карточке, разбор голосом и JSON используют один
   `TraceReport`. Для попытки без дела доступен выбор по времени в настройках
   звонка. Привязки в экспорте заменяются локальными номерами. Текста,
   снимков и аудио в техническом журнале нет. Фрагмент разговора можно
   включить отдельно только при экспорте выбранного звонка.
4. История сохраняет предыдущие запуски. Итог относится к текущему запуску
   и версии задания. Для голосового разбора Пётр проверяет владельца, политику
   звонка, исходную вкладку и версию до и после чтения. Получает только
   краткий разбор. Чтение не создаёт поручений и не повторяет действия.
5. Постановка в WorkManager, резервный будильник, пробуждение и допуск
   к исполнению различаются. Пропущенный срок без подтверждения запуска
   оставляет пробел в истории. Длительности считаются по монотонным часам
   в пределах одного процесса. В экспорте время проверки указано относительно
   момента чтения, абсолютных дат и идентификаторов планировщика там нет.
6. В Foss `DiagnosticsProvider` отдаёт технический снимок по точному адресу
   `content://dev.omalauncher.diagnostics/v1/snapshot`. Нужны разрешение DUMP,
   UID shell и разблокированный экран. В снимок попадают события активного
   звонка, до восьми завершённых звонков и общий журнал дел, включая
   работу после отбоя. `TraceReport` присваивает общие локальные номера
   звонкам и делам. Событие `Command` связывает `call` и `task`. Последующие
   события исполнителя связаны по `task`, отдельные запуски по `run`.
   `gap` обозначает потерю событий, `unavailable_calls` считает нечитаемые записи.
   Получить текст или выполнить действие через провайдер нельзя.
