# device-control-fallback-routing Specification

## Purpose

Приоритетная маршрутизация «нативные MCP и API → CLI → `device_control` как fallback» во всех системных промптах, скилле, субагенте, отложенных задачах и мягкий программный guardrail `fallback_reason` в `omalauncher-device` MCP.

## Requirements

### Requirement: Единая 3-уровневая иерархия выбора инструментов
Системные инструкции, скилл `android-device-control`, инструкции субагента `android-operator`, гостевой гайд агентов и промпты отложенных задач MUST задавать единый приоритет: сначала нативные MCP-серверы и прямые API (включая почту, мессенджеры, календарь, заметки, трекеры и встроенный `omalauncher-phone`), затем прямые CLI-команды (`omalauncher` и локальные утилиты), и только в последнюю очередь `device_control` (`android-operator` / `omalauncher-device`) как UI-fallback.

#### Scenario: Запрос к сервису с нативным MCP или встроенным инструментом
- **WHEN** пользователь просит проверить почту, отправить или найти письмо, посмотреть календарь, сообщения, контакты, уведомления или поработать с сервисом, для которого у агента есть подключённый MCP-сервер или инструмент `omalauncher-phone`
- **THEN** системные инструкции направляют агента сначала проверить и вызвать соответствующий нативный MCP-инструмент или CLI, не запуская `android-operator` и виртуальный экран

#### Scenario: Переход в device_control при отсутствии или сбое нативного пути
- **WHEN** подходящего MCP/API/CLI нет (например, локальный сервис доставки, маркетплейс, банковское приложение или UI-only настройка), либо нативный MCP вернул ошибку / не поддерживает нужную операцию, либо пользователь явно попросил открыть или выполнить действие на экране приложения
- **THEN** инструкции разрешают и предписывают делегировать задачу `android-operator` с явной передачей причины fallback (`no_native_tool`, `native_tool_failed` или `user_requested_ui`)

#### Scenario: Отказ субагента android-operator при преждевременном делегировании
- **WHEN** субагента `android-operator` вызывают для задачи в почте, мессенджере, календаре, SMS, контактах или заметках без указания причины, почему нативные MCP/API/CLI не подходят или что пользователь явно просил UI
- **THEN** инструкции `android-operator` предписывают не запускать приложение, а сразу вернуть родителю короткий ответ о необходимости сначала использовать нативный MCP/API/CLI

#### Scenario: Отложенная задача со временем срабатывания
- **WHEN** срабатывает отложенная задача, помеченная флагом устройства
- **THEN** промпт, отправляемый агенту, предписывает сначала использовать нативный MCP/API/CLI, если он покрывает цель, и переходить на виртуальный экран через `android-operator` только при отсутствии или недостаточности нативного пути

#### Scenario: Обновление промпта в уже существующих сессиях
- **WHEN** лаунчер обновляется на устройстве с ранее открытыми сессиями агентов
- **THEN** изменение `VOICE_PROMPT` меняет дайджест промпта, и существующие ACP-сессии получают обновлённые правила автоматически
- **AND** управляемые гостевые инструкции (`~/.config/omalauncher/AGENTS.md`, `SKILL.md`, `android-operator.md`) обновляются через `ManagedFiles` (`Policy.Owned`)

### Requirement: Описания и инструкции MCP-сервера omalauncher-device
MCP-сервер `omalauncher-device` MUST явно обозначать свою роль UI-fallback на уровне протокола MCP (`initialize.instructions` и описаний `device_start`/`device_open`).

#### Scenario: Инициализация omalauncher-device MCP
- **WHEN** агент выполняет `initialize` и `tools/list` у сервера `omalauncher-device`
- **THEN** ответ `initialize` содержит поле `instructions`, указывающее использовать сервер только как UI-fallback после проверки нативных MCP-серверов, API и `omalauncher` CLI
- **AND** описания инструментов `device_start` и `device_open` явно отмечают UI-fallback назначение и поддержку параметра `fallback_reason`

### Requirement: Мягкий программный guardrail в omalauncher-device
Сервер `omalauncher-device` MUST поддерживать опциональный параметр `fallback_reason` (`no_native_tool`, `native_tool_failed`, `user_requested_ui`) и опциональный `fallback_detail` в `device_start` и `device_open`, сохраняя полную обратную совместимость с существующими вызовами без этих полей.

#### Scenario: Первая попытка открыть почту, Telegram, календарь, SMS или контакты без указания причины fallback
- **WHEN** агент вызывает `device_open` для известного пакета или названия приложения с типовым нативным MCP/API/CLI-аналогом (почтовые клиенты вроде Gmail / Яндекс Почты / Outlook / Mail, клиенты Telegram, календарь, SMS, контакты/звонилка) и `fallback_reason` не был задан ни в `device_start`, ни в этом `device_open`
- **THEN** сервер НЕ открывает приложение, а возвращает структурированный ответ со статусом `use_native_tool_first`, категорией (`mail`, `telegram`, `calendar`, `sms`, `contacts`, `calls`), подсказкой подходящих нативных инструментов и инструкцией повторить вызов с `fallback_reason`, если нативный путь недоступен, упал или UI запрошен пользователем

#### Scenario: Повторный вызов или старт с явным fallback_reason
- **WHEN** агент передал валидный `fallback_reason` (`no_native_tool`, `native_tool_failed` или `user_requested_ui`) в `device_start` или непосредственно в `device_open`
- **THEN** `device_open` без блокировки открывает запрошенное приложение, включая почтовые клиенты, Telegram, календарь, SMS и контакты

#### Scenario: Открытие обычного приложения без нативного MCP-аналога
- **WHEN** агент вызывает `device_open` для приложения вне реестра нативных альтернатив (например, магазин, доставка, банк, настройки, браузер) без указания `fallback_reason`
- **THEN** сервер открывает приложение сразу без задержек и без `use_native_tool_first`

#### Scenario: Невалидное значение fallback_reason
- **WHEN** агент передаёт в `device_start` или `device_open` значение `fallback_reason`, не входящее в допустимый список (`no_native_tool`, `native_tool_failed`, `user_requested_ui`)
- **THEN** сервер возвращает `invalid_arguments` (`isError: true`)
