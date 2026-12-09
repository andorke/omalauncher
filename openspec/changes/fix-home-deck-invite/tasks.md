## 1. Исправление показа PageInvite под AgentDeck

- [x] 1.1 Добавить в `app/src/test/kotlin/dev/omalauncher/ui/home/PagerPagesTest.kt` юнит-тесты для `shouldShowPageInvite` (пустая главная с `AgentDeck`, пустая главная без `AgentDeck`, пустая левая страница, пустая правая страница, перетаскивание).
- [x] 1.2 Вынести `shouldShowPageInvite` в `app/src/main/kotlin/dev/omalauncher/ui/home/HomeGrid.kt` и передать `deckHere = isDeckHere` в `TiledPage`, чтобы `PageInvite` не рендерился на странице с активным `AgentDeck`.

## 2. Проверка сборки, тестов и линта

- [x] 2.1 Прогнать `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`.
- [x] 2.2 Прогнать `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`.
- [x] 2.3 Проверить OpenSpec-артефакты через `./scripts/openspec validate fix-home-deck-invite`.

## 3. Слияние и настройка Pixel 10 Pro (по запросу пользователя)

- [ ] 3.1 Влить ветку `fix/home-deck-invite` в `main` и установить собранный `fossDebug` APK на Pixel 10 Pro без удаления данных.
- [ ] 3.2 Сделать бэкап раскладки Pixel, вернуть 9 папок на главную страницу `1` (`home = true`), сдвинуть правые экраны на `2..4` и добавить недостающие установленные приложения из Pixel Launcher в соответствующие папки.
- [ ] 3.3 Перенести уже привязанный FatSecret `Daily Calories` и добавить нативные Android-виджеты Whoop (и при необходимости дополнительные FatSecret) на левую страницу `0`.
- [ ] 3.4 Проверить скриншотами главную страницу (AgentDeck + 9 папок без `PageInvite`) и левую страницу (Whoop + FatSecret), а также сохранность раскладки после перезапуска Omalauncher.
