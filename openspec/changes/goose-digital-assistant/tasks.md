# Tasks

## 1. Физика, геометрия C² и классификация жестов (`physics/`)

- [x] 1.1 Реализовать `Spring2D.kt` (пружины 2-го порядка с `stiff`, `damp`, `impulse`, `isSettled`) и `ActivationRipple.kt` (двунаправленная бегущая затухающая волна `#000` по всем 4 краям экрана от координаты Петра при активации) и проверить unit-тестами затухание и остановку часов в покое.
- [x] 1.2 Реализовать `PerimeterTrack.kt` (непрерывный периметр `[0..2*(W+H))`, сглаживание углов, `resolveAnchorWall` с боковой растяжкой до 40% ширины, мгновенным перещёлкиванием снизу вверх/вбок и с края вниз) и проверить unit-тестами все граничные переходы и инвариант неразрывности корня.
- [x] 1.3 Реализовать `GooseLiquidGeometry.kt` (C²-волна сбоку и снизу с нулевым значением и производной на концах, единый C¹/C² карман без острых углов и V-стыков, касательная S-шея со вторичной инерцией и squash-and-stretch) и `GooseGestureClassifier.kt` (фиксация детентов на `pointerdown`, привязка к `pointerId`, все жесты `bottom ↔ left/right`, короткий пулл, флики) и проверить unit-тестами геометрическую непрерывность и классификацию жестов.

## 2. Состояние, `Versioned`-настройки и координатор (`state/`)

- [x] 2.1 Реализовать `AssistantOverlayState.kt` (`DockEdge`, `PresentationMode`, `AssistantContent`, `ActivationTrigger`, признак сохранения текущего края при повторном вызове) и `AssistantPrefsStore.kt` (`files/digital-assistant.json` через `upgrade/Versioned.kt` v1 с безопасными дефолтами для существующих установок и read-only защитой для `v > 1`), покрыть unit-тестами чтение/запись, апгрейд без файла и защиту от даунгрейда.
- [x] 2.2 Реализовать `AssistantController.kt` и подключить его ленивым синглтоном в `Runtime.kt`, покрыть unit-тестами сохранение края при повторном вызове, переходы `Idle ↔ Listening ↔ Working ↔ Speaking ↔ Dialog ↔ Approval ↔ Stealth` и автоуход при открытии/закрытии IME чужого приложения.

## 3. Системная оболочка `VoiceInteractionSession` (`vis/`, манифест и настройки)

- [x] 3.1 Добавить `VisComposeHost.kt` (4 `ViewTree*Owner`, `performRestore` до `ON_CREATE`, `ON_START` при показе, `ON_STOP` в `onHide` без открепления `ComposeView`, проброс `OnBackPressedDispatcher`), `VisTouchRegion.kt` (`Path → Region`, `TOUCHABLE_INSETS_REGION`, `sessionWindowFlags` `FLAG_NOT_FOCUSABLE`/`FLAG_WATCH_OUTSIDE_TOUCH`, `backEdges`, `ACTION_OUTSIDE`, `setSystemGestureExclusionRects ≤ 120dp`) и `VisKeyboardConnection.kt` (удержание `focusable` до `imeHidden` с таймаутом и сбросом в `onDispose`) и проверить unit-тестами вычисление флагов, `backEdges` и таймаута закрытия IME.
- [x] 3.2 Реализовать `ScreenContextCapture.kt` (`AssistState`, `Bitmap`, таймаут сбора, `LaunchWatchdog`, безопасная очистка и опциональный re-capture без сброса диалога), `AssistantRoleHelper.kt` и сервисы `OmalauncherVoiceInteractionService.kt`, `OmalauncherVoiceInteractionSessionService.kt`, `OmalauncherRecognitionService.kt`, `OmalauncherVoiceInteractionSession.kt` (перехват `onCloseSystemDialogs()` с защитой `SELF_CLOSE_GUARD_MS` и сворачиванием только ввода, `windowAnimations = 0`, очистка в `onHide`/`onDestroy`/`ACTION_SCREEN_OFF`, запуск `ActivationRipple` на текущем краю), проверить unit-тестами политику `onCloseSystemDialogs`, защиту самозакрытия и очистку контекста по watchdog.
- [x] 3.3 Зарегистрировать сервисы и `res/xml/voice_interaction_service.xml` в `app/src/main/AndroidManifest.xml`, не добавляя новых `<uses-permission>`, добавить `DigitalAssistantSettingsScreen.kt` (статус роли ОС, переход в настройки роли, переключатели Always-On, контекста экрана, волны активации и хаптики), строки `res/values*/strings_assistant.xml` во всех 15 локалях (немецкий в lowercase и `du`) и проверить `checkPlayDebugPermissions` и `HardcodedTextTest`.

## 4. Compose-рендер Петра, `#000` интерфейс и маятник в `Home` (`ui/`)

- [x] 4.1 Реализовать `GooseFacePainter.kt` (корона с инерцией, глаза `sleep`/`normal`/`wide`/`visor`, клюв с липсинком, индикатор речи/сканера строго под гусём) и `GooseAssistantStage.kt` (единый `Canvas` + `pointerInput` без экранных подсказок/маяков, парковка `withFrameNanos` при затухании пружин, тактильная хаптика при активации и перещёлкивании корня, автоуход от IME и `stealth` 7dp при иммерсивном видео, расширение `touchableRegion` на время активного драга без лишних `requestLayout`).
- [x] 4.2 Реализовать `BlackSpaceContent.kt` строго внутри `#000` (караоке-субтитры, `Approval`, вопросы, короткий diff/код, компактная карточка OpenUI, синхронизированный `BasicTextField` с `requestFocus()` после `onTextLayout` и постоянным узлом перехвата первого тапа поверх диктовки, без прозрачных `Popup`-меню для совместимости с Android 10) и проверить unit-тестами синхронизацию фокуса и сохранение первого тапа.
- [x] 4.3 Подключить мягкий ограниченный маятник (`±6°` на точке камеры) в `ui/home/Home.kt` при раскрытии диалога ассистента поверх домашнего экрана Omalauncher, не затрагивая сторонние приложения.

## 5. Мост к агенту, проактивным задачам и `DeviceControlHost` (`bridge/`)

- [x] 5.1 Реализовать `AssistantAgentBridge.kt`: связать `AssistantController` с `VoiceSession`, `AgentHub`, `Speech` (`Parakeet` + fallback + открытый текстовый ввод при отказе/постоянном запрете `RECORD_AUDIO`) и `Speaker` (RMS → липсинк клюва и полоски под гусём), обработать честный fallback без установленного Linux/агента и проверить unit-тестами все фазы агента и сценарий отказа в микрофоне.
- [x] 5.2 Подключить доставку готовых фоновых задач `TaskCoordinator` в боковой карман (`side-speak`) и координацию с `app/src/foss/.../DeviceOverlayHost.kt` (когда VIS-поверхность Петра активна, второй плавающий шар не поднимается, а статус шагов и «Стоп» идут в `#000` Петра) и проверить unit-тестами арбитраж оверлеев.
- [x] 5.3 Обновить `docs/ARCHITECTURE.md` описанием подсистемы `digitalassistant/`, механизма `VoiceInteractionSession`, `files/digital-assistant.json` (`Versioned` v1) и координации с `DeviceOverlayHost`.

## 6. Интеграционная верификация

- [x] 6.1 Запустить полный набор проектных проверок из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`, `./gradlew :app:checkPlayDebugPermissions`, а также точечно подтвердить прохождение `HardcodedTextTest` и `CommentPolicyTest` без повышения `comment-baseline.txt`.

## Workflow follow-up

- После ревью и реализации синхронизировать дельта-спеки в `openspec/specs/` и заархивировать change `goose-digital-assistant` через `./scripts/openspec`.
