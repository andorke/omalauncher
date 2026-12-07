## 1. Восстановление AgentLink

- [x] 1.1 Запрашивать метаданные при восстановлении Codex. Регрессионный тест `AgentLinkTest` проверяет `excludeTurns`, сохранение ID сессии и отправку ожидающего вопроса после ответа.
- [x] 1.2 Ограничить ожидание подключения и подтверждения запуска. Тесты `AgentLinkTest` проверяют истечение срока, снятие таймера после ответа и игнорирование просроченного ответа.
- [x] 1.3 Передать обрыв ввода или вывода в обработчик сбоя AgentDeck. Тест `AgentHubTest` проверяет сохранение сообщения и очереди, снятие занятости и повторное подключение той же сессии.

## 2. Проверка

- [x] 2.1 Сверить поддержку `excludeTurns` с CLI Codex, прогнать `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` и `./scripts/sanitize-c.sh`. Проверить дифф и `./scripts/openspec validate restore-agent-link-delivery --strict`.
- [ ] 2.2 Собрать и проверить отдельный APK из рабочей копии `plush-agy`, обновить Pixel поверх текущей установки по подтверждению пользователя и сверить APK, данные сессии и тестовый запрос в прежнюю вкладку Codex.
