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

## 7. Редизайн v2: 2D LED Пётр (14 эмоций), белая LED-шея, Editorial Mono-Stream и компактный низ

- [x] 7.1 Добавить `ScreenCornerRadii`, `buildRoundedPerimeterMorph` (`PathFillType.EvenOdd`) и arc-length пересэмплирование белой LED-шеи в `GooseLiquidGeometry.kt`, обновить `GooseGestureClassifier.kt` (убрать верхнюю зону `isInDismissZone`, добавить выталкивание за край с `Bottom`/`Left`/`Right` → `Dismiss`).
- [x] 7.2 Переработать `GooseFacePainter.kt` на точную LED-палитру `GooseKingMatrix`, батчинг `drawPoints(PointMode.Points)`, постоянную живую белую LED-шею везде (низ, край, карман, полёт в `#000` кожухе) и все 14 анимированных эмоций (`GooseEmotion` + `Poke Combo 1→3`), полностью убрав кромку (`rimAmount`).
- [x] 7.3 Убрать маятник `homeSwayDeg` из `Home.kt` и `backdropDark`/`BackdropLuminance.kt`; добавить `AssistantFeedEntry`, `feed`, `agentThinking`, `turnDoneSeq` в `AssistantOverlayState.kt`, `AssistantController.kt` и `AssistantAgentBridge.kt`.
- [x] 7.4 Обновить `VisTouchRegion.kt` (`watchOutsideTouch`) и `OmalauncherVoiceInteractionSession.kt` (чтение аппаратных `RoundedCorner`, тап-мимо Dismiss в `Bottom` с защитой `Approval`, без влияния на боковой Always-On).
- [x] 7.5 Пересобрать `GooseAssistantStage.kt` (компактный низ `~17.5%`, компактный край `~44dp`, без верхней капсулы `× Dismiss`, тап по Петру внизу = `Poke Combo 1→3`, сохранение всех ритмов `GooseMotionController` и `PerimeterTrack`) и `BlackSpaceContent.kt` (листаемый `01 · Editorial Mono-Stream` внизу и в кармане без кнопки `×`, строгий safe-zone) + строки в 15 локалях.
- [x] 7.6 Обновить JVM unit-тесты, прогнать полный Gradle CI (`:owl:test`, `:app:testFossDebugUnitTest`, `CommentPolicyTest`, `HardcodedTextTest`, `checkPlayDebugPermissions`, `:app:assembleFossDebug`, `:app:lintFossDebug`, `:app:lintPlayDebug`), проверить скриншотами на эмуляторе Android 35 и установить через `adb install -r` на Pixel 10 Pro со сверкой SHA256.

## 8. Полировка v3: Side 113%, бесшовный карман, E01, единая C²-капля и чистый AgentDeck UI

- [x] 8.1 Обновить `GooseLiquidGeometry.kt`: профиль `cos^2.2` под `Side Idle 113%` (`62dp × 82dp`), непрерывный arc-length морф `buildSeamlessSideMorph` с вогнутыми филлетами `34–38dp`, единую вогнутую $C^2$-каплю `buildUnifiedObsidianDrop` + синхронную среднюю линию шеи `sampleDropMidlineNeck` (обратное сэмплирование от головы без мерцания), и локальные бугры `E01` (`buildLocalLiquidAnchorPerimeter` с истинной $C^1$ параметризацией углов и 3-проходным Гауссовым сглаживанием).
- [x] 8.2 Обновить `GooseMotionController.kt` и `GooseAssistantStage.kt`: монотонно интегрированную фазу `wavePhase`, асимметричный low-pass `pullEnergy`, плавный поворот головы `worldRotRad` по направлению тяги с гистерезисом `facing`, плавный `liftRamp` над пальцем (`34dp * min(1, moved / 48dp)`), зону захвата `72dp` под `Side Idle 113%`, бейдж `● Гусь Пётр` слева от ленты с чистым зазором над короной (включая `IME`) и переход в полный `AgentDeck` по тапу.
- [x] 8.3 Обновить `GooseFacePainter.kt`: удалить `drawOval` головы и `buildLedCasingContour`, рисовать полёт единой каплей + синхронной осью `M(u)` с поддержкой `worldRotRad`, добавить живую эмоциональную хореографию белой шеи внутри Digital Assistant и жёсткий кап вылета клюва (`≤ 2.3 × cell`) для `94dp` safe-zone и 100% containment в `Side Idle 113%`.
- [x] 8.4 Расширить `AssistantOverlayState.kt`, `AssistantController.kt` и `AssistantAgentBridge.kt` проекцией живого `runtime.agentHub.activeTab` (`planSteps`, активный шаг с локализованным глаголом, `queuedPrompts`, `turnDurationMs`, `openUiSource`, микро-статус и `onOpenFullDeck`).
- [x] 8.5 Пересобрать `BlackSpaceContent.kt` на родном адаптированном `AgentDeck` UI (переиспользуя `NothingSurfaceColors`, `DeckBubbleShape`, `AgentTypingMatrix`, `DeckWorkflowStepperCard`, `PromptQueueStrip`, `DeckOpenUiBubble` без изменения поведения домашнего экрана): чистая лента без верхней шапки, `FlowRow`-кнопки подтверждения, `PromptBar` со скрепкой и полосой громкости + отдельный скругляющийся `ComposerOrb`, минималистичный `Side Pocket` (макс 2 строки + кнопки).
- [x] 8.6 Добавить недостающие строки в `res/values*/strings_assistant.xml` во всех 15 локалях (немецкий в lowercase + `du`) и расширить JVM unit-тесты на инварианты v3 (containment `Side 113%`, отсутствие острых углов и скачков в `buildSeamlessSideMorph`, совпадение `M(u)`, локальность и гладкость `E01`, монотонность `wavePhase`, кап `Rage`, мост `AgentTab`).
- [x] 8.7 Прогнать полный Gradle CI (JDK 17: `:owl:test`, `:app:testFossDebugUnitTest`, `CommentPolicyTest`, `HardcodedTextTest`, `checkPlayDebugPermissions`, `:app:assembleFossDebug`, `:app:lintFossDebug`, `:app:lintPlayDebug`) и проверить скриншотами на эмуляторе Android 35 все режимы v3 (`Bottom`, `IME`, `Side Idle 113%`, `Side Sleep zZ`, `Side Pocket`), затем остановить эмулятор.
- [x] 8.8 Установить свежий APK на Pixel 10 Pro через `adb install -r` (без `uninstall`), сверить read-after-write SHA256 и отметить завершённые задачи в `tasks.md`.

## Workflow follow-up

- После ревью и реализации синхронизировать дельта-спеки в `openspec/specs/` и заархивировать change `goose-digital-assistant` через `./scripts/openspec`.
