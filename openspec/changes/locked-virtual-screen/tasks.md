# Tasks

## 1. Per-display PowerGroup keep-alive и Doze-whitelist (FOSS / Shizuku)

- [x] 1.1 Вынести скрытые вызовы `IPowerManager`, `IDisplayManager` и `IDeviceIdleController` в изолированный адаптер `VirtualDisplayPowerBridge` (кешированные `Method`, `runCatching(Throwable)`, жёсткий гвард `displayId > Display.DEFAULT_DISPLAY`, приоритет `requestDisplayPower(int, int)` перед `(int, boolean)`) и проверить unit-тестами в `VirtualDisplayContractTest`
- [x] 1.2 Расширить `IVirtualScreenService.aidl`, `VirtualScreenUserService` и `VirtualDisplayController`: добавить `ensureDisplayAwake(displayId)`, `setDisplayKeepAwake(displayId, awake)`, `grantTempDozeWhitelist(packageName, durationMs)`, `DisplayListener` с анти-петлёй и освобождением per-display `SCREEN_DIM_WAKE_LOCK` в `releaseDisplay`/`releaseAll`/`destroy`/`onServiceDisconnected`; проверить тестами `VirtualDisplayContractTest`
- [x] 1.3 Обновить `ScreenPerception.captureVirtual()` для обработки пустого первого кадра при доставке intent уже запущенной задаче (`ensureDisplayAwake` + retry при живом окне) и пометки пустого A11y-дерева в блокировке; покрыть тестами в `PerceptionAndLockTest`

## 2. Манифесты `foss`/`play`, CPU `PARTIAL_WAKE_LOCK` и защита батареи

- [x] 2.1 Перенести `WAKE_LOCK tools:node="remove"` из `app/src/main/AndroidManifest.xml` в `app/src/play/AndroidManifest.xml`, добавить `WAKE_LOCK` в `app/src/foss/AndroidManifest.xml` и проверить, что `app/play-permissions.txt` не изменился (`:app:lintPlayDebug`)
- [x] 2.2 Добавить в `VdSessionService` ref-counted `PARTIAL_WAKE_LOCK` (под проверкой `context.declares(Manifest.permission.WAKE_LOCK)`), продлеваемый только при активном исполнении шагов, с hard-cap без прогресса и защитой по `THERMAL_STATUS_SEVERE` / низкому заряду, а также вызов `grantTempDozeWhitelist` для `dev.omalauncher` и активного пакета целевого приложения; проверить unit-тестами

## 3. Lockscreen UX, оверлеи и безопасный handoff

- [x] 3.1 Передавать `screenLocked` (`ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON` + `isKeyguardLocked`, `ACTION_USER_PRESENT`) из `DeviceControlHostImpl` в `DeviceOverlayHost` и `OverlayHostPlanner`: скрывать бабл, субтитры, поповер и launch-анимацию при блокировке и восстанавливать бабл при разблокировке без повторного `triggerVirtualLaunch`; покрыть тестами в `OverlayStateTest`
- [x] 3.2 Обновить `VdNotificationPlanner` и `VdSessionService`: при `screenLocked == true` всегда держать `VdSessionService` активным для виртуальных сессий, показывать приложение и текущее действие с `VISIBILITY_PUBLIC` (включая `CHANNEL_ALERTS`), скрывать кнопку `Показать шар` на замке и безопасно обрабатывать `ACTION_HANDOFF` с локскрина (запрос снятия Keyguard); покрыть тестами в `OverlayStateTest`

## 4. Холодный старт в блокировке (AFU vs BFU), отложенные задачи и настройки

- [x] 4.1 Добавить настройку `DeviceControlSettings.allowLockedVirtualScreen` (дефолт `true`), прокинуть в `DeviceControlHostImpl.onScreenOff()` и `PermissionsScreen` с локализацией во всех 15 `res/values*/strings_device_control.xml`, расширить `runDiagnostic()` проверкой per-display keep-alive; проверить `HardcodedTextTest` и `DeviceControlCoreTest`
- [x] 4.2 Разделить BFU (`UserManager.isUserUnlocked == false`) и AFU в `TaskCoordinator` и `Runtime.evaluateScheduledTasks`: разрешать `DispatchNow` для `requiresDevice` при `isDeviceLocked && canRunDeviceWhileLocked`, добавить `AlarmManager.setAndAllowWhileIdle` + `ScheduledAlarmReceiver` с коротким `PARTIAL_WAKE_LOCK` (под `context.declares(WAKE_LOCK)`) поверх `WorkManagerTaskWakeBackend`; покрыть тестами в `TaskWakeSchedulerTest` и `AssistantTasksBridgeTest`

## 5. Политика безопасности на заблокированном экране

- [x] 5.1 В `DeviceControlSession` и `VdWindowTree`: при `screenLocked == true` для `pendingApproval`, `pendingQuestion`, `heldForChat`, 3+ чёрных кадров (`FLAG_SECURE`) и окон биометрии/подтверждения PIN (`BiometricPrompt` / `ConfirmDeviceCredential`) переводить сессию в ожидание пользователя с расширенным lockscreen-таймаутом, отпускать CPU/display wake-lock (`setDisplayKeepAwake(false)`) и слать alert-уведомление; покрыть тестами в `DeviceControlSessionTest` и `PerceptionAndLockTest`

## 6. Интеграционная проверка

- [x] 6.1 Прогнать полные проверки из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar` и `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (включая `CommentPolicyTest`, `HardcodedTextTest`, `checkPlayPermissions`) и убедиться в чистоте `git status`

## Workflow follow-up

- После реализации и верификации выполнить `openspec verify`, синхронизацию delta-спек и архивирование change по явному запросу пользователя.
