# Design

## Context

См. [proposal.md](proposal.md) для мотивации и границ изменения, а также [digital-assistant-vis](specs/digital-assistant-vis/spec.md), [digital-assistant-motion](specs/digital-assistant-motion/spec.md) и [digital-assistant-agent-bridge](specs/digital-assistant-agent-bridge/spec.md) для контрактов поведения.

В кодовой базе `omalauncher` (`minSdk = 29`, `targetSdk = 37`, Jetpack Compose) уже реализованы:
- единый процессный координатор [Runtime.kt](../../../app/src/main/kotlin/dev/omalauncher/Runtime.kt), владеющий `agentHub`, `voiceSession`, `speaker`, `assistantTasks` и `deviceControl`;
- агентский хаб [AgentHub.kt](../../../app/src/main/kotlin/dev/omalauncher/voice/AgentHub.kt) (`Phase`, `Approval`, `sendPrompt`, `sendAnswer`, `sendQuestionAnswer`, `sendCancel`, `sendSteer`) и голосовая сессия [VoiceSession.kt](../../../app/src/main/kotlin/dev/omalauncher/voice/VoiceSession.kt);
- распознавание речи [Speech.kt](../../../app/src/main/kotlin/dev/omalauncher/voice/Speech.kt) (`Parakeet` on-device + Silero VAD + системный fallback) и синтез речи [Speaker.kt](../../../app/src/main/kotlin/dev/omalauncher/voice/Speaker.kt);
- проактивные задачи [TaskCoordinator.kt](../../../app/src/main/kotlin/dev/omalauncher/assistant/TaskCoordinator.kt) и OpenUI-рендер в `ui/home/openui/`;
- `foss`-оверлей [DeviceOverlayHost.kt](../../../app/src/foss/kotlin/dev/omalauncher/system/devicecontrol/overlay/DeviceOverlayHost.kt) (в `play` заменён no-op реализацией);
- строгая проверка разрешений Play ([play-permissions.txt](../../../app/play-permissions.txt)), `HardcodedTextTest` (15 локалей), `CommentPolicyTest` и `upgrade/Versioned.kt`.

Ограничения среды:
- `SYSTEM_ALERT_WINDOW` запрещён, `play-permissions.txt` менять нельзя.
- Обе сборки (`play` и `foss`) используют один и тот же системный механизм без `PhoneControlService`-fallback.
- На Android `VoiceInteractionSession` не может геометрически вращать Surface сторонних Activity.

## Goals / Non-Goals

**Goals:**
- Единое полноэкранное окно `VoiceInteractionSession` для всех трёх жилых краёв (`bottom`, `left`, `right`), без пересоздания окна при перетекании.
- Детерминированный проброс касаний (`TOUCHABLE_INSETS_REGION`), корректный цикл фокуса/IME и выживание при Home/Recents на базе боевых решений `gigadude-sdk`.
- 60–120fps C²/C¹ геометрия без острых углов, минималистичные жесты без экранного шума, упругая чёрная волна-подёргивание по всем 4 краям экрана при активации и парковка фрейм-цикла в покое.
- Полноценное подключение всех возможностей агента (`VoiceSession`/`AgentHub`/`Speech`/`Speaker`/`TaskCoordinator`/`DeviceControlHost`) строго внутри `#000`.
- Высокое покрытие чистой JVM unit-тестами (`physics/`, `state/`, `vis/`-логика, `bridge/`).

**Non-Goals:**
- Fallback на `TYPE_ACCESSIBILITY_OVERLAY` в `PhoneControlService`.
- Вращение чужих сторонних Activity при активации.
- Изменения в OWL (`owl/`), `Compiler.LEVEL`, `assets/widgets/docs/`, `VoiceActivity` или `AgentDeck`.

## Decisions

### 1. Системная поверхность: `VoiceInteractionService` + `VoiceInteractionSessionService` + `RecognitionService`
- **Выбор:** объявляем в `app/src/main/AndroidManifest.xml` тройку сервисов (`OmalauncherVoiceInteractionService`, `OmalauncherVoiceInteractionSessionService`, `OmalauncherRecognitionService`) + `res/xml/voice_interaction_service.xml` (`supportsAssist="true"`, `supportsLaunchVoiceAssistFromKeyguard="true"`).
- **Почему:** окно сессии доверенное, не требует `SYSTEM_ALERT_WINDOW`, не ставит нижележащее приложение на паузу, работает поверх экрана блокировки и даёт нативные `onHandleAssist`/`onHandleScreenshot`. Права `BIND_VOICE_INTERACTION` и `BIND_RECOGNITION_SERVICE` — это права защиты `<service>`, а не `<uses-permission>`, поэтому `checkPlayDebugPermissions` остаётся зелёным. `RecognitionService` обязателен: без него Android не считает роль ассистента валидной.
- **Альтернативы:** прозрачная `Activity` (отвергнута — ставит приложение на паузу и рвёт Always-On); `SYSTEM_ALERT_WINDOW` (отвергнута — запрещена политикой и гасится системой на lockscreen); `TYPE_ACCESSIBILITY_OVERLAY` (отвергнута — не работает в `play`, не нужна как основная поверхность).

### 2. Compose-хост в окне без Activity (`VisComposeHost`)
- **Выбор:** выделенный класс `VisComposeHost` реализует `LifecycleOwner`, `ViewModelStoreOwner`, `SavedStateRegistryOwner` и `OnBackPressedDispatcherOwner`, вешает 4 `ViewTree*Owner` на корневой `ComposeView`, вызывает `savedStateRegistryController.performRestore(null)` строго до `ON_CREATE`, переводит lifecycle в `ON_START` при показе и в `ON_STOP` в `onHide()` (без открепления `ComposeView`).
- **Почему:** проверено в `gigadude-sdk` (`VisWindowComposeHost.kt`): без `ON_START` спит frame clock рекомпозера, без `ON_STOP` при скрытии бесконечные анимации продолжают греть CPU в невидимом окне, а платформа переиспользует один root view на инстанс сессии. `onBackPressed()` сессии делегирует сначала в `host.onBackPressedDispatcher`.

### 3. Проброс касаний, фокус, `backEdges` и удержание IME (`VisTouchRegion`, `VisKeyboardConnection`)
- **Выбор:**
  - `onComputeInsets`: `contentInsets.setEmpty()`, `touchableInsets = TOUCHABLE_INSETS_REGION`, `touchableRegion` строится из того же `Path`, что рисует Пётр (+ touch-slop `14dp`).
  - Флаги окна (`VisTouchPolicy.sessionWindowFlags(hasRegion, focusable, watchOutsideTouch)`):
    - Side Always-On без текстового ввода → `FLAG_NOT_FOCUSABLE` (`watchOutsideTouch = false`, тапы в приложениях не закрывают Петра).
    - Bottom без текстового ввода → `FLAG_NOT_FOCUSABLE or FLAG_WATCH_OUTSIDE_TOUCH` (`watchOutsideTouch = true`): тап выше чёрной волны закрывает сессию анимацией `0.18s` (кроме `Approval`, где тап мимо заблокирован).
    - Активный текстовый ввод → `FLAG_WATCH_OUTSIDE_TOUCH` (окно в фокусе), в `touchableRegion` через `Region.Op.UNION` подмешиваются полосы системного Back (`backEdges`), а `decorView` слушает `MotionEvent.ACTION_OUTSIDE` для мягкого закрытия клавиатуры.
  - После каждого обновления флагов/региона вызываем `host.requestLayout()`. Во время активного драга (пока `pointerId` удерживается) `touchableRegion` временно расширяется, чтобы не вызывать `requestLayout()` на каждый кадр 120fps.
  - На боковом краю применяем `View.setSystemGestureExclusionRects` высотой `≤ 120dp` вокруг центра волны.
  - `VisKeyboardConnection`: при закрытии ввода удерживаем связь с IME и `focusable` до `ime.getBottom(density) == 0 && imeAnimationTarget.getBottom(density) == 0` с потолком `HIDE_TIMEOUT_MILLIS = 600ms` и сбросом в `onDispose`. Оконная анимация VIS отключается (`windowAnimations = 0`).
- **Почему:** исключает зависание клавиатуры, дёргание вёрстки, конфликт с системным Back и лишние layout-проходы в `WindowManagerService` (`gigadude-sdk` коммиты `5bca0ca5`, `54cfa4a2`).

### 4. Выживание при Home/Recents и чистая переиспользуемая сессия
- **Выбор:** в `onCloseSystemDialogs()`:
  1) игнорируем при `!windowShown || closing`;
  2) игнорируем в течение `SELF_CLOSE_GUARD_MS = 350ms` после `shownAtUptimeMs` (защита от `sendCloseSystemWindows("assist")` в момент активации);
  3) при активном Always-On **не вызываем `super.onCloseSystemDialogs()`** — сворачиваем только открытый текстовый ввод/клавиатуру, сохраняя окно, тред и текущий край жизни Петра.
- При фактическом `onHide()`, `onDestroy()` или `ACTION_SCREEN_OFF`: `closing = true`, немедленная остановка `Speech`/`Speaker`, очистка `ScreenContextCapture`, парковка `VisComposeHost` в `ON_STOP`.
- **Почему:** ОС переиспользует один экземпляр `VoiceInteractionSession`; без этого контекст прошлого экрана и захват микрофона утекают между активациями.

### 5. Единая геометрия `physics/`, минималистичные жесты и OLED Perimeter Activation Ripple
- **Выбор:** весь расчёт формы выносится в чистый Kotlin-пакет `physics/`:
  - `Spring2D`: пружины 2-го порядка (`stiff`, `damp`, `isSettled`), причём покадровый `withFrameNanos` работает **только пока хотя бы одна пружина/волна/голос активна**, а в покое паркуется (редкое дыхание/моргание по отложенному тику).
  - `PerimeterTrack`: параметризация периметра `[0..2*(W+H))` со сглаживанием углов (`cr = 34dp`), `resolveAnchorWall` с боковой растяжкой до `40%` ширины до переката на верх/низ; при драге снизу корень читает актуальную позицию пальца (`tx, ty`) и мгновенно перещёлкивается на ближайший край при `ty <= H - 145dp`, `dy <= -115dp`, быстром рывке вверх (`dy <= -52dp`, `vy <= -320dp/s`) или боковом флике (`|dx| >= 36dp`, `|vx| >= 180dp/s`). При драге с края вниз (`ty > 0.75*H` или быстрый свайп вниз) — мгновенно перещёлкивается на нижнюю кромку. Детенты фиксируются на `pointerdown`.
  - `GooseLiquidGeometry` (v3):
    - `Side Idle 113%` (`depth = 62dp`, `halfSpan = 82dp`, `reach = 30.5dp`, `cell = 2.94dp`) — подушка `cos^2.2` с нулевым углом входа на концах, целиком вмещающая корону, клюв, `zZ` и белую шею (`≥ 6dp` запас);
    - `buildSeamlessSideMorph` — равномерное arc-length смешивание (`N = 84`) подушки `cos^2.2` и `Side Pocket` (`276dp × 108dp`) с глубокими вогнутыми филлетами `34–38dp` (`fk = 0.62`, вертикальный `0°` стык со стеной, ноль пороговых скачков);
    - `buildUnifiedObsidianDrop` + `sampleDropMidlineNeck` — единая вогнутая $C^2$-капля в полёте без отдельного `drawOval` головы; ось белой LED-шеи вычисляется строго как `M(u) = (LeftBank(u) + RightBank(u)) / 2` и сэмплируется от головы к стене с фиксированным шагом `0.96 * cell` и плавным `rowSpread` (без мерцания точек);
    - `buildLocalLiquidAnchorPerimeter` (`E01`) — истинная $C^1$ дуговая параметризация по аппаратным `ScreenCornerRadii`, локальная Гауссова огибающая `exp(-(du / 0.20)^2)` (~38% периметра вокруг `sRoot / P`), 3-проходное круговое Гауссово сглаживание, монотонно интегрированная фаза `wavePhase += dt * speedMul` и асимметричный low-pass `pullEnergy` (`0dp` в спокойном `Side Sleep`).
  - **2D LED Пётр (`GooseFacePainter` / `GooseEmotion`):** точная палитра `GooseKingMatrix` с батчингом `drawPoints(PointMode.Points)`, плавный поворот рожи `worldRotRad` по вектору тяги с затуханием около вертикали, плавный `liftRamp` над пальцем (`34dp * min(1, moved / 48dp)`), эмоциональная хореография белой шеи внутри Digital Assistant и жёсткий кап вылета клюва (`≤ 2.3 * cell`) для защиты `94dp` safe-zone.
  - **Закрытие без экранного шума:** верхняя плавающая капсула `× Dismiss` и кнопка `×` в нижней панели удаляются; закрытие происходит тапом мимо снизу или выталкиванием Петра за любой край экрана (`Bottom`/`Left`/`Right`) с `0.18s` кубическим втягиванием.
  - **Чистый адаптированный `AgentDeck` UI и бейдж «Гусь Пётр» у гуся:** `AssistantAgentBridge` прокидывает живое состояние `runtime.agentHub.activeTab` (план `PlanStep`, шаги, длительность хода, очередь `QueuedPrompt`, `OpenUI`-блок) вместе с `VoiceSession`. Подпись `● Гусь Пётр` + микро-статус живёт в левой зоне над Петром (тап сворачивает VIS и открывает `MainActivity` на этом же диалоге `AgentDeck`), а справа в чистой `clipToBounds`-ленте без верхней шапки переиспользуются токены и блоки `AgentDeckView.kt` (`NothingSurfaceColors`, `DeckBubbleShape 16/5dp`, `AgentTypingMatrix`, `DeckWorkflowStepperCard`, `ToolStepCard`, `DeckOpenUiBubble`, `PromptQueueStrip`, `FlowRow`-действия) и прибитый `PromptBar` + скругляющийся `ComposerOrb`.

### 6. Мост к агенту (`AssistantAgentBridge`), фокус ввода и `DeviceControlHost`
- **Выбор:**
  - `AssistantController` создаётся лениво в `Runtime.kt` и держит `StateFlow<AssistantOverlayState>`, общий для VIS, `Home`, `Settings` и `DeviceControlHost`.
  - `AssistantAgentBridge` подписывается на `VoiceSession` и `AgentHub` (`Phase`, стриминг текста, `Approval`, вопросы, отмена), использует `Speech` (`Parakeet` + системный fallback) и `Speaker` (RMS-уровень речи в реальном времени драйвит раскрытие клюва и полоски под Петром).
  - При отказе в `RECORD_AUDIO` (включая постоянный запрет — два быстрых отказа `< 500ms`) открываем `#000` с доступным текстовым полем без зацикливания диалога прав (`FSDK-750`/`FSDK-823`).
  - Текстовое поле (`BasicTextField`) синхронизирует `focusRequester.requestFocus()` с `onTextLayout` (`FSDK-839`), а узел перехвата первого тапа поверх диктовки остаётся в цепочке модификаторов постоянно (`FSDK-650`). Все меню/действия/`Approval` рисуются внутри `#000`, без прозрачных `Popup` поверх VIS (избегаем бага просвечивания на Android 10, `FSDK-843`).
  - `ScreenContextCapture`: принимает `AssistState` и `Bitmap` с таймаутом `700ms` и `LaunchWatchdog` (`1500ms`), сбрасывающим контекст, если окно так и не открылось. При повторном обращении к уже живущему Always-On Петру поддерживается опциональный re-capture через `showSession(SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT)` с внутренней меткой, не сбрасывающей разговор.
  - `TaskCoordinator`: подписка на завершённые проактивные задачи — если Пётр на боку в `Idle`, выдувается боковой карман `side-speak` с итогом и тапом для раскрытия.
  - `DeviceControlHost` (`foss`): добавляем read-only признак `isDigitalAssistantOverlayActive: () -> Boolean` в контракт взаимодействия с `DeviceOverlayHost` — когда VIS активен, `DeviceOverlayHost` не поднимает второй плавающий шар, а пробрасывает состояние шагов/подтверждения/стопа в `AssistantController`.

### 7. Пакетная раскладка
```text
app/src/main/kotlin/dev/omalauncher/digitalassistant/
├── physics/
│   ├── Spring2D.kt
│   ├── PerimeterTrack.kt
│   ├── GooseLiquidGeometry.kt
│   ├── ActivationRipple.kt
│   └── GooseGestureClassifier.kt
├── state/
│   ├── AssistantOverlayState.kt
│   ├── AssistantPrefsStore.kt
│   └── AssistantController.kt
├── vis/
│   ├── OmalauncherVoiceInteractionService.kt
│   ├── OmalauncherVoiceInteractionSessionService.kt
│   ├── OmalauncherRecognitionService.kt
│   ├── OmalauncherVoiceInteractionSession.kt
│   ├── VisComposeHost.kt
│   ├── VisTouchRegion.kt
│   ├── VisKeyboardConnection.kt
│   ├── ScreenContextCapture.kt
│   └── AssistantRoleHelper.kt
├── bridge/
│   └── AssistantAgentBridge.kt
└── ui/
    ├── GooseAssistantStage.kt
    ├── GooseFacePainter.kt
    └── BlackSpaceContent.kt
```

## Risks / Trade-offs

- **[Батарея в Always-On idle]** Постоянный 120fps `Canvas` разряжает устройство → парковка `withFrameNanos` сразу после `springs.all { it.isSettled }` и `ON_STOP` в `VisComposeHost.onHide()`.
- **[Нагрузка `WindowManagerService` на драге]** Вызов `requestLayout()` на каждый кадр 120fps тормозит ввод → во время активного `pointerId` отдаём широкий `touchableRegion` один раз на `pointerdown`, а точный контур обновляем на `pointerup` и при смене стейта/кармана.
- **[Поведение re-capture контекста экрана на разных OEM]** Повторный `showSession(SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT)` при уже открытой сессии может вести себя по-разному на OEM-прошивках → изолируем за флагом с таймаутом и деградацией до диалога без нового скриншота (никогда не блокирует запрос).
- **[Конфликт бокового края с системным Back]** Лимит `setSystemGestureExclusionRects` в Android — `200dp` на край → ограничиваем высоту исключения `120dp` строго вокруг центра волны Петра.
- **[Платформенный отказ в роли ассистента ОС]** Пользователь не назначил Omalauncher ассистентом по умолчанию → честный статус и кнопка открытия системных настроек роли в `DigitalAssistantSettingsScreen`; никаких падений или скрытых запросов.
- **[Политики `omalauncher`]** `HardcodedTextTest` (15 локалей) и `CommentPolicyTest` → весь UI-текст сразу в `res/values*/strings_assistant.xml` (немецкий в lowercase + `du`), в коде только внешние платформенные комментарии, без повышения `comment-baseline.txt`.

## Migration Plan

- **Хранение настроек:** новый файл `files/digital-assistant.json`, сериализуемый через `upgrade/Versioned.kt` (`{"v": 1, "data": { ... }}`).
- **Существующие установки:** при отсутствии файла `AssistantPrefsStore` возвращает безопасные дефолты (`alwaysOn = true` после назначения роли, `lastDock = Bottom`, `dockYFraction = 0.42f`, `attachScreenContext = true`, `hapticsEnabled = true`, `activationRipple = true`); существующие файлы, `VoiceActivity`, `AgentDeck`, `files/assistant/` и Linux rootfs не модифицируются.
- **Даунгрейд / неизвестная будущая версия схемы:** при обнаружении `v > 1` `AssistantPrefsStore` переходит в read-only режим с дефолтами в памяти, не перезаписывая файл новой версии; старые версии APK файл просто игнорируют.
- **OWL / управляемые файлы:** язык виджетов OWL, `Compiler.LEVEL`, `ManagedFiles` и `Bootstrap` rootfs steps этим change не затрагиваются.
- **Откат:** удаление системной роли ассистента в настройках Android или выключение переключателя в `Settings › Digital Assistant` мгновенно завершает VIS-сессию без побочных эффектов для лаунчера и Linux.
