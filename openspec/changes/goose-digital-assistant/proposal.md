# Proposal

## Why

Сейчас голосовой ассистент Omalauncher ([VoiceActivity](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/VoiceActivity.kt)) и агентская лента `AgentDeck` работают только внутри самого лаунчера или отдельной полноэкранной Activity: пользователь не может вызвать Гуся Петра поверх любого стороннего приложения, не прерывая его работу, и не может оставить ассистента жить на краю экрана при сворачивании и переключении приложений. При этом `omalauncher` уже имеет единый хаб агентов (`AgentHub`), `VoiceSession`, локальный STT/TTS (`Speech`/`Parakeet`, `Speaker`), фоновые задачи (`TaskCoordinator`) и `DeviceControlHost`, а Android-механика `VoiceInteractionSession` (проверенная на боевых кейсах в `gigadude-sdk`) позволяет запускать единого персистентного Digital Assistant одинаково в `play` и `foss` сборках без разрешения `SYSTEM_ALERT_WINDOW`.

## What Changes

- Добавить в `omalauncher` системную роль цифрового ассистента ОС на базе `VoiceInteractionService` + `VoiceInteractionSessionService` + `RecognitionService` (единый код и манифест для `play` и `foss`, без добавления ограниченных разрешений в `app/play-permissions.txt` и без fallback на `PhoneControlService`).
- Реализовать единого ассистента «Гусь Пётр», который живёт на одном из трёх краёв экрана (`bottom`, `left`, `right`) в одном полноэкранном прозрачном окне `VoiceInteractionSession` с точным `TOUCHABLE_INSETS_REGION` (96–97% экрана пробрасывают касания в приложения под окном) и переживает Home, Recents и сворачивание приложений через перехват `onCloseSystemDialogs()`.
- Сохранять текущий край жизни Петра при повторном системном вызове ассистента (`bottom` — просыпается снизу, `left`/`right` — просыпается и выдувает карман на своём боковом краю) и проигрывать упругое жидкое чёрное `#000` подёргивание по всем четырём краям экрана (OLED perimeter activation ripple) + хаптику при каждой активации.
- Реализовать 2nd-order пружинную физику и без-угловую C²/C¹ геометрию (`bottom-idle` по центру, съезд влево для речи/результата строго внутри `#000`, индикация строго под гусём, единый без-угловой боковой карман, живая S-шея с боковой растяжкой до 40% перед переходом на верх/низ), минималистичные жесты без визуальных подсказок поверх экрана (сильный пулл вверх / флик вбок со дна → край Always-On; спуск вниз с края → жизнь снизу; автоуход при открытии IME чужих приложений; `stealth` 7dp для полноэкранного видео).
- Подключить к чёрному `#000` пространству все возможности агента через `AssistantAgentBridge`: `VoiceSession` + `AgentHub` (стриминг, караоке-субтитры, визор/сканер под гусём, `Approval`, вопросы, короткий diff/код, компактный OpenUI, тихий текстовый ввод), локальный STT/TTS с реальным RMS-липсинком, контекст экрана (`onHandleAssist` + `onHandleScreenshot` + re-capture), доставку готовых задач `TaskCoordinator` в боковой карман и координацию с `DeviceControlHost` (`foss`), чтобы при управлении устройством не появлялся второй конкурирующий шар.
- Добавить версионированное хранилище настроек `files/digital-assistant.json` (`Versioned` v1), экран настроек Digital Assistant (статус роли ОС, Always-On, контекст экрана, хаптика) и переводы UI-строк во всех 15 локалях проекта.

### Границы изменения (Out of Scope)

- Не добавлять разрешение `SYSTEM_ALERT_WINDOW` и не изменять `app/play-permissions.txt`.
- Не реализовывать `foss`-fallback поверх `PhoneControlService` (`TYPE_ACCESSIBILITY_OVERLAY`) в рамках этого change.
- Не менять язык виджетов OWL, `Compiler.LEVEL`, существующие `AgentDeck` / `VoiceActivity` экраны (они продолжают работать независимо).
- Не трансформировать Surface сторонних Activity (маятник экрана `±6°` на камере работает только внутри домашнего экрана Omalauncher; поверх чужих приложений используется жидкое подёргивание чёрной рамки по периметру).

## Capabilities

### New Capabilities

- `digital-assistant-vis`: системная поверхность `VoiceInteractionSession`, Compose-хост без Activity, проброс касаний через `TOUCHABLE_INSETS_REGION`, управление фокусом и IME, выживание при Home/Recents/скрытии приложений, очистка переиспользуемой сессии, статус роли ОС и версионированные настройки.
- `digital-assistant-motion`: пружинная физика 2-го порядка, непрерывный периметр, без-угловая C²/C¹ геометрия волны/кармана/S-шеи, минималистичные жесты перевода `bottom ↔ left/right` и обхода IME, жидкое подёргивание всех четырёх краёв экрана при активации, хаптика и парковка часов анимации в покое.
- `digital-assistant-agent-bridge`: интеграция `VoiceSession`, `AgentHub`, `Speech`/`Speaker`, захвата экрана (`AssistState`/скриншот), синхронизированного текстового ввода, всех форматов ответа строго внутри `#000`, доставки задач `TaskCoordinator` и координации с `DeviceControlHost`.

### Modified Capabilities

<!-- Существующие спеки в openspec/specs/ не меняют своих требований. -->

## Impact

- **Новые модули Kotlin (`app/src/main/kotlin/dev/omalauncher/digitalassistant/`):** пакеты `vis/`, `physics/`, `state/`, `bridge/`, `ui/`.
- **Изменяемые точки интеграции:** [AndroidManifest.xml](file:///Users/19089726/pet_projects/omalauncher/app/src/main/AndroidManifest.xml) (+ `res/xml/voice_interaction_service.xml`), [Runtime.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/Runtime.kt), `ui/settings/` (`SettingsScreen.kt`, `SettingsPages.kt`, новый `DigitalAssistantSettingsScreen.kt`), [Home.kt](file:///Users/19089726/pet_projects/omalauncher/app/src/main/kotlin/dev/omalauncher/ui/home/Home.kt) (опциональный маятник `±6°`), `app/src/foss/.../DeviceOverlayHost.kt` (уступка активной VIS-сессии без изменения `play`), `docs/ARCHITECTURE.md`.
- **Ресурсы и локализация:** `app/src/main/res/values*/strings_assistant.xml` во всех 15 локалях (`values`, `ar`, `de`, `es`, `fa`, `fr`, `in`, `it`, `ja`, `pt`, `ru`, `tr`, `uk`, `vi`, `zh`).
- **Хранение данных:** новый файл `files/digital-assistant.json` в формате `Versioned` v1 (существующие установки обновляются с выключенным Always-On до явного включения пользователем; откат/даунгрейд безопасен).
- **Тесты:** JVM unit-тесты в `app/src/test/kotlin/dev/omalauncher/digitalassistant/` (физика, C²-непрерывность, гистерезис, классификация жестов, тач-регион, флаги фокуса, IME-таймаут, `onCloseSystemDialogs`, `Versioned`-миграция, мост агента), плюс обязательные проверки `HardcodedTextTest`, `CommentPolicyTest`, `checkPlayDebugPermissions`, `:app:lintFossDebug`, `:app:lintPlayDebug`.
