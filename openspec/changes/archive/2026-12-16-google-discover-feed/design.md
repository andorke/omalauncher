# Design

## Context

См. `proposal.md` (раздел **Why**) по мотивации. После архивации `left-widget-page` рабочий стол имеет порядок страниц `[Левая страница виджетов (page 0)] ← [Главная (page 1, AgentDeck)] → [Правые страницы (2, ...)]`. На Pixel 10 Pro (Android 17) системное приложение Google (`com.google.android.googlequicksearchbox`) экспортирует сервис `DrawerOverlayService` под стандартным фильтром `action="com.android.launcher3.WINDOW_OVERLAY"`, `scheme="app"`. В текущей сборке Omalauncher нет ни `<queries>` для `WINDOW_OVERLAY`, ни AIDL-клиента `ILauncherOverlay`, ни перехвата свайпа за крайний левый слот пейджера.

## Goals / Non-Goals

**Goals:**
- Реализовать чистый, быстрый и нативный клиент `ILauncherOverlay` / `ILauncherOverlayCallback` (как в Pixel Launcher / Launcher3 / Lawnchair) без WebView и без просадок кадров.
- Встроить 1:1 отслеживание жеста за крайним левым слотом `HorizontalPager` (`slot == 0`), не ломая существующие переходы между `page 0` и `page 1`, вертикальный скролл Android-виджетов, папки, `PromptBar` и док.
- Поддержать выбор и автообнаружение всех установленных `WINDOW_OVERLAY`-провайдеров (Google App, `AIDLBridge` / `Pixel Bridge`, `Lawnfeed` и др.) с честной диагностикой статуса в настройках.
- Сохранить сборку R8 (`fossRelease` / `playRelease`), неизменность `app/play-permissions.txt` и полную обратную совместимость `style.toml` и `layout.toml`.

**Non-Goals:**
- Не обходить проверки подписи Google App, не требовать root/Shizuku, не встраивать закрытые AAR Google.
- Не заменять левую страницу виджетов (`page 0`) — лента всегда открывается свайпом вправо **дальше** крайней левой страницы.
- Не менять язык OWL (`owl/`) и `Compiler.LEVEL`.

## Decisions

### 1. Протокол `ILauncherOverlay` / `ILauncherOverlayCallback` через Android AIDL

**Решение:** включить `buildFeatures { aidl = true }` в `app/build.gradle.kts` и добавить стандартные AIDL-определения в `app/src/main/aidl/com/google/android/libraries/launcherclient/`:
- `ILauncherOverlay.aidl` с точным каноническим порядком транзакций (`startScroll`, `onScroll`, `endScroll`, `windowAttached`, `windowDetached`, `closeOverlay`, `onPause`, `onResume`, `openOverlay`, `requestVoiceDetection`, `getVoiceSearchLanguage`, `isVoiceDetectionRunning`, `hasOverlayContent`, `windowAttached2`, `unusedMethod`, `setActivityState`, `startSearch`);
- `ILauncherOverlayCallback.aidl` (`overlayScrollChanged(float progress)`, `overlayStatusChanged(int status)`).
Добавить `app/proguard-overlay.pro` в `release.proguardFiles`, чтобы R8 сохранял имена интерфейсов и дескрипторы Binder (`com.google.android.libraries.launcherclient.**`).

**Почему:** протокол Binder сопоставляет методы по порядковым номерам транзакций и строковому дескриптору интерфейса `com.google.android.libraries.launcherclient.ILauncherOverlay`. Генерация AIDL стандартным компилятором Android SDK исключает ошибки ручного маршаллинга `Parcel` и гарантирует совместимость с Google App, `AIDLBridge` и `Lawnfeed`.

**Альтернатива:** WebView с `google.com` / RSS или ручной `IBinder.transact`. Отвергнуто: WebView не даёт настоящей персонализированной Google Discover-ленты и нативной плавности Pixel Launcher; ручной `transact` хрупок при поддержке.

### 2. Обнаружение провайдеров, выбор в `Style.kt` и честный статус

**Решение:**
- В `app/src/main/AndroidManifest.xml` добавить в `<queries>`:
  ```xml
  <intent>
      <action android:name="com.android.launcher3.WINDOW_OVERLAY" />
      <data android:scheme="app" />
  </intent>
  ```
- Добавить в `Style.kt` настройку `LEFT_FEED = Setting.Text("home.left-feed", "auto", ...)` со значениями:
  - `"off"` — отключено;
  - `"auto"` — автоматический выбор из обнаруженных `WINDOW_OVERLAY`-провайдеров: в release-сборке (`!BuildConfig.DEBUG`) в первую очередь проверяются установленные провайдеры-мосты (приоритет: известные мосты Google Discover, например `com.amirzaidi.aidlbridge`, `app.lawnchair.lawnfeed`, `com.google.android.apps.nexuslauncher`, затем `com.google.android.googlequicksearchbox`, затем прочие `WINDOW_OVERLAY`), в debug-сборке приоритетен `com.google.android.googlequicksearchbox` и затем мосты;
  - `<packageName>` — явно выбранный пользователем пакет из списка обнаруженных сервисов.
- `OverlayClient` публикует состояние `OverlayStatus`: `Disabled`, `NoProvider`, `Connecting`, `Connected`, `RejectedByProvider(packageName)` (когда `bindService` возвращает `false`, сервис сразу отключается с `onBindingDied`/`onNullBinding`, либо `status == 0` после `windowAttached2` без `serviceAvailable`).
- В `StyleScreen.kt` (раздел «Главный экран») добавить опцию «Лента слева» с выбором режима/провайдера и короткой строкой статуса, включая явное пояснение, когда Google App отклоняет прямое подключение в release-сборке.

**Почему:** на несистемной release-сборке Google App проверяет подпись/флаг `debuggable` вызывающего пакета. Явная поддержка обнаруженных `WINDOW_OVERLAY`-мостов и честная диагностика делают фичу сразу рабочей для любого совместимого провайдера без «магического молчания» и без нарушений правил Play.

### 3. Архитектура клиента `OverlayClient` и жизненный цикл в `MainActivity`

**Решение:** создать пакет `app/src/main/kotlin/dev/omalauncher/overlay/`:
- `OverlayProviders.kt` — чистая логика ранжирования/выбора провайдера (покрывается JVM-тестами без Android-контекста) и `PackageManager`-запрос сервисов + подписка на `ACTION_PACKAGE_ADDED`/`REMOVED`/`CHANGED`/`REPLACED`.
- `OverlayClient.kt` — привязан к `MainActivity`, держит `ServiceConnection` (`BIND_AUTO_CREATE or BIND_IMPORTANT`, URI `app://${context.packageName}:${Process.myUid()}?v=9&cv=14`), вызывает `windowAttached2(bundle, callback)` (с откатом к `windowAttached` при `AbstractMethodError`/`RemoteException`), передаёт `layout_params`, `configuration`, `client_options`, а также цветовые подсказки темы (`background_color_hint`, `background_secondary_color_hint`, `is_background_dark`).
- В `MainActivity.kt` подключить хуки жизненного цикла (`onAttachedToWindow`, `onDetachedFromWindow`, `onStart`, `onResume`, `onPause`, `onStop`, `onDestroy`, `onWindowAttributesChanged`, `onNewIntent`) и `BackHandler`, когда `overlayProgress > 0f`. При смене темы (`Palette.background`, `Palette.surface`, `Palette.isLight`) обновлять параметры оверлея через `windowAttached2`.
- Вся работа с `IBinder` обёрнута в безопасную обработку `RemoteException` / `DeadObjectException` с автосбросом состояния, чтобы падение процесса провайдера никогда не роняло Omalauncher.

### 4. Бесшовный 1:1 жест на крайнем левом экране (`OverlayGesture` + `HomeGrid` + `Launcher`)

**Решение:**
- Вынести чистую машину состояний жеста `OverlayDragTracker` (покрытую JVM-тестами) в `overlay/OverlayGesture.kt`:
  - Активируется, только когда `overlayConnected == true`, `pager.currentPage == 0`, `pager.currentPageOffsetFraction == 0f`, `!locked`, `!editing`, `!folders.hasOpen`, `!drawerShown`, `!terminals.typing`, и горизонтальное смещение вправо (`dx > touchSlop`, `dx > |dy| * 1.2f`) превышает системный порог.
  - Переводит жест в фазу `Dragging`: вызывает `overlayClient.startScroll()`, на каждый шаг пересчитывает `progress = (dragPx / viewportWidthPx).coerceIn(0f, 1f)` и вызывает `overlayClient.onScroll(progress)`, потребляя pointer event до отпускания/отмены, после чего вызывает `overlayClient.endScroll()`.
- Интеграция с `HomeGrid` и `NativeWidgetView`:
  - Наблюдение в `PointerEventPass.Initial` в `HomeGrid` (до `HorizontalPager`, при `pager.currentPage == 0` и `overlayConnected`): при уверенном горизонтальном движении вправо (`dx > touchSlop` и `dx > |dy|`) перехватывает жест и отменяет дочернее нажатие (аналогично тому, как `NativeWidgetView` уже отдаёт горизонтальные свайпы пейджеру). При движении влево (`dx < -touchSlop`) отдаёт управление `HorizontalPager` (переход `page 0 -> page 1`).
  - Синхронная анимация домашнего экрана: `overlayProgress` (приходит из `ILauncherOverlayCallback.overlayScrollChanged`, с мгновенным фоллбэком на локальный `progress` во время активного драга) управляет `graphicsLayer` на контенте рабочего стола, `PromptBar` и полосе дока: плавный сдвиг вправо (`translationX = progress * width * 0.25f` — параллакс как в Pixel Launcher) и лёгкое затемнение (`alpha` / scrim до `0.25f`). Все анимации идут исключительно через `graphicsLayer` без рекомпозиции сетки.
  - В `LauncherState`: флаг `overlayOpen` (`overlayProgress > 0.01f`) блокирует `homeSwipe` (шторка/дровер) и включает `BackHandler` для закрытия оверлея (`closeOverlay(1)`).

### 5. Совместимость OWL, данных и локализаций

**Решение:**
- Модуль `owl/`, `Compiler.LEVEL` и документация виджетов не затрагиваются.
- `Style.LEFT_FEED` использует стандартный механизм `StyleStore` (`style.toml`, неизвестные/отсутствующие ключи автоматически берут значение по умолчанию `"auto"` — существующие установки обновляются без миграции и потери данных).
- Все новые UI-строки настройки и статусов добавляются в `res/values/strings_style.xml` и во все 14 папок `res/values-{ar,de,es,fa,fr,in,it,ja,pt,ru,tr,uk,vi,zh}/strings_style.xml` (немецкий — строчные как в английском, обращение `du`).

## Risks / Trade-offs

- **[Риск] Google App отклоняет прямое подключение `WINDOW_OVERLAY` на несистемной `fossRelease`-сборке** → Честная диагностика в `OverlayClient` (`RejectedByProvider`), автоматический приоритет установленных провайдеров-мостов (`AIDLBridge` / `Lawnfeed`) в release-сборке и понятная подсказка в настройках; рабочий стол не ломается и не показывает пустой экран.
- **[Риск] Конфликт горизонтального свайпа вправо с `HorizontalPager` или системным жестом «Назад» у левой кромки экрана** → Жест перехватывается по всей ширине крайней левой страницы (не только у самой кромки), с учётом `touchSlop` и доминирования горизонтальной оси (`dx > |dy| * 1.2f`); вертикальный скролл виджетов и свайп влево на `page 1` не затрагиваются.
- **[Риск] R8 в `fossRelease` / `playRelease` вырежет или переименует AIDL `Stub`/`Proxy`** → Отдельный файл `app/proguard-overlay.pro` с `-keep class com.google.android.libraries.launcherclient.** { *; }` и проверка сборкой `:app:assembleFossRelease`.
- **[Риск] Рассинхрон `overlayProgress`, если сервис провайдера упал при открытой ленте** → `onServiceDisconnected` / `onBindingDied` / `RemoteException` сбрасывают `overlayProgress = 0f` и возвращают фокус рабочему столу.

## Migration Plan

- **Существующие установки (upgrade):**
  - В существующем `style.toml` отсутствует ключ `home.left-feed` → `StyleStore` подставляет значение по умолчанию `"auto"`. Если совместимый провайдер не подключился, поведение рабочего стола остаётся полностью прежним (без деградации и без ошибок на экране).
  - `layout.toml`, `WidgetLayout`, `Shortcuts`, `native-widgets.json` и `app/play-permissions.txt` не меняются.
- **Откат:** отключение `home.left-feed = "off"` мгновенно отвязывает сервис оверлея; откат на предыдущий APK игнорирует неизвестный ключ `home.left-feed` в `style.toml` (сохраняя его через механизм неизвестных ключей `StyleStore`).
