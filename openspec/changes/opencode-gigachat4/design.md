## Context

Эмпирическая проверка `https://gigachat.sberdevices.ru` и `https://gigachat.ift.sberdevices.ru` вместе с реальным бинарником `opencode` (CLI `run` и ACP `opencode acp`) подтвердила:

1. `POST /v1/token` по `Basic` выдаёт JWT (`tok`, `exp`, TTL 86 400 с) на обоих контурах напрямую из РФ-сети без корп-VPN.
2. `POST /openai/v1/chat/completions` на ПРОДЕ поддерживает `GigaChat-4-708B-A41B` (`4.0.17.11`), `GigaChat-4-37B-A4B` (`4.0.20.11`) и `GigaChat-3.5-432B-A28B`, включая SSE-стриминг с `stream_options.include_usage`, `tools` (`strict: true`), multi-turn `role: "tool"`, `role: "developer"`, `max_completion_tokens` и `reasoning_effort` (`off`/`low`/`medium`/`high`).
3. `OpenCode` нативно подставляет `{env:OMALAUNCHER_GIGACHAT_URL}` в `options.baseURL` и `{env:OMALAUNCHER_GIGACHAT_TOKEN}` в `options.apiKey`.
4. `opencode acp` отдаёт `configOptions` для `model` и `effort` (`category: "thought_level"`, варианты `low`/`medium`/`high`/`off`), которые уже поддерживаются в `AcpLink.captureEffortConfig` без изменений протокола.
5. Назначение `small_model: "gigachat/GigaChat-4-37B-A4B"` уменьшает трафик генерации заголовков сессии в `OpenCode` с ~55 КБ (708B с reasoning) до ~0.6 КБ.
6. Цепочка сертификатов `*.sberdevices.ru` подписана `Russian Trusted Root CA` (Минцифры).

## Goals / Non-Goals

**Goals:**
1. Бесшовная работа `OpenCode` (терминал + AgentDeck/Voice через `opencode acp`) с GigaChat-4 без ручного обновления токена и без хранения секретов в `files/arch`.
2. Нулевые новые Gradle-зависимости и нулевые изменения в `app/play-permissions.txt`.
3. Полная совместимость со старыми установками и сохранность пользовательского `opencode.json`.
4. Полная тестируемость логики в JVM unit-тестах (`:app:testFossDebugUnitTest`) и соответствие `CommentPolicyTest` и `HardcodedTextTest`.

**Non-Goals:**
1. Не переводим на GigaChat другие агенты (`claude`, `codex`, `agy` и т.д.).
2. Не включаем `opencode` в фоновые задачи `assistant/` (`TaskRunPolicy` оставляет ACP-агенты manual-only).
3. Не меняем язык OWL (`Compiler.LEVEL`) и не добавляем зависимости вроде OkHttp/Jetty.

## Decisions

1. **Хостовый loopback-мост `GigaChatBridge` на чистом JDK (`ServerSocket` + `HttpsURLConnection`)**
   - Альтернатива «скрипт внутри proot + CA в Arch rootfs» отклонена: секреты попадают в `files/arch`, зависят от рантайма гостя и ломаются при переустановке Linux.
   - Альтернатива «подключить OkHttp/NanoHTTPD» отклонена: `omalauncher` намеренно держит минимальный набор зависимостей (`net/Http.kt` использует `HttpsURLConnection`), а минимальный HTTP/1.1 loopback-сервер на `ServerSocket` с поддержкой `Content-Length`, `Transfer-Encoding: chunked` и потокового SSE-ответа компактен, прозрачен и тестируется на JVM.
2. **Эфемерный порт + per-boot токен через `Proot` env**
   - `GigaChatBridge` слушает `127.0.0.1:0` (свободный порт ОС) и генерирует 32-байтный случайный `localToken`.
   - `Proot` принимает провайдер дополнительных переменных окружения `extraEnv: () -> List<String>` и добавляет `OMALAUNCHER_GIGACHAT_URL` и `OMALAUNCHER_GIGACHAT_TOKEN` только при запущенном мосте.
   - `opencode.json` ссылается только на `{env:OMALAUNCHER_GIGACHAT_URL}` и `{env:OMALAUNCHER_GIGACHAT_TOKEN}`, поэтому файл не нужно переписывать при каждом рестарте порта.
   - `ProxyConfig.DEFAULT_NO_PROXY` уже содержит `localhost,127.0.0.1,::1`, а сам `GigaChatBridge` использует `URL.openConnection(Proxy.NO_PROXY)` — зарубежный SSH `ProxyBridge` не перехватывает трафик в `sberdevices.ru`.
3. **Хранилище вне `files/arch` + шифрование через `AndroidKeyStore`**
   - Настройки (`enabled`, `contour`, `defaultModel`, `setAsDefault`) хранятся в `noBackupFilesDir/gigachat-opencode.json` через `Versioned` v1.
   - Логин и пароль сериализуются в JSON, шифруются `AES/GCM/NoPadding` ключом `AndroidKeyStore` (`omalauncher_gigachat_v1`) и пишутся атомарно в `noBackupFilesDir/gigachat-opencode-auth.json` (`Versioned` v1). Интерфейс `SecretCipher` позволяет подменить шифратор в JVM-тестах.
4. **Композитный `SSLContext` с сертификатом Минцифры**
   - В `app/src/main/res/raw/russian_trusted_root.crt` кладётся официальный корневой сертификат Минцифры.
   - `GigaChatTls` собирает `X509TrustManager`, который проверяет цепочку сначала стандартным системным `TrustManager`, а при отказе — `TrustManager` на базе встроенного корня Минцифры. Стандартная проверка имени хоста (`HttpsURLConnection`) сохраняется.
5. **Синхронизация `opencode.json` через JSON-merge**
   - `GuestThemeConfig` продолжает сидить базовый `.config/opencode/opencode.json` политикой `Policy.Seeded`.
   - После `provisioner.sync()` в `Runtime.onLinuxReady()` (и после сохранения в UI) `GigaChatController` вызывает `OpenCodeConfigSync.sync(...)`, который аккуратно мержит только `provider.gigachat` (и `model`/`small_model` при `setAsDefault=true`), не трогая остальные разделы. Если в файле синтаксическая ошибка, перезапись отменяется.
6. **Debug-импорт для локальной разработки на Pixel**
   - В `BuildConfig.DEBUG` при старте `GigaChatController` (и по debug-сигналу `MainActivity` `--ez sync_gigachat true` без передачи самих секретов в Intent) проверяет приватный файл `noBackupFilesDir/gigachat-import.json`, переносит его в зашифрованное хранилище и немедленно удаляет файл в `finally`. Локальный скрипт `scripts/provision-opencode-gigachat.py` читает учётку в памяти и передаёт её через stdin в `adb shell run-as dev.omalauncher`, не оставляя секретов в argv, логах или Git.

## Risks / Trade-offs

1. **Прокси-обёртка в `proxy.json` без `127.0.0.1` в `noProxy`**: если пользователь вручную переопределил `noProxy` в `proxy.json` и убрал `127.0.0.1`, `opencode` попытается пойти к локальному мосту через прокси. Митигация: `ProxyConfig.DEFAULT_NO_PROXY` уже включает `127.0.0.1`, а в `Proot` можно не конфликтовать с обёртками, полагаясь на стандартный `NO_PROXY`.
2. **Долгая генерация reasoning на 708B**: стандартный `readTimeout = 30s` из `net/Http.kt` недостаточен. В `GigaChatBridge` задаём `readTimeout = 180_000 ms` (3 мин) для `/chat/completions` и `15_000 ms` для `/v1/token`.
3. **Изменение параметров при уже открытой вкладке `opencode` в `AgentHub`**: старый процесс `opencode acp` держит старые env-переменные порта/токена. Митигация: при перезапуске моста из настроек `GigaChatController` вызывает `onRestarted`, закрывая текущую вкладку `opencode` через `agentHub.release("opencode")` (если `agentHub` инициализирован).

## Migration Plan

1. Существующие установки без файлов `noBackupFilesDir/gigachat-opencode*.json` стартуют с `enabled = false`: мост не поднимается, `opencode.json` не меняется.
2. При удалении/переустановке Linux файлы в `noBackupFilesDir` сохраняются; после установки Linux `onLinuxReady()` автоматически поднимает мост и применяет секцию `provider.gigachat` в свежем `opencode.json`.
3. Откат на старую версию APK безопасен: старая версия игнорирует `noBackupFilesDir/gigachat-opencode*.json`; пользователь может удалить секцию `provider.gigachat` из `opencode.json` вручную или через выключение функции до отката.
