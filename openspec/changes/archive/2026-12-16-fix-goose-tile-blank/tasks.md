# Tasks

## 1. Чистые политики видимости, фоллбэка и watchdog

- [x] 1.1 Вынести в чистые тестируемые функции (`GooseClayMachine.kt` или `GooseClayRecovery.kt`, без комментариев по `CommentPolicyTest`) политику скрытия резервного `Canvas` в `GooseKingMatrix` (`shouldSuppressFallbackCanvas`), расчёт watchdog первого кадра/кроссфейда (`evaluateClayVideoWatchdog`) и правило повторной попытки после временного `clayVideoFailed`, а также написать юнит-тесты в `GooseClayMachineTest.kt`; проверить командой `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*'`.

## 2. Изоляция EGL, жизненный цикл `TextureView` и восстановление `ClayTileVideoController`

- [x] 2.1 В `GooseClayGlVideo.kt` убрать `EGL14.eglTerminate(eglDisplay)` в `ClayGlPipeline.release()` (заменив на `EGL14.eglReleaseThread()` после `eglDestroySurface`/`eglDestroyContext`), проверять возврат `EGL14.eglSwapBuffers(...)` в `draw()`, в `onSurfaceTextureDestroyed` обоих контроллеров возвращать `false` и освобождать `SurfaceTexture` в `glHandler` строго после `pipeline.release()`; проверить компиляцией `./gradlew :app:compileFossDebugKotlin :app:compilePlayDebugKotlin`.
- [x] 2.2 В `ClayTileVideoController` убрать очистку поверхности в `(0f, 0f)` при `active = false`, добавить callback `onFrameReady: (Boolean) -> Unit`, автоперезапуск при `active && pipeline != null && player == null`, перезапуск `S00_IDLE` при неожиданном `completed`, немедленный старт при пустом активном слоте в `beginCrossfadeTo`/выходе из `portalClip`, и watchdog первого кадра/зависшего кроссфейда с 1 retry и откатом в `onFailedMain`; добавить проверки сценариев восстановления в `GooseClayMachineTest.kt` и прогнать `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*' --tests '*CommentPolicyTest*'`.

## 3. Устойчивость `GooseKingMatrix` и `agentMotionPolicy()`

- [x] 3.1 В `GooseKingMatrix.kt` подключить `onFrameReady` от `GooseClayTileVideo`, отрисовывать резервный 3D-`Canvas` пока `!clayFrameReady || clayVideoFailed`, держать `alpha = 0f` на видеослое до первого готового кадра, добавить ограниченное самовосстановление после временного `clayVideoFailed` при следующем переходе `visible: false → true`, а в `agentMotionPolicy()` отслеживать `LocalWindowInfo.current.isWindowFocused` и короткий ограниченный опрос `keyguard.isKeyguardLocked` при `started && !obscured && interactive && locked`; покрыть политику тестами и прогнать `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*' --tests '*AgentDeckRoutingTest*' --tests '*CommentPolicyTest*'`.

## 4. Финальная проверка сборки и линта

- [x] 4.1 Прогнать полные проверки из `AGENTS.md` в worktree `fix-goose-tile-blank`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (с `JAVA_HOME` на JDK 17) и убедиться в отсутствии ошибок компиляции, линта и `CommentPolicyTest`.
