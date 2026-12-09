# Proposal

## Why

В 3D-режиме маскота Гусь Пётр иногда полностью исчезает из квадратной плитки `78dp` в `AgentDeck` (и потенциально в `168dp` на голосовом экране): внутри остаётся только пустая тёмная сетка LED-точек без самого гуся. При нажатии/удержании на пустой квадрат запускается анимация перехода `3D → 2D` и появляется 2D-гусь, что подтверждает: режим `3D` остаётся активным, а пропадает именно видеорендер `GooseClayTileVideo` при одновременно подавленном резервном `Canvas`.

Расследование кода выявило 5 реальных причин пустого квадрата:
1. `ClayGlPipeline.release()` вызывает `EGL14.eglTerminate(eglDisplay)` на процесс-глобальном `EGL_DEFAULT_DISPLAY` (например, при закрытии `GooseClayStageVideo` после `2D → 3D`), а `draw()` игнорирует возврат `eglSwapBuffers`, из-за чего конвейер плитки может молча потерять EGL-контекст/поверхность без восстановления и без `onFailed`.
2. `onSurfaceTextureDestroyed()` возвращает `true` сразу на UI-потоке и асинхронно планирует `pipeline.release()` в `glHandler`, из-за чего Android освобождает нативный `SurfaceTexture` раньше завершения работы GL-потока.
3. При `active = false` (переход в другое приложение, блокировка экрана, свайп страницы, открытие шторки) `ClayTileVideoController` принудительно закрашивает `TextureView` прозрачным `(0f, 0f)`, а `GooseKingMatrix` безусловно отключает рисование в `Canvas` при `!clayVideoFailed` — даже пока видеоплеер ещё не выдал ни одного кадра или остановлен.
4. `agentMotionPolicy()` в `GooseKingMatrix.kt` не отслеживает `LocalWindowInfo.current.isWindowFocused` и не перепроверяет `keyguard.isKeyguardLocked` после `ON_RESUME`, из-за чего после биометрической разблокировки `locked` может зависнуть в `true`, оставляя `videoActive = false` и пустой квадрат.
5. В `ClayTileVideoController` отсутствуют восстановление при `player == null` / неожиданном `completed` у `S00_IDLE`, защита кроссфейда от пустого исходного слота и watchdog на зависание `MediaPlayer`/`MediaCodec` без первого кадра — в любом из этих состояний `hasFrame` остаётся `false` навсегда без `onFailed`.

## What Changes

- Убрать `EGL14.eglTerminate(eglDisplay)` на общем `EGL_DEFAULT_DISPLAY` в `ClayGlPipeline.release()` (освобождать только свои `eglSurface`, `eglContext` и `eglReleaseThread`), проверять результат `eglSwapBuffers` и при сбое EGL пересоздавать конвейер или вызывать `onFailed`.
- Исправить жизненный цикл `TextureView`: в `onSurfaceTextureDestroyed()` (в `ClayTileVideoController` и `ClayStageVideoController`) возвращать `false` и освобождать `SurfaceTexture` в `glHandler` строго после `pipeline.release()`.
- Убрать стирание кадра в `(0f, 0f)` при паузе (`active = false`) в `ClayTileVideoController`, чтобы последний кадр глиняного гуся оставался видимым при уходе и возврате, и ввести явный признак готовности видеокадра (`onFrameReady`) в `GooseKingMatrix`, при котором `Canvas` рисует 3D-гуся до первого реального кадра видео и при потере поверхности.
- Починить восстановление видимости в `agentMotionPolicy()`: отслеживать `LocalWindowInfo.current.isWindowFocused`, перепроверять `isKeyguardLocked` коротким ограниченным опросом пока экран интерактивен и окно запущено, а также убрать рассинхрон независимых политик.
- Добавить самовосстановление конечного автомата `ClayTileVideoController`: автоперезапуск при `active && pipeline != null && player == null`, перезапуск `S00_IDLE` при неожиданном `onCompletion`, мгновенный старт вместо кроссфейда из пустого слота, и watchdog таймаута первого кадра (1 повторный запуск `MediaPlayer`, затем безопасный фоллбэк `onFailed` с возможностью восстановления при следующем возврате на экран).
- Покрыть чистую логику политик видимости, готовности кадра, восстановления и watchdog юнит-тестами в `app/src/test`.

## Capabilities

### New Capabilities
- `goose-tile-visibility`: гарантия отсутствия пустой плитки 3D-маскота в `AgentDeck` и на голосовом экране при смене фокуса, разблокировке, переходах `2D ↔ 3D`, пересоздании `TextureView` и сбоях аппаратного декодера `MediaPlayer`/EGL.

### Modified Capabilities

## Impact

- Код: `app/src/main/kotlin/dev/omalauncher/ui/home/GooseClayGlVideo.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/GooseKingMatrix.kt`, при необходимости `app/src/main/kotlin/dev/omalauncher/ui/home/GooseClayMachine.kt` (или чистый файл состояния/watchdog для JVM-тестируемости).
- Тесты: `app/src/test/kotlin/dev/omalauncher/ui/home/GooseClayMachineTest.kt` (и/или новый unit-тест).
- Совместимость: настройки `style.toml` (`agent.mascot-3d`), форматы данных, OWL, `ManagedFiles`, разрешения `foss`/`play` и UI-строки не меняются; существующие установки обновляются без миграций.
- Границы: логика 2D-матрицы (`GooseKingFrames`), 3D→2D частиц (`GooseThanosDust`) и раскладки главного экрана не затрагивается.
