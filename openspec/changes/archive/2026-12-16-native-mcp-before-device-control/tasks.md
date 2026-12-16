# Tasks

## 1. Встроенный нативный MCP-сервер `omalauncher-phone`

- [x] 1.1 Выделить переиспользуемую точку выполнения команд в `PhoneBridge.kt` (`executeCommand`), подключить маршрутизацию `phone-mcp <pid> <readonly> <json>` и реализовать `PhoneMcpHandler` (`app/src/main/kotlin/dev/omalauncher/linux/PhoneMcpHandler.kt`) с протоколом JSON-RPC 2.0 (`initialize` с `instructions`, `ping`, `tools/list`, `tools/call`) и 18 инструментами (9 read-only + 9 mutating) с валидацией аргументов и строгим `read_only_sandbox` для мутирующих вызовов.
- [x] 1.2 Добавить гостевой stdio-транспорт `app/src/main/assets/omalauncher-phone-mcp.sh` (без лишних комментариев, с `OMALAUNCHER_DEVICE_READONLY` и корректной обработкой `inbox` таймаутов) и установку `/usr/local/bin/omalauncher-phone-mcp` (`Policy.Owned`, executable) через `PhoneBridge.managed()` для обеих сборок (`foss` и `play`).
- [x] 1.3 Написать unit-тесты `PhoneMcpHandlerTest` (проверка `initialize.instructions`, всех 18 тулов, валидации, `read_only_sandbox` для mutating при работе read-only, ответов `denied` для `play`-ограниченных команд и интеграционный прогон скрипта `omalauncher-phone-mcp.sh` через временный `inbox`) и прогнать `:app:testFossDebugUnitTest --tests '*PhoneMcpHandlerTest*'`.

## 2. Авторегистрация MCP в гостевых конфигах и классификация прав

- [x] 2.1 Обновить `DeviceGuestAssets.kt` (или добавить `PhoneMcpGuestAssets`), `Agents.kt`, `Runtime.kt` и `AgentLink.kt`: всегда прописывать `omalauncher-phone` в `/etc/omalauncher/mcp.json` (для Claude без `--strict-mcp-config`, в `foss` вместе с `omalauncher-device`, в `play` только `omalauncher-phone`), в `/etc/codex/config.toml`, в плагине `.gemini/config/plugins/omalauncher-phone/` и в `AcpLink.acpMcpServers()`, сохраняя отсутствие `--mcp-config` в `agentInvocation(..., readOnly = true)`.
- [x] 2.2 Обновить классификацию `Steps.label` и обработку прав в `AgentLink.kt` и `AgentHub.kt`: read-only тулы `omalauncher-phone` классифицировать как `Act.Verb.Read`/`Act.Verb.Search` (автопропуск в `ApprovalMode.Safe`, запрос в `Ask`), мутирующие — как `Act.Verb.Tool`, и убедиться, что `classifyTurnStep` не относит `omalauncher-phone` к `TurnStepDomain.DeviceControl`.
- [x] 2.3 Обновить и расширить `DeviceGuestAssetsTest`, `AgentLinkDeviceControlTest`, `AgentLinkTest` и `AgentHubTest` на сосуществование `omalauncher-phone`, `omalauncher-device` и пользовательских MCP в `foss`, `play` и `readOnly`, и прогнать эти тесты.

## 3. Единый приоритет MCP/API → CLI → `device_control` в промптах и скиллах

- [x] 3.1 Обновить `VOICE_PROMPT` в `AgentLink.kt` (3-уровневая иерархия приоритета инструментов: нативные MCP/API включая почту, календарь, мессенджеры, заметки и `omalauncher-phone` → `omalauncher` CLI → `device_control` строго как fallback).
- [x] 3.2 Обновить `app/src/main/assets/device-control/SKILL.md`, `app/src/main/assets/device-control/android-operator.md`, `WidgetEngine.kt` (`AGENT_GUIDE` + `DEVICE_CONTROL_GUIDE`) и `Runtime.kt` (`dispatchScheduledTaskToAgent`): заменить узкое правило только про Telegram на общий блок `Native MCP & API First`, описать передачу `fallback_reason` и отказ `android-operator` (`use_native_mcp_first`) при преждевременном делегировании без обоснования.
- [x] 3.3 Обновить проверки промптов и гостевых файлов в `DeviceGuestAssetsTest` и `AgentDeckRoutingTest` (включая проверку `promptDigest` и наличия новых правил в сгенерированных файлах) и прогнать их.

## 4. Мягкий программный guardrail в `omalauncher-device` MCP

- [x] 4.1 Добавить `initialize.instructions`, обновлённые описания `device_start`/`device_open`, опциональные поля `fallback_reason` (`no_native_tool`, `native_tool_failed`, `user_requested_ui`) и `fallback_detail`, а также чистый `DeviceNativeFallbackGuard` (реестр пакетов/названий категорий `mail`, `telegram`, `calendar`, `sms`, `contacts`, `calls`, трекинг `fallback_reason` по `session_id` с очисткой при `device_finish`/`onClientClosed` и возврат структурированного `status: "use_native_tool_first"` при `device_open` без указанной причины fallback) в `DeviceMcpHandler.kt`.
- [x] 4.2 Расширить `DeviceMcpHandlerTest` сценариями `initialize.instructions`, мягкого гейта `use_native_tool_first` для Gmail/Яндекс Почты/Telegram/Calendar/SMS/Contacts, пропуска с `fallback_reason` (в `device_start` и в `device_open`), немедленного пропуска приложений вне реестра, отклонения невалидного `fallback_reason` и обратной совместимости старых вызовов, и прогнать `DeviceMcpHandlerTest`.

## 5. Интеграционная проверка сборки и политик проекта

- [x] 5.1 Прогнать полный набор проверок из `AGENTS.md`: `:owl:test`, `:owl:owlJar`, `:app:testFossDebugUnitTest` (включая `CommentPolicyTest` и `HardcodedTextTest`), `:app:assembleFossDebug`, `:app:lintFossDebug`, `:app:lintPlayDebug` и `:app:checkPlayDebugPermissions`.
- [x] 5.2 Проверить diff на отсутствие нарушений `CommentPolicyTest` (не поднимать baseline), отсутствие новых разрешений в `app/play-permissions.txt` и сохранение обратной совместимости существующих установок.

## Workflow follow-up

- После реализации и верификации выполнить `openspec verify` и по подтверждению пользователя синхронизировать и заархивировать change.
