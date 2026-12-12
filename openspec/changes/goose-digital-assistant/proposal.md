# Proposal

## Why

Сейчас голосовой ассистент Omalauncher ([VoiceActivity](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/VoiceActivity.kt)) и агентская лента `AgentDeck` работают только внутри самого лаунчера или отдельной полноэкранной Activity: пользователь не может вызвать Гуся Петра поверх любого стороннего приложения, не прерывая его работу, и не может оставить ассистента жить на краю экрана при сворачивании и переключении приложений. При этом `omalauncher` уже имеет единый хаб агентов (`AgentHub`), `VoiceSession`, локальный STT/TTS (`Speech`/`Parakeet`, `Speaker`), фоновые задачи (`TaskCoordinator`) и `DeviceControlHost`, а Android-механика `VoiceInteractionSession` (проверенная на боевых кейсах в `gigadude-sdk`) позволяет запускать единого персистентного Digital Assistant одинаково в `play` и `foss` сборках без разрешения `SYSTEM_ALERT_WINDOW`.

## What Changes

- Добавить в `omalauncher` системную роль цифрового ассистента ОС на базе `VoiceInteractionService` + `VoiceInteractionSessionService` + `RecognitionService` (единый код и манифест для `play` и `foss`, без добавления ограниченных разрешений в `app/play-permissions.txt` и без fallback на `PhoneControlService`).
- Реализовать единого ассистента «Гусь Пётр», который живёт на одном из трёх краёв экрана (`bottom`, `left`, `right`) в одном полноэкранном прозрачном окне `VoiceInteractionSession` с точным `TOUCHABLE_INSETS_REGION` (96–97% экрана пробрасывают касания в приложения под окном) и переживает Home, Recents и сворачивание приложений через перехват `onCloseSystemDialogs()`.
- Сохранять текущий край жизни Петра при повторном системном вызове ассистента (`bottom` — просыпается снизу, `left`/`right` — просыпается и выдувает карман на своём боковом краю) и проигрывать мягкие локальные жидкие бугры `E01` (~38% периметра вокруг якоря Петра с интегрированной фазой, без раскачивания остального экрана) + хаптику при активации и перетаскивании.
- Реализовать 2nd-order пружинную физику, чистый `#000000` без кромки и абсолютно без-угловую C²/C¹ геометрию с повторением реальных аппаратных скруглённых углов экрана (`ScreenCornerRadii`): `Side Idle 113%` (`depth 62dp`, `halfSpan 82dp`, `reach 30.5dp`, `cell 2.94dp`, подушка `cos^2.2`, 100% 2D-анимации внутри `#000`), непрерывный бесшовный морф `Side Idle ↔ Side Pocket` с глубокими вогнутыми филлетами `34–38dp`, единую вогнутую $C^2$-каплю в полёте без отдельного овала головы со 100% синхронной белой LED-шеей по оси `M(u)` и плавным поворотом рожи (`worldRotRad`) по направлению тяги, а также живую эмоциональную шею Петра внутри Digital Assistant.
- Убрать верхнюю плавающую капсулу `× Dismiss` и крестик `×` из нижней панели: закрытие выполняется тапом в пустое пространство выше нижней волны (`FLAG_WATCH_OUTSIDE_TOUCH`, заблокировано в `Approval` и на боковых краях Always-On) либо свайпом Петра за любой край экрана (`Bottom`/`Left`/`Right`) с `0.18s` кубическим втягиванием.
- Подключить к чёрному `#000` пространству родной адаптированный `AgentDeck` UI (без кодерского шума и без лишней верхней шапки): подпись `● Гусь Пётр` + микро-статус живёт слева прямо рядом с гусём (тап открывает полный `AgentDeck`), а справа листается чистый чат из реального `AgentHub.activeTab` + `VoiceSession` (пузыри `DeckBubbleShape 16/5dp`, `AgentTypingMatrix`, `DeckWorkflowStepperCard`, `ToolStepCard`, `DeckOpenUiBubble`, `PromptQueueStrip`, `FlowRow`-кнопки подтверждения, `PromptBar` со скрепкой/полосой громкости и отдельный `ComposerOrb`), локальный STT/TTS с реальным RMS-липсинком, контекст экрана, задачи `TaskCoordinator` и координация с `DeviceControlHost` (`foss`).
- Добавить версионированное хранилище настроек `files/digital-assistant.json` (`Versioned` v1), экран настроек Digital Assistant (статус роли ОС, Always-On, контекст экрана, хаптика) и переводы UI-строк во всех 15 локалях проекта.

### Границы изменения (Out of Scope)

- Не добавлять разрешение `SYSTEM_ALERT_WINDOW` и не изменять `app/play-permissions.txt`.
- Не реализовывать `foss`-fallback поверх `PhoneControlService` (`TYPE_ACCESSIBILITY_OVERLAY`) в рамках этого change.
- Не менять язык виджетов OWL, `Compiler.LEVEL`, существующие `AgentDeck` / `VoiceActivity` экраны (они продолжают работать независимо).
- Не трансформировать Surface ни сторонних Activity, ни `Home` (вместо маятника домашнего экрана везде используются жидкие чёрные волны по реальным скруглённым углам экрана).

## Capabilities

### New Capabilities

- `digital-assistant-vis`: системная поверхность `VoiceInteractionSession`, Compose-хост без Activity, проброс касаний через `TOUCHABLE_INSETS_REGION`, управление фокусом и IME, выживание при Home/Recents/скрытии приложений, очистка переиспользуемой сессии, статус роли ОС и версионированные настройки.
- `digital-assistant-motion`: пружинная физика 2-го порядка, непрерывный периметр, без-угловая C²/C¹ геометрия волны/кармана/S-шеи, минималистичные жесты перевода `bottom ↔ left/right` и обхода IME, жидкое подёргивание всех четырёх краёв экрана при активации, хаптика и парковка часов анимации в покое.
- `digital-assistant-agent-bridge`: интеграция `VoiceSession`, `AgentHub`, `Speech`/`Speaker`, захвата экрана (`AssistState`/скриншот), синхронизированного текстового ввода, всех форматов ответа строго внутри `#000`, доставки задач `TaskCoordinator` и координации с `DeviceControlHost`.

### Modified Capabilities

<!-- Существующие спеки в openspec/specs/ не меняют своих требований. -->

## Impact

- **Новые модули Kotlin (`app/src/main/kotlin/dev/omalauncher/digitalassistant/`):** пакеты `vis/`, `physics/`, `state/`, `bridge/`, `ui/`.
- **Изменяемые точки интеграции:** [AndroidManifest.xml](file:///Users/19089726/pet_projects/omalauncher/app/src/main/AndroidManifest.xml) (+ `res/xml/voice_interaction_service.xml`), [Runtime.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/Runtime.kt), `ui/settings/` (`SettingsScreen.kt`, `SettingsPages.kt`, новый `DigitalAssistantSettingsScreen.kt`), `app/src/foss/.../DeviceOverlayHost.kt` (уступка активной VIS-сессии без изменения `play`), `docs/ARCHITECTURE.md`.
- **Ресурсы и локализация:** `app/src/main/res/values*/strings_assistant.xml` во всех 15 локалях (`values`, `ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`).
- **Хранение данных:** новый файл `files/digital-assistant.json` в формате `Versioned` v1 (существующие установки обновляются с выключенным Always-On до явного включения пользователем; откат/даунгрейд безопасен).
- **Тесты:** JVM unit-тесты в `app/src/test/kotlin/dev/omalauncher/digitalassistant/` (физика, C²-непрерывность, гистерезис, классификация жестов, тач-регион, флаги фокуса, IME-таймаут, `onCloseSystemDialogs`, `Versioned`-миграция, мост агента), плюс обязательные проверки `HardcodedTextTest`, `CommentPolicyTest`, `checkPlayDebugPermissions`, `:app:lintFossDebug`, `:app:lintPlayDebug`.
