## Why

В `omalauncher` агент `OpenCode` уже устанавливается через `mise` и интегрирован в AgentDeck/Voice по протоколу ACP (`opencode acp`), но не имеет встроенного подключения к корпоративному контуру GigaChat-4 (`gigachat.sberdevices.ru` / `gigachat.ift.sberdevices.ru`). Прямой конфиг `opencode.json` не решает задачу надёжно:

1. Ручка `POST /v1/token` выдаёт временный JWT (TTL 24 часа) по `Basic login:password`, а провайдер `@ai-sdk/openai-compatible` в OpenCode не обновляет токен автоматически.
2. TLS-цепочка `*.sberdevices.ru` подписана корневым сертификатом Минцифры (`Russian Trusted Root CA`), которого нет по умолчанию ни в Android trust store, ни в Arch Linux под `proot`.
3. `GET /openai/v1/models` возвращает `403`, а `reasoning_effort: "none"` не отключает рассуждения модели (требуется `"off"`).
4. Хранение логина и пароля внутри `files/arch` небезопасно (видимо всем процессам в Linux) и теряется при переустановке rootfs.

## What Changes

1. Добавить хостовое хранилище настроек и шифрованных учётных данных GigaChat вне `files/arch` (`noBackupFilesDir`, `Versioned` v1 + `AndroidKeyStore` AES-GCM).
2. Встроить корневой сертификат Минцифры (`res/raw/russian_trusted_root.crt`) и клиент авторизации `GigaChatAuth`, обменивающий `Basic` на кэшированный JWT через `POST /v1/token` с автообновлением и повтором при `401`.
3. Добавить локальный loopback-мост `GigaChatBridge` (`127.0.0.1:<ephemeral-port>`), защищённый случайным per-boot токеном в окружении `Proot`, который проксирует OpenAI-совместимые запросы `OpenCode` в `/openai/v1/chat/completions` со стримингом SSE, отдаёт статический `/v1/models`, маппит `reasoning_effort: "none" -> "off"` и ходит напрямую мимо SSH `ProxyBridge`.
4. Добавить безопасный JSON-merge конфигурации `~/.config/opencode/opencode.json` (`OpenCodeConfigSync`), который прописывает провайдер `gigachat` с моделями `GigaChat-4-708B-A41B`, `GigaChat-4-37B-A4B` (`small_model`) и `GigaChat-3.5-432B-A28B` через `{env:OMALAUNCHER_GIGACHAT_URL}` и `{env:OMALAUNCHER_GIGACHAT_TOKEN}`, не затирая пользовательские настройки.
5. Добавить UI настройки GigaChat для `OpenCode` в `AgentsScreen` (включение, контур `PROD`/`IFT`, модель по умолчанию, логин/пароль, живая проверка подключения) со строками во всех 15 локалях (`values` + 14 `values-*`).
6. Добавить локальный debug-инструмент безопасной заливки учётки на устройство без попадания секретов в Git, APK, аргументы команд и логи.

## Capabilities

### New Capabilities

- `opencode-gigachat4` — встроенное подключение `OpenCode` к GigaChat-4 через хостовый loopback-мост `omalauncher`, безопасное хранение учётных данных и настройка в `AgentsScreen`.

### Modified Capabilities

## Impact

1. Новые модули в `app/src/main/kotlin/dev/omalauncher/linux/` (`GigaChatConfig.kt`, `GigaChatAuth.kt`, `GigaChatBridge.kt`, `OpenCodeConfigSync.kt`, `GigaChatController.kt`) и ресурс `app/src/main/res/raw/russian_trusted_root.crt`.
2. Точечные правки в `Proot.kt`, `Runtime.kt`, `MainActivity.kt` (debug-импорт), `ui/settings/AgentsScreen.kt` и `res/values*/strings_linux.xml`.
3. Новых Android/Play-разрешений и внешних Gradle-зависимостей не добавляется; существующие установки без включённого GigaChat не меняют поведение.
4. Unit-тесты в `app/src/test/kotlin/dev/omalauncher/linux/` и обновление `docs/ARCHITECTURE.md`.
