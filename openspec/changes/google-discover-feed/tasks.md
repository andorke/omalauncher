# Tasks

## 1. AIDL-протокол, манифест и правила R8

- [x] 1.1 Включить `buildFeatures { aidl = true }` в `app/build.gradle.kts`, добавить `ILauncherOverlay.aidl` и `ILauncherOverlayCallback.aidl` в `app/src/main/aidl/com/google/android/libraries/launcherclient/`, добавить `app/proguard-overlay.pro` в `release.proguardFiles` и `<queries>` для `com.android.launcher3.WINDOW_OVERLAY` (`scheme="app"`) в `app/src/main/AndroidManifest.xml`. Проверить генерацию AIDL и неизменность разрешений Play через `./gradlew :app:compileFossDebugKotlin :app:checkPlayDebugPermissions`.

## 2. Обнаружение провайдеров и клиент `OverlayClient`

- [x] 2.1 Реализовать `app/src/main/kotlin/dev/omalauncher/overlay/OverlayProviders.kt` (обнаружение `WINDOW_OVERLAY`-сервисов через `PackageManager`, ранжирование в режиме `auto` с приоритетом мостов в release-сборке и Google App в debug-сборке, реакция на установку/удаление пакетов). Добавить модульный тест `OverlayProvidersTest` и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*OverlayProvidersTest*'`.
- [x] 2.2 Реализовать `app/src/main/kotlin/dev/omalauncher/overlay/OverlayClient.kt` (привязка к `WINDOW_OVERLAY` с URI `app://<pkg>:<uid>?v=9&cv=14`, `windowAttached2` с откатом к `windowAttached`, передача светлой/тёмной темы и цветовых подсказок, жизненный цикл активности, `startScroll`/`onScroll`/`endScroll`/`openOverlay`/`closeOverlay`, безопасная обработка `DeadObjectException`/`RemoteException` и статусы `OverlayStatus`, включая `RejectedByProvider`). Добавить юнит-тест `OverlayClientStateTest` и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*OverlayClientStateTest*'`.

## 3. 1:1 жест, анимация рабочего стола и жизненный цикл

- [x] 3.1 Реализовать `app/src/main/kotlin/dev/omalauncher/overlay/OverlayGesture.kt` (`OverlayDragTracker` с порогом `touchSlop`, доминированием горизонтальной оси, 1:1 вычислением прогресса `0f..1f`, отменой при смене контекста и защитой от конфликтов с вертикальным скроллом). Добавить модульный тест `OverlayGestureTest` и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*OverlayGestureTest*'`.
- [x] 3.2 Подключить `OverlayClient` в `MainActivity.kt` (`onAttachedToWindow`, `onDetachedFromWindow`, `onWindowAttributesChanged`, `onStart`, `onResume`, `onPause`, `onStop`, `onDestroy`, `onNewIntent`, обновление темы) и интегрировать `OverlayDragTracker` и синхронный `graphicsLayer`-сдвиг/затемнение рабочего стола, `PromptBar` и дока в `LauncherState.kt`, `Launcher.kt`, `Home.kt` и `HomeGrid.kt` (срабатывает только на крайнем левом слоте `slot == 0`, не мешает свайпу `page 0 <-> page 1`, вертикальному скроллу `NativeWidgetView`, папкам, редактированию и `lock: true`, закрывается по «Назад» и Home). Проверить компиляцию и тесты через `./gradlew :app:testFossDebugUnitTest`.

## 4. Настройка «Лента слева», локализации и документация

- [x] 4.1 Добавить `Style.LEFT_FEED` (`home.left-feed`, по умолчанию `"auto"`) в `theme/Style.kt` и `ui/Theme.kt`, добавить в `ui/settings/StyleScreen.kt` (раздел «Главный экран») выбор режима/провайдера и отображение живого статуса подключения, добавить строки во все 15 локалей `res/values*/strings_style.xml` и обновить `docs/ARCHITECTURE.md` описанием пакета `overlay/`. Проверить через `./gradlew :app:testFossDebugUnitTest --tests '*StyleTest*' --tests '*HardcodedTextTest*' --tests '*CommentPolicyTest*' :app:lintFossDebug :app:lintPlayDebug`.

## 5. Интеграционная проверка

- [x] 5.1 Выполнить полный набор применимых проверок из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar`, `./gradlew :app:assembleFossDebug :app:assembleFossRelease :app:lintFossDebug :app:lintPlayDebug`; убедиться, что `owl/` и `app/play-permissions.txt` не изменены, все тесты и R8-сборка проходят без ошибок.
