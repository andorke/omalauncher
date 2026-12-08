## 1. Хранилище, TLS и авторизация GigaChat

- [x] 1.1 Добавить корневой сертификат Минцифры в `app/src/main/res/raw/russian_trusted_root.crt` и реализовать `linux/GigaChatConfig.kt` (`GigaChatContour`, `GigaChatModelSpec`, `GigaChatSettings`, `GigaChatCredentials`, `SecretCipher`, `AndroidKeyStoreCipher`, `GigaChatStore` поверх `Versioned` v1 в `noBackupFilesDir`).
- [x] 1.2 Реализовать `linux/GigaChatAuth.kt`: композитный `SSLContext` (системные CA + Минцифры), `GigaChatTokenManager` (`POST /v1/token` с `Basic`, `User-Agent: GigaChat-14905`, `Proxy.NO_PROXY`, кэш по `exp`, `invalidate()`, классификация ошибок WAF/401/сети) и `verify()` (`/v1/token` + `GET /v1/models`).

## 2. Локальный мост, синхронизация OpenCode и связка с Runtime

- [x] 2.1 Реализовать `linux/GigaChatBridge.kt`: loopback HTTP/1.1 сервер на `127.0.0.1:0` с per-boot токеном, поддержкой `Content-Length` и `Transfer-Encoding: chunked`, `GET /v1/models`, потоковым проксированием `POST /v1/chat/completions` в `/openai/v1/chat/completions`, маппингом `reasoning_effort: "none" -> "off"`, ретраем на `401` и OpenAI JSON ошибками.
- [x] 2.2 Реализовать `linux/OpenCodeConfigSync.kt` (безопасный атомарный JSON-merge `.config/opencode/opencode.json` с `provider.gigachat`, моделями `GigaChat-4-708B-A41B` с вариантами `off`/`low`/`medium`/`high`, `GigaChat-4-37B-A4B` как `small_model` и `GigaChat-3.5-432B-A28B`, чистый откат при выключении).
- [x] 2.3 Реализовать `linux/GigaChatController.kt` и подключить к `Proot.kt` (`extraEnv`), `Runtime.kt` (жизненный цикл в `onLinuxReady`, `stopLinux`, `removeLinux`, перезапуск вкладки `opencode` в `AgentHub`) и `MainActivity.kt` (debug-only импорт staging-файла без секретов в Intent).

## 3. UI настройки и локализация

- [x] 3.1 Добавить в `ui/settings/AgentsScreen.kt` кнопку настройки GigaChat у строки `OpenCode`, индикатор активного контура/модели и диалог `OpenCodeGigaChatDialog` (включение, контур `PROD`/`IFT`, модель, флаг дефолтной модели, логин/пароль, проверка подключения, очистка и сохранение).
- [x] 3.2 Добавить все UI-строки в `app/src/main/res/values/strings_style.xml` и переводы во все 14 локалей `app/src/main/res/values-*/strings_style.xml` (учитывая стиль немецкой локали и `HardcodedTextTest`).
- [x] 3.3 Добавить локальный debug-скрипт `scripts/provision-opencode-gigachat.py` для безопасной заливки учётки на debug-сборку по `adb` без записи секретов в Git, аргументы и логи.

## 4. Тесты, документация и верификация

- [x] 4.1 Написать JVM unit-тесты: `GigaChatStoreTest`, `GigaChatAuthTest`, `GigaChatBridgeTest`, `OpenCodeConfigSyncTest` в `app/src/test/kotlin/dev/omalauncher/linux/`.
- [x] 4.2 Обновить `docs/ARCHITECTURE.md` (раздел о хостовых мостах / настройке OpenCode GigaChat).
- [x] 4.3 Прогнать обязательные проверки из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`, `./scripts/openspec validate opencode-gigachat4 --strict` (`./scripts/sanitize-c.sh` недоступен на macOS из-за `libasan.so`, C-код не менялся).
- [x] 4.4 Проверить живой end-to-end прогон собранного Kotlin `GigaChatBridge` + `GigaChatTls` + `OpenCodeConfigSync` с реальным `opencode` (CLI `run` с tool call + `opencode acp`) против `https://gigachat.sberdevices.ru` без изменения пользовательских данных на Pixel.
