# Spec Delta: locked-virtual-screen

## Purpose

Обеспечить непрерывную работу и холодный запуск виртуального экрана (`DisplayMode.Virtual`) и управляющего им агента при заблокированном телефоне (AFU) без пробуждения физического дисплея (`Display 0`), с отображением живого статуса на экране блокировки, защитой от утечек батареи и строгим соблюдением безопасности.

## ADDED Requirements

### Requirement: Per-display PowerGroup keep-alive without waking Display 0

Система (FOSS / `VirtualScreenUserService`) MUST удерживать виртуальный дисплей (`displayId > Display.DEFAULT_DISPLAY`) в интерактивном состоянии (`STATE_ON`, `isDisplayInteractive(vdId) == true`) при заблокированном физическом экране (`Display 0`), не пробуждая и не разблокируя `Display 0`.

#### Scenario: Активная виртуальная сессия продолжается после блокировки телефона
- **WHEN** пользователь блокирует телефон (`ACTION_SCREEN_OFF`) во время активной сессии `DisplayMode.Virtual` и включена настройка `allowLockedVirtualScreen`
- **THEN** сессия `DisplayMode.Virtual` не останавливается (в отличие от `DisplayMode.Main`)
- **AND** `VirtualScreenUserService` проверяет интерактивность `vdId` и при необходимости вызывает целевое пробуждение `wakeUpWithDisplayId(vdId)`, `requestDisplayPower(vdId, STATE_ON)`, `userActivity(vdId)` и удерживает per-display `SCREEN_DIM_WAKE_LOCK(vdId)`
- **AND** физический дисплей `Display 0` остаётся выключенным (`isDisplayInteractive(0) == false`) и заблокированным (`isKeyguardLocked == true`)

#### Scenario: Восстановление виртуального дисплея после засыпания его PowerGroup
- **WHEN** `PowerGroup` виртуального дисплея `vdId` переходит в неинтерактивное состояние (по таймауту или системному событию) во время активной работы агента
- **THEN** `DisplayListener` и pre-flight проверка перед `tap`/`swipe`/`key`/`pasteText`/`observe`/`open` вызывают `ensureDisplayAwake(vdId)` с гвардом `vdId > Display.DEFAULT_DISPLAY`
- **AND** `vdId` возвращается в `isDisplayInteractive(vdId) == true` без пробуждения `Display 0`

#### Scenario: Безусловное освобождение per-display WakeLock
- **WHEN** виртуальный дисплей освобождается (`releaseDisplay`, `releaseAll`, `destroy`), связь с Shizuku разрывается (`onServiceDisconnected`) или сессия переходит в `Paused` / `AwaitingUser` / `heldForChat`
- **THEN** per-display `SCREEN_DIM_WAKE_LOCK(vdId)` немедленно освобождается, а при выключенной настройке `allowLockedVirtualScreen` блокировка экрана останавливает виртуальную сессию корректно с освобождением всех ресурсов

### Requirement: CPU WakeLock, временный Doze-whitelist и защита батареи

Система MUST предотвращать засыпание CPU и обрыв сети в Doze во время активного исполнения шагов на виртуальном экране при заблокированном телефоне, при этом ограничивая потребление энергии жёсткими предохранителями.

#### Scenario: Удержание CPU и сети только на время реального исполнения шагов
- **WHEN** хотя бы одна виртуальная сессия находится в активной фазе исполнения (`Invocation` / `Processing`) при заблокированном экране
- **THEN** `VdSessionService` (при наличии `context.declares(Manifest.permission.WAKE_LOCK)`) удерживает ref-counted `PARTIAL_WAKE_LOCK` с конечным lease-таймаутом, обновляемым при прогрессе шагов
- **AND** через Shizuku (`IDeviceIdleController.addPowerSaveTempWhitelistApp` с безопасным fallback на `cmd deviceidle tempwhitelist`) выдаётся ограниченный по времени Doze-whitelist для `dev.omalauncher` и активного пакета целевого приложения на `vdId`

#### Scenario: Освобождение ресурсов при паузе, ожидании, перегреве или зависании
- **WHEN** все виртуальные сессии перешли в `Paused`, `pendingApproval`, `pendingQuestion` или `heldForChat`, либо истёк hard-cap без прогресса, либо устройство достигло `THERMAL_STATUS_SEVERE` или критического заряда батареи
- **THEN** `PARTIAL_WAKE_LOCK` и per-display `SCREEN_DIM_WAKE_LOCK` освобождаются
- **AND** при срабатывании защитного лимита (перегрев / критическая батарея / hard-cap) сессия безопасно приостанавливается или завершается с уведомлением пользователя

#### Scenario: Сохранение минимальных разрешений Play-сборки
- **WHEN** собирается вариант `play`
- **THEN** список разрешений в `app/play-permissions.txt` не изменяется (`WAKE_LOCK` остаётся удалённым в `play` через `tools:node="remove"`), а общий код проверяет `context.declares(Manifest.permission.WAKE_LOCK)`

### Requirement: Устойчивый захват первого кадра и Accessibility на заблокированном экране

Система MUST надёжно получать кадры `ImageReader` и дерево интерфейса с `vdId` при заблокированном `Display 0`, включая случай доставки intent уже запущенному приложению.

#### Scenario: Повторная доставка intent существующей активности на новом виртуальном дисплее
- **WHEN** после `am start --display <vdId>` активность уже существовала и `ImageReader.acquireLatestImage()` временно возвращает `null`, хотя `AccessibilityWindowInfo` для `vdId` уже присутствует
- **THEN** конвейер наблюдения (`ScreenPerception` / `VirtualScreenUserService`) инициирует `ensureDisplayAwake(vdId)` + мягкий redraw-триггер (или короткий retry без порчи состояния экрана) до получения первого не-пустого кадра вместо мгновенного падения с `virtual display frame unavailable`

#### Scenario: Fallback при недоступности Accessibility-дерева в блокировке
- **WHEN** на конкретной прошивке `PhoneControlService.windowsOnAllDisplays.get(vdId)` при активном Keyguard возвращает пустой список окон, но кадр `ImageReader` получен
- **THEN** наблюдение не падает и переключается на режим `blindTree` с координатной сеткой (и/или `uiautomator dump` при необходимости), чтобы агент мог продолжать работу по скриншоту

### Requirement: Lockscreen UX, видимость уведомлений и управление оверлеями

На заблокированном экране система MUST скрывать плавающие оверлеи на `Display 0` и показывать подробное уведомление о работе виртуального экрана прямо на экране блокировки.

#### Scenario: Переключение с плавающего бабла на lockscreen-уведомление при блокировке
- **WHEN** телефон заблокирован (`screenLocked == true`) и активна хотя бы одна виртуальная сессия
- **THEN** `OverlayHostPlanner` скрывает плавающий бабл, субтитры, поповер и launch-анимацию на `Display 0` (не рендерит и не перехватывает касания поверх Keyguard)
- **AND** `VdNotificationPlanner` принудительно возвращает `active = true`, запуская `VdSessionService` с уведомлением `VISIBILITY_PUBLIC`, отображающим текущее приложение, конкретное действие/шаг и кнопки `Пауза` и `Стоп` (без неработающей на замке кнопки `Показать шар`)

#### Scenario: Возврат бабла при разблокировке устройства
- **WHEN** пользователь разблокирует телефон (`ACTION_USER_PRESENT`), а виртуальная сессия продолжает работать
- **THEN** `DeviceOverlayHost` восстанавливает плавающий бабл без повторного проигрывания полноэкранной launch-анимации, а `VdSessionService` возвращается к обычному правилу отображения уведомления

#### Scenario: Безопасный handoff с экрана блокировки
- **WHEN** пользователь или система инициирует `ACTION_HANDOFF` (перевод задачи на основной экран) при `screenLocked == true`
- **THEN** задача не теряется молча за Keyguard: система уведомляет о необходимости разблокировать экран (либо переводит на основной экран после снятия Keyguard)

### Requirement: Холодный старт виртуального экрана и отложенных задач в блокировке (AFU vs BFU)

Система MUST разрешать холодный запуск виртуального экрана и отложенных задач с `requiresDevice = true` на заблокированном телефоне после первой разблокировки (AFU) и продолжать откладывать запуск до первой разблокировки после перезагрузки (BFU).

#### Scenario: Отложенная задача срабатывает на заблокированном телефоне (AFU)
- **WHEN** наступает время отложенной задачи (`requiresDevice == true`), телефон заблокирован (`isKeyguardLocked == true`), но пользовательское хранилище уже расшифровано (`UserManager.isUserUnlocked == true`), включена настройка `allowLockedVirtualScreen`, Shizuku готов и режим не `DisplayMode.Main`
- **THEN** `TaskCoordinator` выдаёт `ScheduledDispatchAction.DispatchNow` вместо `NotifyWaitingUnlock`
- **AND** планировщик пробуждения в `foss` использует `AlarmManager.setAndAllowWhileIdle` (с фоллбэком на `WorkManager`) и короткий `PARTIAL_WAKE_LOCK` на время передачи промпта агенту
- **AND** агент создаёт `VirtualDisplay` и выполняет задачу при выключенном `Display 0`

#### Scenario: Телефон в состоянии BFU (до первой разблокировки после перезагрузки) или Shizuku/настройка недоступны
- **WHEN** `UserManager.isUserUnlocked == false`, либо выключена `allowLockedVirtualScreen`, либо Shizuku недоступен, либо выбран `DisplayMode.Main`
- **THEN** `TaskCoordinator` сохраняет прежнее поведение `waitingForUnlock = true` и публикует `ScheduledTaskNotifier.postWaitingUnlock(...)`

### Requirement: Безопасность чувствительных действий, биометрии и настройка пользователя

Система MUST исключать несанкционированные чувствительные действия и бесконечные циклы на заблокированном экране и предоставлять пользователю явный контроль в настройках.

#### Scenario: Чувствительное действие, вопрос или биометрия/FLAG_SECURE на локскрине
- **WHEN** на заблокированном экране возникает `pendingApproval`, `pendingQuestion`, `heldForChat`, окно биометрии/подтверждения PIN или 3+ подряд чёрных кадра (`FLAG_SECURE`)
- **THEN** действие не автоподтверждается
- **AND** сессия переводится в ожидание пользователя с расширенным lockscreen-таймаутом, освобождает CPU/display wake-lock и публикует high-priority alert-уведомление на экране блокировки с описанием того, что нужно подтвердить

#### Scenario: Настройка «Работать на заблокированном экране» и диагностика
- **WHEN** пользователь открывает раздел управления устройством в `PermissionsScreen`
- **THEN** доступен переключатель `allowLockedVirtualScreen` (по умолчанию включён, со строками во всех 15 локалях), а диагностика `runDiagnostic()` дополнительно проверяет доступность per-display keep-alive (`isDisplayInteractive` / `userActivity` / `requestDisplayPower`)
