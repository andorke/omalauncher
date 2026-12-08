# Proposal

## Why

Сейчас агенты в ленте `AgentDeck` отвечают только Markdown-текстом, картинками и файлами: любые уточнения параметров, проверки состояния устройства, разбор цифр или подтверждение корзины превращаются в длинные текстовые списки и 3–5 лишних сообщений туда-обратно. Встраивание нативного **OpenUI (`openui-lang`, Jetpack Compose)** позволяет любому подключённому агенту (`claude`, `codex`, `agy`, `opencode`, `hermes`) стримить компактный интерактивный интерфейс прямо внутри пузыря ответа в ленте — без лишней обвязки, без WebView и без перерисовки всей карточки на каждое нажатие.

## What Changes

- Подключить нативный рантайм **OpenUI для Jetpack Compose** (`com.openui:openui-compose:1.3.0`, `com.openui:openui-ksp:1.3.0`, плагин `com.openui` / KSP) в модуль `:app` с проверкой совместимости сборки обоих вариантов (`foss` и `play`).
- Добавить распознавание fenced-блоков ```` ```openui ```` (включая незакрытый стриминговый блок во время печати) в разборе контента ответа агента (`DeckMedia.kt` → `DeckRenderBlock.OpenUi`) и исключение сырого `openui-lang` из озвучки TTS (`speakableText`).
- Реализовать чистую нативную библиотеку из ~12 минималистичных Compose-компонентов (`DeckOpenUi.kt`) в визуальной грамматике существующего `DeckAssistantBubble` — без декоративных шапок, тулбаров и лишних бейджей на карточке.
- Спроектировать гранулярное обновление состояния на базе `StateStore` / `OpenUIBinding<T>` / `ReadSet` из `openui-compose` и хранения состояния блока в `AgentChatProjection` по ключу `(messageId, blockIndex)`, чтобы клик по контролу, перетаскивание слайдера, выбор столбца графика или асинхронный `@Run` обновляли только затронутые листовые узлы без пересоздания карточки и без сброса при прокрутке ленты.
- Реализовать шину действий OpenUI в ленте: локальный `$state` за 0 токенов, `@ToAssistant` (отправка ответа/данных в активный `AgentTab`), `@OpenUrl` (только `http`/`https`), безопасное кастомное действие `@RunPhone` поверх разрешённого подмножества команд `PhoneBridge` с соблюдением `ApprovalMode`, и автосвёртку завершённой карточки в компактный 1-строчный чип-итог (`@Collapse`) с возможностью развернуть обратно.
- Добавить компактную инструкцию по каталогу компонентов в системный промпт агентов (`composeVoicePrompt` в `AgentLink.kt`) и пункт просмотра/копирования исходного `openui-lang` в существующее меню долгого нажатия на пузырь.
- **Границы изменения (не входит в v1):** без WebView-бандлов, без отдельного `Focus Sheet`, без `Quick Card` над `PromptBar`, без закрепления OpenUI на сетку рабочего стола / конвертации в `*.owl`, без изменений языка `OWL` (`Compiler.LEVEL`) и без новых Android-разрешений.

## Capabilities

### New Capabilities

- `agent-deck-openui`: нативный стриминговый рендер блоков `openui-lang` в Jetpack Compose прямо внутри ленты `AgentDeck`, минималистичный каталог компонентов без лишней обвязки, гранулярная рекомпозиция только изменённых узлов, сохранение состояния при прокрутке, безопасные действия (`@ToAssistant`, `@OpenUrl`, `@RunPhone`, `@Collapse`) и контракт системного промпта для агентов.

### Modified Capabilities

- `agent-deck-feed`: расширение модели блоков ответа агента поддержкой встроенных интерактивных блоков `openui` внутри хода с сохранением ритма ленты, исключением сырого `openui-lang` из озвучки и доступом к исходнику через меню долгого нажатия.

## Impact

- **Сборка и зависимости:** `gradle/libs.versions.toml`, `app/build.gradle.kts`, при необходимости `app/compose-stability.conf` (`com.openui:openui-compose:1.3.0`, `com.openui:openui-ksp:1.3.0`, `com.openui` Gradle plugin / KSP). Оба варианта `foss` и `play` собираются одинаково; `app/play-permissions.txt` не меняется.
- **Код приложения:** `app/src/main/kotlin/dev/omalauncher/ui/home/DeckMedia.kt`, `AgentDeckView.kt`, новый пакет/файлы `ui/home/openui/` (`DeckOpenUiLibrary.kt`, `DeckOpenUiComponents.kt`, `DeckOpenUiRenderer.kt`, `DeckOpenUiActions.kt`), `voice/AgentChatBridge.kt`, `voice/AgentHub.kt`, `voice/AgentLink.kt`, при необходимости тонкий фасад вызовов в `linux/PhoneBridge.kt`.
- **Ресурсы UI:** новые строки меню/ошибок/подписей в `res/values/strings_agent_deck.xml` и во всех 14 локалях `values-*`.
- **Существующие установки и OWL:** сохранённые транскрипты полностью обратно совместимы (блок `openui` хранится в обычном тексте ответа); модуль `:owl`, `Compiler.LEVEL` и `app/src/main/assets/widgets/` не затрагиваются.
- **Тесты:** новые unit- и Compose-тесты на парсинг ```` ```openui ````, исключение из TTS, гранулярную рекомпозицию через `LocalOpenUIRenderObserver`, сохранение состояния, маршрутизацию действий и `ApprovalMode`, а также стандартные проверки `HardcodedTextTest`, `CommentPolicyTest`, `lintFossDebug`, `lintPlayDebug`.
