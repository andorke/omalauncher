## Why

Сейчас виртуальный экран (`DisplayMode.Virtual`) фактически перестаёт работать, когда телефон заблокирован:

1. **Потеря интерактивности виртуального дисплея и фриз CPU/сети:**
   - [VirtualScreenUserService.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/foss/kotlin/dev/omalauncher/system/devicecontrol/virtualscreen/VirtualScreenUserService.kt) вызывает `requestDisplayPower` только один раз при `createDisplay()` (и сначала пробует устаревшую `boolean`-сигнатуру), не держит per-display `WakeLock` и не восстанавливает `PowerGroup` при засыпании.
   - `WAKE_LOCK` вырезан в `app/src/main/AndroidManifest.xml` (`tools:node="remove"`) и не возвращён в `app/src/foss/AndroidManifest.xml`, поэтому ни `VdSessionService`, ни `VirtualScreenUserService` не держат `PARTIAL_WAKE_LOCK` — при гашении экрана CPU засыпает и фризит `proot`/`agy`/`codex` и MCP-цикл, а Doze режет сеть.
2. **Слепой UX на экране блокировки:**
   - [DeviceOverlayHost.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/foss/kotlin/dev/omalauncher/system/devicecontrol/overlay/DeviceOverlayHost.kt) не знает о `screenLocked` и пытается держать плавающий бабл/субтитры/launch-glow поверх Keyguard.
   - [VdSessionService.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/foss/kotlin/dev/omalauncher/system/devicecontrol/VdSessionService.kt) (`VdNotificationPlanner`) вообще не запускает FGS-сервис на заблокированном экране, если бабл не скрыт в шторку и нет срочного `pendingApproval`/`pendingQuestion`.
3. **Запрет холодного старта при блокировке:**
   - [TaskCoordinator.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/assistant/TaskCoordinator.kt) и [Runtime.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/Runtime.kt) безусловно переводят `requiresDevice` отложенные задачи в `waitingForUnlock`, а [WorkManagerTaskWakeBackend.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/assistant/WorkManagerTaskWakeBackend.kt) использует только `WorkManager`, который Doze откладывает.

Живая проверка на Pixel 10 Pro (Android 17, API 37) подтвердила техническую выполнимость без пробуждения физического экрана (`Display 0`): `com.android.shell` (Shizuku) имеет все необходимые права (`DEVICE_POWER`, `WAKE_LOCK`, `ADD_ALWAYS_UNLOCKED_DISPLAY`, `ADD_TRUSTED_DISPLAY`, `MANAGE_DISPLAYS`, `START_ACTIVITIES_FROM_BACKGROUND`, `INJECT_EVENTS`, `CHANGE_DEVICE_IDLE_TEMP_WHITELIST`), холодный старт `VirtualDisplay`, `am start --display`, `ImageReader`, `injectInputEvent` (свайпы и клавиши), `ClipboardManager` и `AccessibilityWindowInfo` для `vdId` работают при `Display 0 = DOZE/OFF` и `isKeyguardLocked = true`, а спящий `vdId` восстанавливается в `interactive=true` через `IPowerManager.wakeUpWithDisplayId` + per-display `SCREEN_DIM_WAKE_LOCK` + `userActivity` без пробуждения `Display 0`.

## What Changes

- **Keep-alive виртуального дисплея (FOSS / Shizuku):** изолированный адаптер скрытых вызовов `IPowerManager` / `IDisplayManager` / `IDeviceIdleController` в `VirtualScreenUserService` — per-display `SCREEN_DIM_WAKE_LOCK(vdId)`, `wakeUpWithDisplayId(vdId)`, `userActivity(vdId)`, `requestDisplayPower(vdId, STATE_ON)` (с приоритетом `(int, int)`), наблюдение `DisplayListener` и авто-восстановление при засыпании `vdId`, строго с гвардом `displayId > Display.DEFAULT_DISPLAY`.
- **Устойчивый первый кадр при повторном использовании задачи:** обработка ситуации из живого спайка, когда `am start --display <vdId>` доставляет intent уже запущенной активности и `ImageReader` временно возвращает `null` до первого redraw/инпута.
- **CPU `PARTIAL_WAKE_LOCK` и временный Doze-whitelist (FOSS):** возврат `android.permission.WAKE_LOCK` только в `app/src/foss/AndroidManifest.xml` (с сохранением `tools:node="remove"` в `play`, без изменений `app/play-permissions.txt`), ref-counted `PARTIAL_WAKE_LOCK` в `VdSessionService` с hard-cap по времени без прогресса и защитой по батарее/перегреву + сессионный `IDeviceIdleController.addPowerSaveTempWhitelistApp` через Shizuku для `dev.omalauncher` и целевого приложения.
- **Lockscreen UX и оверлеи:** передача `screenLocked` в `DeviceOverlayHost` (скрывать бабл, субтитры, поповер и launch-glow при блокировке и восстанавливать бабл при `ACTION_USER_PRESENT` без повторной launch-анимации); принудительный показ подробной прогресс-нотификации `VdSessionService` (`VISIBILITY_PUBLIC`, приложение + действие + Пауза/Стоп) на экране блокировки; безопасная обработка `ACTION_HANDOFF` с локскрина.
- **Холодный старт и отложенные задачи на заблокированном девайсе:** различение BFU (`UserManager.isUserUnlocked == false` → `waitingForUnlock`) и AFU (`isUserUnlocked == true` → запуск на виртуальном экране при включённой настройке, готовности Shizuku и `displayMode != Main`); точное пробуждение отложенных задач в Doze (`AlarmManager.setAndAllowWhileIdle` + короткий `PARTIAL_WAKE_LOCK` на передачу промпта агенту с фоллбэком на `WorkManager`).
- **Настройка и диагностика:** переключатель `allowLockedVirtualScreen` в `DeviceControlSettings` (по умолчанию `true`) и в `PermissionsScreen` (все 15 локалей) + проверка per-display keep-alive в `runDiagnostic()`.
- **Безопасность на локскрине:** чувствительные действия (`pendingApproval`), вопросы (`pendingQuestion` / `heldForChat`), биометрия/PIN/`FLAG_SECURE` (3+ чёрных кадра) никогда не автоподтверждаются, переводят сессию в ожидание пользователя, освобождают CPU/display wake-lock и шлют заметный алерт на локскрин.

## Capabilities

### New Capabilities
- `locked-virtual-screen`: продолжение и холодный старт работы агента на виртуальном экране при заблокированном физическом дисплее (без пробуждения Display 0), управление питанием `PowerGroup`, CPU/Doze keep-alive, lockscreen-уведомления и политика безопасности/батареи.

### Modified Capabilities
- (Нет существующих main-спек в `openspec/specs/` для device-control/scheduled-tasks; все требования фиксируются в новой capability `locked-virtual-screen`.)

## Impact

- **FOSS-слой device-control:** `VirtualScreenUserService.kt`, `IVirtualScreenService.aidl`, `VirtualDisplayController.kt`, `ScreenPerception.kt`, `DeviceControlHostImpl.kt`, `DeviceControlSession.kt`, `VdSessionService.kt`, `DeviceOverlayHost.kt`, `app/src/foss/AndroidManifest.xml`.
- **Общий слой настроек и планировщика:** `DeviceControlSettings.kt`, `PermissionsScreen.kt`, `TaskCoordinator.kt`, `Runtime.kt`, `WorkManagerTaskWakeBackend.kt`, `app/src/main/AndroidManifest.xml`, `app/src/play/AndroidManifest.xml`, `res/values*/strings_device_control.xml` (15 локалей).
- **Play-сборка:** `app/play-permissions.txt` не меняется; все скрытые API и `WAKE_LOCK` изолированы в `foss` (и проверяются через `context.declares(...)` там, где код общий).
- **Границы:** не трогаем `DisplayMode.Main` (он по-прежнему останавливается на `ACTION_SCREEN_OFF`), не обходим Keyguard/биометрию и не будим физический экран.
