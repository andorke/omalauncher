# Design

## Context

См. `proposal.md` — раздел **Why**. Сейчас агенты внутри телефона видят только один встроенный MCP-сервер (`omalauncher-device` для UI-автоматизации), в то время как встроенные нативные функции телефона живут в `PhoneBridge` как shell CLI `omalauncher <cmd>`, а пользовательские MCP-серверы (почта, мессенджеры, заметки и др.) подключаются на уровне пользовательских конфигов агента. В системных промптах и скилле `android-device-control` правило «сначала API» прописано только для Telegram.

Ограничения проекта:
- Существующие установки на реальных устройствах должны обновиться без переустановки Linux и без потери пользовательских конфигов (`~/.claude.json`, `~/.codex/config.toml`, `~/.gemini/settings.json`, `~/AGENTS.md`).
- Два варианта сборки (`foss` и `play`): запрещённые Play разрешения остаются строго в `app/src/foss/AndroidManifest.xml`, а код проверяет `context.declares(...)`.
- Язык виджетов OWL (`Compiler.LEVEL`, `SINCE`, `assets/widgets/docs/`) не затрагивается.
- `CommentPolicyTest` не позволяет добавлять поясняющие комментарии в Kotlin/shell исходниках (кроме фактов про Android/proot/внешние библиотеки или директив инструментов).

## Goals / Non-Goals

**Goals:**
- Дать агентам встроенный нативный MCP-сервер `omalauncher-phone` поверх существующего `PhoneBridge` с компактным, чётко разделённым на read/write каталогом инструментов.
- Автоматически регистрировать `omalauncher-phone` для `claude`, `codex` и `agy` в `foss` и `play` сборках рядом с пользовательскими MCP-серверами (без их перекрытия).
- Согласовать все 6 точек принятия решения агентом (`VOICE_PROMPT`, `~/.config/omalauncher/AGENTS.md`, `device-control/SKILL.md`, `device-control/android-operator.md`, промпт отложенных задач в `Runtime.kt`, `DeviceMcpHandler` `initialize.instructions` и tool descriptions) вокруг единой 3-уровневой иерархии `Native MCP / API → CLI → device_control fallback`.
- Встроить мягкий, не ломающий обратную совместимость guardrail (`fallback_reason` + `use_native_tool_first`) в `omalauncher-device` MCP.

**Non-Goals:**
- Не разрабатывать встроенный почтовый клиент (IMAP/SMTP/Gmail OAuth) в Omalauncher — почта обслуживается пользовательскими MCP-серверами агента, приоритет которых мы гарантируем.
- Не ослаблять `TaskRunPolicy` для фоновых watch-наблюдений (там MCP остаются отключены).
- Не менять UI-строки Android (все новые тексты — промпты агентов, MCP-схемы и ошибки протокола, которые по правилам `AGENTS.md` остаются на английском, кроме русскоязычного `VOICE_PROMPT` и `AGENT_GUIDE`).

## Decisions

### 1. Транспорт `omalauncher-phone` MCP поверх существующего `PhoneBridge` inbox
- **Решение:** Сделать гостевой скрипт `app/src/main/assets/omalauncher-phone-mcp.sh` (устанавливается в `/usr/local/bin/omalauncher-phone-mcp`), работающий по тому же проверенному протоколу `inbox/<id>.req` → `.ack` → `.done`, что и `omalauncher-device-mcp.sh`, отправляя в `PhoneBridge` команду `phone-mcp <pid> <readonly> <json>`.
- **Обработчик на хосте:** Новый `PhoneMcpHandler` в `app/src/main/kotlin/dev/omalauncher/linux/PhoneMcpHandler.kt`, который парсит JSON-RPC 2.0 (`initialize`, `ping`, `tools/list`, `tools/call`) и делегирует выполнение в единый `suspend fun executeCommand(args: List<String>): Answer` внутри `PhoneBridge` — без дублирования логики календаря, SMS, контактов, уведомлений, файлов и т.д.
- **Альтернатива:** Запускать внутри proot Python/Node MCP-сервер, вызывающий `/usr/local/bin/omalauncher`. Отклонено: не все установки имеют python3/node в PATH на старте, лишний оверхед памяти и холодный старт на телефоне, сложнее тестировать в JVM unit-тестах. Вариант на bash + Kotlin `PhoneMcpHandler` стартует мгновенно, не зависит от рантаймов в proot и покрывается быстрыми JVM-тестами аналогично `DeviceMcpHandlerTest`.

### 2. Компактный каталог инструментов `omalauncher-phone` (18 тулов, чёткое деление read/write)
- **Решение:** Вместо 1-к-1 экспозиции всех 30 CLI-подкоманд и аргументов сгруппировать инструменты так, чтобы не перегружать контекст модели и дать строгую границу безопасности:
  - **Read-only (9):**
    1. `phone_calendar_list(days?: int)` → `calendar [days]`
    2. `phone_notifications_list(limit?: int)` → `notifications [limit]`
    3. `phone_sms_list(limit?: int)` → `sms read [limit]`
    4. `phone_calls_list(limit?: int)` → `calls [limit]`
    5. `phone_contacts_search(query?: string)` → `contacts [query]`
    6. `phone_clipboard_get()` → `clipboard get`
    7. `phone_device_status(section?: "all"|"system"|"battery"|"location"|"alarm"|"media"|"volume"|"modes"|"airpods")` → читает выбранную секцию (или компактный агрегат `system` + `battery` + `alarm` + `media` + `volume` + `modes` при `all`, без `location`/`airpods`, которые требуют долгих таймаутов, если не запрошены явно)
    8. `phone_apps_list()` → `apps`
    9. `phone_files_list(folder?: string)` → `folders` или `ls <folder>`
  - **Mutating (9):**
    10. `phone_calendar_add(title, start_sec, end_sec, location?)` → `calendar add ...`
    11. `phone_notifications_manage(action: "dismiss"|"clear", key?)` → `notifications dismiss|clear`
    12. `phone_sms_send(to, text)` → `sms send <to> <text>`
    13. `phone_call_dial(number)` → `calls dial <number>`
    14. `phone_clipboard_set(text)` → `clipboard set <text>`
    15. `phone_control(media?, volume_stream?, volume_level?, dnd?, torch?)` → ровно одно действие за вызов (`media` / `volume` / `modes`)
    16. `phone_open_url(url)` → `url <uri>`
    17. `phone_notify(title, text?)` → `notify <title> [text]`
    18. `phone_files_transfer(action: "get"|"put", src, dst)` → `get` / `put`
- **Безопасность:** При `readOnly == true` (переданном через `OMALAUNCHER_DEVICE_READONLY=1`) все 9 мутирующих тулов отклоняются с `read_only_sandbox`, а 9 read-only тулов работают. Команды `ui`, `shell`, `launch`, `proxy`, `tasks`, `devices`, `mascot`, `pick`, `share` не включаются в `omalauncher-phone` (остаются в `omalauncher` CLI / `omalauncher-device`), чтобы не смешивать роли и не открывать обход песочницы через `shell`.
- **Авто-апрув и классификация в `AgentLink` / `AgentHub`:**
  - В `Steps.label` (`AgentLink.kt`) read-only тулы `mcp__omalauncher-phone__phone_*_list|search|get|status` отображаются с `Act.Verb.Read` / `Act.Verb.Search`, благодаря чему в `ApprovalMode.Safe` они автоматически разрешаются (`SAFE_VERBS`), а мутирующие (`send`, `dial`, `add`, `manage`, `set`, `control`, `open_url`, `notify`, `transfer`) получают `Act.Verb.Tool` и требуют подтверждения в `Safe`/`Ask`.
  - В `ClaudeLink` `shouldAutoAllowClaudeTool` разрешает без лишнего диалога только read-only тулы `omalauncher-phone` (или оставляет решение на `ApprovalMode` в `AgentHub` — **решение:** доверить `AgentHub` через правильный `Act.Verb.Read`/`Search`, чтобы режим `Ask` по-прежнему честно спрашивал пользователя даже на чтение, а `Safe` и `Auto` пропускали read-only автоматически!). Это сохраняет строгую семантику всех трёх режимов `Auto` / `Safe` / `Ask`.
  - В `AgentHub.classifyTurnStep` токены `omalauncher-phone` / `phone_*` не входят в `DEVICE_CONTROL_TOKENS`, поэтому вызовы `omalauncher-phone` не маскируются под `DeviceControl`.

### 3. Регистрация MCP в гостевых конфигах (`claude`, `codex`, `agy`) и `foss`/`play`
- **Решение:** Ввести `PhoneMcpGuestAssets` (или расширить `DeviceGuestAssets` с явным разделением на `phone` — всегда доступно, и `device` — только при `deviceControlAvailable`):
  - **Бинарник:** `PhoneBridge.managed()` всегда устанавливает `/usr/local/bin/omalauncher-phone-mcp` (`Policy.Owned`, executable).
  - **Claude:** Единый управляемый файл `/etc/omalauncher/mcp.json` (`Policy.Owned`), содержащий `omalauncher-phone` всегда, а `omalauncher-device` — только когда `deviceControlAvailable == true`. `ClaudeLink` и `Agents.kt` (`agentInvocation` / `agentLaunchCommand`, когда `!readOnly`) передают `--mcp-config /etc/omalauncher/mcp.json` (без `--strict-mcp-config`, чтобы пользовательские MCP из `~/.claude.json` и `~/.claude/settings.json` мержились рядом). Старый путь `/etc/omalauncher/device-mcp.json` удаляется автоматически `ManagedFiles` (т.к. был `Policy.Owned`). Для `readOnly = true` в `agentInvocation` `--mcp-config` по-прежнему не передаётся.
  - **Codex:** `renderCodexSystemConfig(deviceControl)` в `Agents.kt` всегда пишет `[mcp_servers.omalauncher-phone]` (`command = "/usr/local/bin/omalauncher-phone-mcp"`, `startup_timeout_sec = 15`, `tool_timeout_sec = 30`), а `[mcp_servers.omalauncher-device]` добавляет при `deviceControl == true`. Пользовательский `~/.codex/config.toml` не затрагивается.
  - **Antigravity (`agy`):** Отдельный управляемый плагин `.gemini/config/plugins/omalauncher-phone/{plugin.json, mcp_config.json}` (`Policy.Owned`, всегда) рядом с `.gemini/config/plugins/omalauncher-device/` (при `deviceControlAvailable == true`). В `AcpLink.acpMcpServers()` `omalauncher-phone` передаётся в `session/new` и `session/load` для `agy` (и остальных ACP-сессий с включённым `phoneMcp`), рядом с `omalauncher-device` при `deviceControl == true`.
- **Альтернатива:** Прописывать `omalauncher-phone` только в `foss` сборке. Отклонено: в `play` сборке `PhoneBridge` уже работает для календаря, контактов, уведомлений, батареи, медиа, буфера, файлов и др., и единое поведение в обеих сборках соответствует правилу «Two builds, one language / `context.declares(...)`».

### 4. Согласование промптов и мягкий guardrail в `DeviceMcpHandler`
- **Решение по промптам:**
  - `VOICE_PROMPT` (`AgentLink.kt`): добавить 2 лаконичных предложения о 3-уровневой иерархии (`нативные MCP/API (почта, календарь, мессенджеры, заметки, omalauncher-phone) → omalauncher CLI → device_control только как fallback`). Это изменит `promptDigest` и автоматически обновит правила в уже открытых сессиях.
  - `device-control/SKILL.md`: сузить `description` до UI-fallback; заменить `Telegram API first` на `Native MCP & API First (Before Device Control)` с перечислением доменов (почта, мессенджеры, календарь, заметки, контакты, файлы, задачи) и требованием передавать `fallback_reason` в бриф `android-operator`.
  - `device-control/android-operator.md`: заменить `Telegram API-First Rule` на `MCP / API-First Guardrail` с инструкцией возвращать `use_native_mcp_first` родителю при отсутствии обоснования fallback для почты/мессенджеров/календаря/SMS/контактов и передавать `fallback_reason` в `device_start`/`device_open`.
  - `WidgetEngine.kt` (`DEVICE_CONTROL_GUIDE` и раздел `## Телефон` в `AGENT_GUIDE`): упомянуть `omalauncher-phone` MCP и общую иерархию перед `device_control`.
  - `Runtime.kt:dispatchScheduledTaskToAgent`: при `task.requiresDevice == true` формулировать промпт как «используй нативные MCP/API/CLI в первую очередь; если их нет или недостаточно — выполни на виртуальном экране через `android-operator`».
- **Решение по мягкому программному guardrail (`DeviceMcpHandler` + `DeviceControlSession`):**
  - В `DeviceMcpHandler.handleInitialize`: добавить поле `instructions` с явным правилом UI-fallback.
  - В `device_start` и `device_open`: добавить опциональные поля `fallback_reason` (`"no_native_tool"`, `"native_tool_failed"`, `"user_requested_ui"`) и `fallback_detail` (`string`). Оба поля необязательны — полная обратная совместимость.
  - В `DeviceMcpHandler` (либо в отдельном чистом объекте `DeviceNativeFallbackGuard` в `app/src/main/kotlin/dev/omalauncher/system/devicecontrol/`):
    - Хранить `sessionFallbackReasons: ConcurrentHashMap<String, String>` (очищать при `device_finish` и `onClientClosed`).
    - Реестр известных пакетов/алиасов с нативными альтернативами (`mail`, `telegram`, `calendar`, `sms`, `contacts`, `calls`) — проверка по точному package name (без учёта регистра) или нормализованному названию приложения.
    - При `device_open(session_id, app=...)`: если `app` совпал с реестром и `fallback_reason` не задан ни для этой `session_id`, ни в текущем `device_open`, НЕ вызывать `session.open(...)`, а вернуть JSON-ответ (`isError = false` или структурированный `status: "use_native_tool_first"` — выбираем `isError = false` с `status: "use_native_tool_first"`, аналогично `held`/`waiting_user`, чтобы модель прочитала JSON, а не запаниковала как от краша транспорта) с полями `status`, `category`, `app`, `suggested_native_tools`, `hint`.
    - Как только агент передал `fallback_reason` (в `device_start` или в повторном `device_open`), сессия запоминает причину и открывает приложение без препятствий.
- **Альтернатива:** Блокировать сам `device_start` эвристикой по тексту `goal`. Отклонено: свободный текст `goal` на русском/английском даёт высокий риск ложных срабатываний («найти заказ, чек пришёл на почту» → на самом деле нужно открыть Ozon). Проверка именно на `device_open(app=...)` по конкретному приложению точна, предсказуема и не мешает легитимным UI-задачам.

## Risks / Trade-offs

- **[Ложные срабатывания `use_native_tool_first` при легитимном fallback]** → Митигация: мягкий гейт снимается за один шаг передачей `fallback_reason` в `device_start` или `device_open`, и срабатывает только на 6 чётких категориях приложений (`mail`, `telegram`, `calendar`, `sms`, `contacts`, `calls`), не затрагивая остальные приложения.
- **[Поломка `DeviceGuestAssetsTest` из-за смены пути `/etc/omalauncher/device-mcp.json` → `/etc/omalauncher/mcp.json`]** → Митигация: перенести константу чисто и обновить тесты `DeviceGuestAssetsTest` и `AgentLinkDeviceControlTest`, проверив поведение `foss`, `play` и `readOnly`. `ManagedFiles` автоматически удалит старый `Owned`-файл `/etc/omalauncher/device-mcp.json` при обновлении.
- **[Таймаут `phone_device_status(section="all")` из-за `location` (10 с) или `airpods` (12 с)]** → Митигация: секция `"all"` собирает только быстрые источники (`system`, `battery`, `alarm`, `media`, `volume`, `modes`), а `location` и `airpods` читаются только по явному запросу `section="location"` / `section="airpods"`.
- **[Увеличение размера контекста модели от лишних MCP-тулов]** → Митигация: сгруппированный каталог из 18 коротких тулов с лаконичными JSON-схемами (~1.5 КБ суммарно).
- **[Конфликт дублирования `omalauncher-phone` у `agy` между плагином и `acpMcpServers`]** → Митигация: повторить ровно ту же схему, что уже проверена для `omalauncher-device` (единое имя сервера `"omalauncher-phone"`, одинаковая команда `/usr/local/bin/omalauncher-phone-mcp`), и проверить в живом тесте `agy acp`.
- **[Совместимость `CommentPolicyTest` и `HardcodedTextTest`]** → Митигация: не добавлять поясняющих комментариев в новый Kotlin/shell код и не добавлять пользовательских UI-строк (все MCP/промпт-строки вне Compose UI).

## Migration Plan

1. **Обновление существующих установок:** выполняется автоматически через `Provisioner` (`ManagedFiles` `Policy.Owned`) при первом старте новой версии APK:
   - записывается `/usr/local/bin/omalauncher-phone-mcp`;
   - создаётся `/etc/omalauncher/mcp.json`, старый `/etc/omalauncher/device-mcp.json` удаляется как устаревший `Owned`-файл;
   - обновляются `/etc/codex/config.toml`, `.gemini/config/plugins/omalauncher-phone/*`, `.gemini/config/plugins/omalauncher-device/*`, скиллы `SKILL.md`, субагенты `android-operator.*` и `~/.config/omalauncher/AGENTS.md`;
   - пользовательские `~/AGENTS.md`, `~/CLAUDE.md` (`Policy.Seeded`) и пользовательские MCP-конфиги не перезаписываются.
2. **Обновление живых сессий:** `VOICE_PROMPT` меняет `promptDigest`, поэтому `AgentHub` автоматически перепраймит возобновляемые ACP-сессии; для `claude` новый `--append-system-prompt` и `--mcp-config` применяются при следующем старте процесса.
3. **Откат:** откат коммита и повторный запуск `Provisioner` полностью возвращает прежние `Owned`-файлы и `VOICE_PROMPT` без миграции пользовательских данных.
4. **OWL:** язык виджетов OWL и `Compiler.LEVEL` не меняются; обновление `assets/widgets/docs/` не требуется.
