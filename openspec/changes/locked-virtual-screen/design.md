## Context

На Android 13–17 Omalauncher (`foss`-вариант) запускает виртуальные экраны через Shizuku-сервис `VirtualScreenUserService` (`uid=2000`, `com.android.shell`) с флагами `FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED | FLAG_TRUSTED | FLAG_OWN_FOCUS | FLAG_STEAL_TOP_FOCUS_DISABLED`. При этом на заблокированном устройстве полноценная работа срывалась из-за 6 задокументированных разрывов в коде и политике питания Android:

1. `VirtualScreenUserService.configureDisplayPowerAndIme()` вызывался только в `createDisplay()` и сначала пробовал `(int, boolean)` вместо `(int, int)`, не держал per-display wake-lock и не восстанавливал `PowerGroup` при засыпании.
2. `WAKE_LOCK` был глобально вырезан в `app/src/main/AndroidManifest.xml` (`tools:node="remove"`), а `dev.omalauncher` не входит в Doze-whitelist — при гашении экрана CPU и сеть для `proot`/`agy`/`codex` засыпали.
3. `VdNotificationPlanner` выключал `VdSessionService` на заблокированном экране, если бабл не был скрыт в шторку и не было срочного `pendingApproval`/`pendingQuestion`.
4. `DeviceOverlayHost` / `OverlayHostPlanner` не учитывали `screenLocked` и продолжали монтировать `TYPE_ACCESSIBILITY_OVERLAY` поверх Keyguard.
5. `TaskCoordinator.claimDueScheduledTasks()` жёстко блокировал `requiresDevice && isDeviceLocked`, а `WorkManagerTaskWakeBackend` полагался только на `WorkManager` (подверженный задержкам Doze).

### Результаты живого спайка на Pixel 10 Pro (Android 17, API 37)

Перед проектированием проведены натурные проверки через `app_process` (`uid=2000`, `com.android.shell`) при `Display 0 = DOZE (state=3), isDisplayInteractive(0) = false, isKeyguardLocked = true`:

- **Права `com.android.shell` подтверждены:** `DEVICE_POWER`, `WAKE_LOCK`, `ADD_ALWAYS_UNLOCKED_DISPLAY`, `ADD_TRUSTED_DISPLAY`, `MANAGE_DISPLAYS`, `START_ACTIVITIES_FROM_BACKGROUND`, `INJECT_EVENTS`, `CHANGE_DEVICE_IDLE_TEMP_WHITELIST` — все `granted=true`.
- **Точные сигнатуры API 37 подтверждены:**
  - `IPowerManager.isDisplayInteractive(int)`
  - `IPowerManager.wakeUpWithDisplayId(long, int, String, String, int)`
  - `IPowerManager.userActivity(int, long, int, int)`
  - `IPowerManager.acquireWakeLock(IBinder, int, String, String, WorkSource, String, int, IWakeLockCallback)`
  - `IPowerManager.releaseWakeLock(IBinder, int)`
  - `IDisplayManager.requestDisplayPower(int, int)` (`ok:true` при первом включении, `ok:false` когда уже `STATE_ON` — идемпотентный статус, не ошибка)
  - `IDeviceIdleController.addPowerSaveTempWhitelistApp(String, long, int, int, String)` → `OK`
- **Холодный старт и управление в блокировке подтверждены:** создание `VirtualDisplay` (`displayGroupId=1`, `flags=0x5f88`), `am start --display <vdId>`, `ImageReader` (живые не-чёрные кадры `720x1600`), `injectInputEvent` (свайпы и `KEYCODE_BACK` с подтверждённым изменением пиксельного хеша), `ClipboardManager.setPrimaryClip` и `AccessibilityWindowInfo` для `vdId` — всё отработало при **`Display 0` строго выключенном (`int=false, state=3`) и `keyguardLocked=true`**.
- **Восстановление спящего `vdId` подтверждено:** после принудительного `goToSleepWithDisplayId(vdId)` виртуальный дисплей перешёл в `int=false`, а связка `wakeUpWithDisplayId(vdId)` + `acquireWakeLock(SCREEN_DIM_WAKE_LOCK, ..., vdId, null)` + `userActivity(vdId)` вернула его в `int=true, state=2` **без пробуждения `Display 0`**.
- **Выявленный корнер-кейс из спайка:** при доставке `am start --display <vdId>` уже запущенной задаче (`Warning: Activity not started, intent has been delivered...`) `ImageReader.acquireLatestImage()` возвращал `null` до первого redraw/события, хотя `AccessibilityWindowInfo` для `vdId` уже был готов.

## Goals / Non-Goals

**Goals:**
- Бесшовное продолжение активной сессии `DisplayMode.Virtual` после блокировки устройства.
- Холодный запуск виртуального экрана и отложенных задач (`requiresDevice = true`) при заблокированном экране в состоянии AFU (`UserManager.isUserUnlocked == true`).
- Полная сохранность выключенного состояния `Display 0` (телефон в кармане не загорается).
- Подробное уведомление с действием/приложением и контролами (`Пауза` / `Стоп`) прямо на экране блокировки (`VISIBILITY_PUBLIC`).
- Защита батареи и терморежима, безопасность чувствительных операций и нулевое влияние на `play`-сборку и `app/play-permissions.txt`.

**Non-Goals:**
- Работа `DisplayMode.Main` при заблокированном экране (по-прежнему отключается на `ACTION_SCREEN_OFF`).
- Обход Keyguard, PIN, биометрии или `FLAG_SECURE` приложений.
- Запуск до первой разблокировки после перезагрузки (BFU, `isUserUnlocked == false`).
- Запрос постоянного отключения оптимизации батареи (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) — используем точечный временный Doze-whitelist на время сессии через Shizuku.

## Decisions

### 1. Изолированный power-адаптер в `VirtualScreenUserService` (`VirtualDisplayPowerBridge`)
Все скрытые вызовы `IPowerManager`, `IDisplayManager` и `IDeviceIdleController` выносятся в один небольшой класс `VirtualDisplayPowerBridge` (рядом с `VirtualScreenUserService.kt`) по правилам `android-hidden-api`:
- Однократное кеширование `Method` и binder-прокси через `ServiceManager.getService(...)` (`power`, `display`, `deviceidle`), все вызовы обёрнуты в `runCatching` (ловим `Throwable`), при недоступности деградируем без крэша.
- Жёсткий инвариант: **любая операция с display power / wake / userActivity / per-display WakeLock отклоняется при `displayId <= Display.DEFAULT_DISPLAY`**.
- `ensureDisplayAwake(displayId)`:
  1. Проверяет `isDisplayInteractive(displayId)`. Если `false` (или метод недоступен на API 33–34) — вызывает `wakeUpWithDisplayId(now, WAKE_REASON_APPLICATION, "omalauncher-vd", "com.android.shell", displayId)`.
  2. Вызывает `requestDisplayPower(displayId, Display.STATE_ON)` (сначала `(int, int)`, fallback на `(int, boolean)` для API 35 preview). Результат `false` не считается ошибкой.
  3. Удерживает один per-display `IBinder`-токен `SCREEN_DIM_WAKE_LOCK` (`0x6`) с `displayId = vdId` на каждый активный дисплей (в карте `ConcurrentHashMap<Int, IBinder>`), пока дисплей находится в активном (не paused/waiting) состоянии.
  4. Отправляет `userActivity(displayId, now, 0, 0)` при пробуждении и перед каждым `tap`/`swipe`/`key`/`pasteText`.
- `setDisplayKeepAwake(displayId, awake: Boolean)` в `IVirtualScreenService.aidl`: позволяет процессу приложения сбрасывать per-display `SCREEN_DIM_WAKE_LOCK` на время `Paused`/`AwaitingUser`/`heldForChat` и снова поднимать его при возобновлении работы.
- `grantTempDozeWhitelist(packageName: String, durationMs: Long)` в `IVirtualScreenService.aidl`: вызывает `IDeviceIdleController.addPowerSaveTempWhitelistApp(pkg, durationMs, userId = 0, reasonCode = 0, "omalauncher-vd")` (с дебаунсом, не чаще раза в 90 секунд при lease 5 минут), чтобы не спамить `deviceidle` и не запускать лишние shell-процессы.
- `DisplayManager.DisplayListener` внутри `VirtualScreenUserService`: при `onDisplayChanged(id)` если `id` в списке активных (и не в паузе) ушёл из `STATE_ON` или `isDisplayInteractive(id) == false`, планирует однократное `ensureDisplayAwake(id)` (с анти-петлёй: не чаще раза в 1 с).

*Альтернатива:* вызывать `cmd power` / `cmd deviceidle` через `shizuku.exec(...)`. Отклонено: лишние fork/exec процессы на каждом шаге и отсутствие у `cmd power` гранулярного `wakeUpWithDisplayId` + per-display `WakeLock`.

### 2. CPU `PARTIAL_WAKE_LOCK` и разделение манифестов `foss` / `play`
- В `app/src/main/AndroidManifest.xml` убираем строку `<uses-permission android:name="android.permission.WAKE_LOCK" tools:node="remove" />` и переносим её в новый минимальный `app/src/play/AndroidManifest.xml`.
- В `app/src/foss/AndroidManifest.xml` добавляем `<uses-permission android:name="android.permission.WAKE_LOCK" />`.
- Весь код, использующий `PowerManager.PARTIAL_WAKE_LOCK` (в `VdSessionService` и в общем триггере пробуждения отложенных задач), проверяет `context.declares(Manifest.permission.WAKE_LOCK)` — строго по правилу `AGENTS.md` («Two builds, one language»).
- `VdSessionService` держит `PARTIAL_WAKE_LOCK` с `setReferenceCounted(false)` **только когда есть хотя бы одна виртуальная сессия в активной исполняемой фазе** (`phase in {Invocation, Processing}` и `!paused && !heldForChat && pendingApproval == null && pendingQuestion == null`):
  - каждый шаг/обновление плана продлевает lease `acquire(STEP_LEASE_MS = 180_000L)`;
  - дополнительный общий hard-cap без прогресса (15 минут суммарно при заблокированном экране, сбрасывается при росте `step` или смене `treeHash`/`screenContext`);
  - подписка на `PowerManager.OnThermalStatusChangedListener` (при `>= THERMAL_STATUS_SEVERE` — автопауза/освобождение lock + уведомление) и проверка критического заряда батареи (`<= 5%` и не на зарядке).
  - безусловный `release()` в `onDestroy()` и при переходе всех сессий в неактивное/ожидающее состояние.

### 3. Устойчивый первый кадр (`ScreenPerception` + `VirtualDisplayLauncher`)
Из живого спайка видно: если приложение уже было запущено в фоне и `am start --display <vdId>` доставил intent существующей задаче без перерисовки, `ImageReader` может вернуть `null` на первом `observe()`, хотя `AccessibilityWindowInfo` уже виден.
- В `VirtualDisplayLauncher.buildLaunchAppCommand(...)` оставляем текущий `am start --display <id>`, а в `ScreenPerception.captureVirtual(...)` при `rawBitmap == null` на первой половине ретраев вызываем `controller.ensureDisplayAwake(resolvedId)` (прогревает `PowerGroup` + `userActivity` + `requestDisplayPower`); если `ImageReader` всё ещё `null`, а `VdWindowTree` нашёл непустое окно на `resolvedId`, пробуем один мягкий redraw-триггер (например, безопасный `ensureDisplayAwake` + `VIRTUAL_FRAME_RETRIES` до ~2.5 с), и только потом возвращаем ошибку.
- Если при заблокированном экране на нестандартной OEM-прошивке `VdWindowTree.captureVirtual()` вернул 0 узлов при живом не-чёрном кадре, существующий механизм `tree.blindTree == true` автоматически рисует координатную сетку (`drawGrid = true`), а в метаданные наблюдения добавляем пометку `a11y_empty_while_locked` для агента.

### 4. Координация Lockscreen UX (`DeviceControlHostImpl` + `DeviceOverlayHost` + `VdSessionService`)
- `DeviceControlHostImpl` отслеживает `screenLockedFlow` по `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON` (проверка `KeyguardManager.isKeyguardLocked`) и `ACTION_USER_PRESENT` (сейчас слушает только `SCREEN_OFF` и `USER_PRESENT`, без `SCREEN_ON`, что важно при разблокировке по лицу/отпечатку или без PIN).
- При `ACTION_SCREEN_OFF`:
  - если `settings.allowLockedVirtualScreen == false` → `session.onScreenOff(stopVirtual = true)` останавливает и виртуальные сессии (чистый rollback-переключатель);
  - если `settings.allowLockedVirtualScreen == true` → `session.onScreenOff(stopVirtual = false)` останавливает только `DisplayMode.Main`, а для активных виртуальных сессий вызывает `virtualDisplayController.ensureDisplayAwake(displayId)` и продлевает Doze temp-whitelist.
- `DeviceOverlayHost` получает `screenLocked: StateFlow<Boolean>` и прокидывает его в `OverlayHostPlanner.plan(..., screenLocked)`:
  - при `screenLocked == true`: `mountBubble = false`, `mountConfirm = false`, `triggerVirtualLaunch = false`, `pulseMultiVirtualAdded = false`, субтитры и поповер скрываются;
  - при переходе `screenLocked: true -> false` (`ACTION_USER_PRESENT`), если виртуальная сессия уже была активна (`virtualSessionActive == true`), бабл просто монтируется без повторного `triggerVirtualLaunch`.
- `VdNotificationPlanner.plan(...)` в `VdSessionService.kt`:
  - при `screenLocked == true` и `virtuals.isNotEmpty()` **всегда** возвращает `active = true` (игнорируя `!bubbleHiddenInShade`), чтобы `VdSessionService` работал как FGS и показывал живую карточку на экране блокировки;
  - в `buildProgressNotification(plan)` при `screenLocked == true` скрываем бессмысленную на локскрине кнопку `Показать шар`, оставляя релевантные действия (`Пауза`/`Продолжить`, `Стоп`, а при `Approval`/`WaitingInChat` — `Открыть`/`Чат`, `Стоп`), и выставляем `VISIBILITY_PUBLIC` на обоих каналах (`CHANNEL_PROGRESS` и `CHANNEL_ALERTS`), т.к. пользователь явно выбрал показ деталей на экране блокировки.
- `ACTION_HANDOFF` при `screenLocked == true`: не двигаем задачу молча за Keyguard — открываем `VdViewerActivity` / `MainActivity` с запросом снятия Keyguard (`KeyguardManager.requestDismissKeyguard`) и выполняем handoff только после разблокировки (либо уведомляем, если пользователь отменил разблокировку).

### 5. Холодный старт, AFU vs BFU и точное пробуждение отложенных задач
- Добавляем проверку `UserManager.isUserUnlocked` в `Runtime` и `DeviceControlHostImpl`.
- `TaskCoordinator.claimDueScheduledTasks(...)` принимает параметр `canRunDeviceWhileLocked: Boolean` (вычисляется в `Runtime`: `isUserUnlocked && settings.allowLockedVirtualScreen && deviceControl.canRunLockedVirtualScreen()` — т.е. `foss`, `sdk >= 33`, `displayMode != DisplayMode.Main`, `shizukuReady`, `accessibilityReady`):
  - если `task.requiresDevice && isDeviceLocked && !canRunDeviceWhileLocked` → прежний путь `waitingForUnlock = true` + `NotifyWaitingUnlock`;
  - если `task.requiresDevice && isDeviceLocked && canRunDeviceWhileLocked` → `DispatchNow`, запуск промпта агенту с указанием выполнить на виртуальном экране;
  - при `DispatchNow` во время `isDeviceLocked == true` `Runtime` держит короткий `PARTIAL_WAKE_LOCK` (напр. 60 с, если `context.declares(WAKE_LOCK)`) на время старта агента до создания `VirtualDisplay` (когда эстафету подхватывает `VdSessionService`).
- Для своевременного пробуждения в Doze (`WorkManagerTaskWakeBackend.kt` + новый `ScheduledAlarmReceiver` в `foss`/`main`):
  - при `scheduleOneShotAt(taskId, triggerAtMs)` помимо WorkManager ставим `AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, triggerAtMs, pendingIntent)` (не требует `SCHEDULE_EXACT_ALARM`, работает в Doze и в `play`, и в `foss`!). Получатель будит `Runtime.evaluateScheduledTasks(triggerTaskId)` с коротким `goAsync()` + `PARTIAL_WAKE_LOCK` (если объявлен). Дублирующий запуск защищён атомарным переходом статуса задачи в `TaskCoordinator.claimDueScheduledTasks` (идемпотентность).

### 6. Настройка, таймауты ожидания и корнер-кейсы безопасности
- `DeviceControlSettings.allowLockedVirtualScreen: Boolean` (ключ `"device_control_allow_locked_vd"`, дефолт `true`). Новая опция не ломает старые установки: при отсутствии ключа возвращается `true`, миграция не требуется.
- В `DeviceControlSession`:
  - при `pendingApproval`, `pendingQuestion`, `heldForChat` или 3+ подряд чёрных кадрах (`secureBlackFrame`) при заблокированном экране: сессия **не** автоподтверждается, уведомляет `VdSessionService` (alert-канал), отпускает `keepAwake` через `backend.setDisplayKeepAwake(displayId, false)` и использует расширенный таймаут ожидания на локскрине (`LOCKED_WAIT_TIMEOUT_MS = 600_000L`), чтобы пользователь успел достать телефон и подтвердить.
  - детекция окон биометрии/подтверждения учётных данных (`com.android.systemui` BiometricPrompt / `ConfirmDeviceCredential*` в `VdWindowTree` на `vdId`) — немедленный перевод в ожидание пользователя и alert-уведомление, без холостых попыток тапа.
- В `PermissionsScreen`: `SwitchRow` для `allowLockedVirtualScreen` + строки во всех 15 локалях (`values`, `ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`).

## Risks / Trade-offs

- **Риск (Android OEM / будущие релизы SDK):** скрытые методы `IPowerManager.wakeUpWithDisplayId`, `IPowerManager.acquireWakeLock(..., displayId, ...)` и `IDeviceIdleController.addPowerSaveTempWhitelistApp` могут сменить сигнатуру на Android 18+.
  - *Митигация:* все вызовы изолированы в `VirtualDisplayPowerBridge`, кешируются один раз, обёрнуты в `runCatching(Throwable)` с fallback (`requestDisplayPower` → `userActivity` → штатный `PARTIAL_WAKE_LOCK`) и диагностируются кнопкой `Test virtual display` в `PermissionsScreen`.
- **Риск (батарея при зависшем агенте в кармане):** `PARTIAL_WAKE_LOCK` + `SCREEN_DIM_WAKE_LOCK(vdId)` могут расходовать заряд, если агент зациклится.
  - *Митигация:* lease-модель (`acquire(180s)` только при активном прогрессе), hard-cap 15 мин без прогресса, сброс wake-lock во всех фазах ожидания/паузы, авто-стоп при `THERMAL_STATUS_SEVERE` или заряде ≤ 5% без зарядки.
- **Риск (приложения с жёсткой проверкой Keyguard / банковские / `FLAG_SECURE`):** некоторые приложения сами проверяют `KeyguardManager.isKeyguardLocked` или рисуют чёрный экран.
  - *Митигация:* существующий `BlackFrameTracker` (3 чёрных кадра) + детектор `BiometricPrompt`/`ConfirmDeviceCredential` сразу переводят сессию в ожидание пользователя и шлют alert на локскрин.
- **Риск (отсутствие `SCHEDULE_EXACT_ALARM`):** `AlarmManager.setAndAllowWhileIdle` имеет погрешность в несколько минут в глубоком Doze.
  - *Митигация:* это приемлемый компромисс без лишнего опасного разрешения и без воздействия на Play-политику; в обычном сне срабатывает с точностью до секунд.

## Migration Plan

- **Существующие установки:** `DeviceControlSettings.allowLockedVirtualScreen` читает `prefs.getBoolean(KEY_ALLOW_LOCKED_VD, true)` — миграция данных не требуется, старые конфиги работают автоматически.
- **Каналы уведомлений:** `CHANNEL_ALERTS` получает `lockscreenVisibility = Notification.VISIBILITY_PUBLIC` (на Android 8+ существующий канал сохраняет старую видимость у уже установленного приложения; если системный канал не обновит видимость, при необходимости создаём версию `device_control_alerts_v2` и удаляем старую `device_control_alerts`, аналогично `LEGACY_CHANNEL_PROGRESS_V1` в `VdSessionService.kt:808-809`).
- **Откат:** отключение `allowLockedVirtualScreen` в `PermissionsScreen` возвращает поведение к текущему `main` (виртуальные сессии останавливаются на `ACTION_SCREEN_OFF`, отложенные задачи снова ждут разблокировки); `play`-вариант не содержит новых разрешений и скрытых вызовов.

## Open Questions

- Нет незакрытых архитектурных блокеров: все 5 технических неизвестных (сигнатуры Android 17, права `com.android.shell`, холодный старт VD в блокировке без пробуждения Display 0, `ImageReader`/`injectInputEvent`/`AccessibilityWindowInfo` в блокировке, восстановление спящего `vdId`) подтверждены на живом Pixel 10 Pro.
