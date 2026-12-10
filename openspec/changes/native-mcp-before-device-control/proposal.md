# Proposal

## Why

Сейчас при запросах про почту, календарь, сообщения, заметки и другие сервисы агенты внутри телефона часто сразу запускают UI-автоматизацию `device_control` (`android-operator` + `omalauncher-device` MCP) и открывают Android-приложения на виртуальном экране, хотя у агента есть подключённые нативные MCP-серверы (почта, мессенджеры и др.) и нативные возможности самого телефона. Это происходит потому, что в `VOICE_PROMPT`, `AGENTS.md`, `android-device-control/SKILL.md`, `android-operator.md` и описаниях `omalauncher-device` MCP исключение прописано только для Telegram, а встроенные функции телефона (`PhoneBridge`: календарь, уведомления, SMS, звонки, контакты, буфер, медиа, режимы, файлы и т.д.) доступны агентам только через shell CLI `omalauncher`, а не как нативные MCP-инструменты.

Ожидаемое поведение: агент в первую очередь использует подключённые нативные MCP-серверы (включая почтовые и сторонние пользовательские MCP, а также встроенный `omalauncher-phone` MCP) и прямые CLI/API, и переходит к `device_control` (открытию Android-приложений) только как к fallback — когда нативного инструмента нет, он вернул ошибку / не поддерживает нужное действие или пользователь явно попросил открыть/сделать это в приложении на экране.

## What Changes

- Добавить встроенный нативный MCP-сервер `omalauncher-phone` (`/usr/local/bin/omalauncher-phone-mcp`), работающий поверх существующего файлового моста `PhoneBridge` и отдающий агентам структурированные MCP-инструменты для нативных данных и действий телефона (`calendar`, `notifications`, `sms`, `calls`, `contacts`, `clipboard`, `media`, `volume`, `modes`, `location`, `battery`, `alarm`, `apps`, `open_url`, `notify`, `files`, `system`) без добавления новых Android-разрешений и с сохранением проверки `context.declares(...)` для `foss`/`play`.
- Подключить `omalauncher-phone` в гостевые MCP-конфиги агентов (`claude`, `codex`, `agy` через `ManagedFiles` `Policy.Owned` и ACP `mcpServers`) рядом с пользовательскими MCP и `omalauncher-device`, не перекрывая пользовательские MCP-серверы.
- Закрепить единую 3-уровневую иерархию инструментов («нативные MCP / API → `omalauncher` CLI → `device_control` строго как fallback») в `VOICE_PROMPT`, `~/.config/omalauncher/AGENTS.md` (`WidgetEngine`), `device-control/SKILL.md`, `device-control/android-operator.md`, промпте отложенных задач (`Runtime.kt`) и MCP `initialize.instructions` / описаниях тулов `DeviceMcpHandler`.
- Добавить в `DeviceMcpHandler` мягкий программный guardrail: опциональный параметр `fallback_reason` (`no_native_tool`, `native_tool_failed`, `user_requested_ui`) в `device_start` и мягкую подсказку-стоп `use_native_tool_first` при вызове `device_open` для приложений с типичными нативными MCP/API/CLI-аналогами (почта, календарь, Telegram, SMS, контакты, звонки), если причина fallback не указана.
- Учесть права и безопасность: в `OMALAUNCHER_DEVICE_READONLY=1` и в `ApprovalMode.Safe` read-only инструменты `omalauncher-phone` работают безопасно, а мутирующие (отправка SMS, звонок, добавление в календарь, сброс уведомлений, запись файлов/буфера, переключение режимов/громкости/медиа) блокируются в read-only и не получают скрытого авто-апрува в режимах `Safe`/`Ask`.

## Capabilities

### New Capabilities
- `native-phone-mcp`: Встроенный нативный MCP-сервер `omalauncher-phone` поверх `PhoneBridge`, его каталог read/write инструментов, политика `read_only`/подтверждений, совместимость `foss`/`play` и авторегистрация в гостевых конфигах агентов.
- `device-control-fallback-routing`: Приоритетная маршрутизация «нативные MCP и API → CLI → `device_control` как fallback» во всех системных промптах, скилле, субагенте, отложенных задачах и мягкий программный guardrail `fallback_reason` в `omalauncher-device` MCP.

### Modified Capabilities
<!-- Нет затронутых существующих спецификаций в openspec/specs/. -->

## Impact

- **Новые файлы:** `app/src/main/kotlin/dev/omalauncher/linux/PhoneMcpHandler.kt` (или `system/phone/PhoneMcpHandler.kt`), `app/src/main/assets/omalauncher-phone-mcp.sh`, `app/src/main/kotlin/dev/omalauncher/linux/PhoneMcpGuestAssets.kt` (или расширение `DeviceGuestAssets` / `PhoneBridge`), unit-тесты для `PhoneMcpHandler` и маршрутизации.
- **Изменяемые файлы:** `PhoneBridge.kt`, `DeviceGuestAssets.kt`, `Agents.kt`, `AgentLink.kt`, `AgentHub.kt`, `Runtime.kt`, `WidgetEngine.kt`, `DeviceMcpHandler.kt`, `DeviceControlSession.kt`, `app/src/main/assets/device-control/SKILL.md`, `app/src/main/assets/device-control/android-operator.md`, а также связанные unit-тесты (`DeviceGuestAssetsTest`, `DeviceMcpHandlerTest`, `AgentLinkDeviceControlTest`, `AgentLinkTest`, `AgentDeckRoutingTest`).
- **Границы (вне скоупа):** не пишем собственный IMAP/SMTP или Gmail OAuth клиент внутри Omalauncher — почтовые и сторонние MCP остаются на стороне конфигов агента, а Omalauncher гарантирует их приоритет и доступность рядом со встроенным `omalauncher-phone` MCP; не меняем `TaskRunPolicy` для фоновых watch-задач (там MCP остаются отключены по соображениям песочницы); не добавляем новых разрешений в `AndroidManifest.xml` и не меняем язык OWL.
