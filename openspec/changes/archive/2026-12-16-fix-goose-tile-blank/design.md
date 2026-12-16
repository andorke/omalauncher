# Design

## Context

См. `proposal.md` — в 3D-режиме маскота плитка `GooseKingMatrix` (`78dp` в `AgentDeckView`, `168dp` в `VoiceScreen`) целиком полагается на `GooseClayTileVideo` (`TextureView` + `ClayGlPipeline` + два `MediaPlayer` в `GooseClayGlVideo.kt`) и отключает резервный `Canvas` (`GooseKingMatrix.kt:738`) по одному флагу `!clayVideoFailed`. Любое из пяти выявленных нарушений жизненного цикла (разрушение общего `EGL_DEFAULT_DISPLAY`, гонка `onSurfaceTextureDestroyed`, стирание кадра в `(0f, 0f)` при `active = false`, залипание `locked = true` в `agentMotionPolicy()` или тихое зависание `MediaPlayer` без первого кадра) оставляет плитку пустой тёмной сеткой без фоллбэка.

Ограничения проекта (`AGENTS.md`):
- Нулевой бюджет комментариев в изменённых и новых Kotlin-файлах (`CommentPolicyTest`).
- Сохранение плавных 60 fps без покадровых рекомпозиций ленты `AgentDeck`.
- Единый код для `foss` и `play` сборок, без новых разрешений, строк UI или миграций данных.

## Goals / Non-Goals

**Goals:**
- Исключить саму возможность появления пустой 3D-плитки за счёт структурного разделения: резервный 3D-`Canvas` скрывается только тогда, когда видеослой подтвердил вывод реального кадра (`clayFrameReady == true`).
- Устранить первопричины потери изображения: гонки EGL/SurfaceTexture, залипание `agentMotionPolicy()`, стирание кадра на паузе и тихие зависания `ClayTileVideoController`.
- Вынести чистую логику политик (условие скрытия `Canvas`, таймаут-watchdog, восстановление слота и перепроверку блокировки) так, чтобы все сценарии проверялись быстрыми JVM unit-тестами.

**Non-Goals:**
- Замена `MediaPlayer` + `TextureView` на `ExoPlayer`/`Media3` или программный декодер WebP (текущий аппаратный тракт даёт 60 fps на устройстве и не требует новой зависимости).
- Изменение хореографии `2D ↔ 3D`, частиц `GooseThanosDust` или 2D-матрицы `GooseKingFrames`.

## Decisions

### 1. Безопасный EGL и синхронизированный `SurfaceTexture` teardown (`GooseClayGlVideo.kt`)
- **Решение:** В `ClayGlPipeline.release()` удалить `EGL14.eglTerminate(eglDisplay)` (оставить `eglMakeCurrent(NO_SURFACE, NO_CONTEXT)`, `eglDestroySurface`, `eglDestroyContext` и `EGL14.eglReleaseThread()`). В `ClayGlPipeline.draw()` возвращать `Boolean` по результату `EGL14.eglSwapBuffers(eglDisplay, eglSurface)` (проверяя `EGL14.eglGetError()`). В `onSurfaceTextureDestroyed(surface)` в обоих контроллерах (`ClayTileVideoController` и `ClayStageVideoController`) возвращать `false`, сохранять владение `SurfaceTexture` и вызывать `surface.release()` на `glHandler` строго после `pipeline.release()`.
- **Почему:** `EGL_DEFAULT_DISPLAY` разделяется всеми EGL-клиентами процесса; его терминация при закрытии `GooseClayStageVideo` в конце `2D → 3D` нарушает контекст `ClayTileVideoController`. Возврат `false` из `onSurfaceTextureDestroyed` — штатный Android-паттерн для выделенного GL-потока, полностью устраняющий гонку между уничтожением `BufferQueue` на UI-потоке и `eglSwapBuffers`/`eglDestroySurface` на `glThread`.
- **Альтернатива:** Синхронное ожидание `CountDownLatch` на UI-потоке внутри `onSurfaceTextureDestroyed` — отклонено, т.к. блокировка UI-потока при остановке `MediaPlayer` способна вызывать jank/ANR.

### 2. Сохранение последнего кадра на паузе + явный сигнал `onFrameReady` (`GooseClayGlVideo.kt`, `GooseKingMatrix.kt`)
- **Решение:**
  1. При `active = false` в `ClayTileVideoController` освобождать оба `MediaPlayer` (ноль фонового CPU/GPU), но **не** перерисовывать поверхность в `(0f, 0f)` — последний валидный кадр глиняного гуся остаётся на поверхности `TextureView` до возобновления или уничтожения поверхности.
  2. Добавить callback `onFrameReady: (Boolean) -> Unit` в `GooseClayTileVideo`: становится `true` только после успешного `pipe.draw(...)` с реальным декодированным кадром (`a0 > 0.004f || a1 > 0.004f`) и сбрасывается в `false` при `onSurfaceTextureDestroyed`, ошибке EGL или отказе декодера.
  3. В `GooseKingMatrix` выделить чистую функцию принятия решения (тестируемую на JVM), по которой резервный 3D-`Canvas` рисуется всегда, пока `!clayFrameReady || clayVideoFailed`, а сам `GooseClayTileVideo` держит `alpha = 0f` до `clayFrameReady == true` (и во время `hideForLedFlight` / `hideForAssembly`).
- **Почему:** При обычном сворачивании/возврате (`SurfaceTexture` сохраняется) пользователь сразу видит последний кадр глиняного гуся без мигания и без пустого квадрата; при холодном старте, пересоздании `SurfaceTexture` или сбое декодера под прозрачным видеослоем виден 3D-гусь из `Canvas`.
- **Альтернатива:** Декодировать статичный PNG-первый-кадр для каждого клипа на диске — отклонено как лишнее дублирование ассетов; существующий `drawGoose3D` уже даёт мгновенный резервный 3D-рендер с нулевой задержкой.

### 3. Устранение залипания `agentMotionPolicy()` после разблокировки (`GooseKingMatrix.kt`)
- **Решение:** В `agentMotionPolicy()` добавить наблюдение `LocalWindowInfo.current.isWindowFocused` (перечитывать `power.isInteractive` и `keyguard.isKeyguardLocked` при каждом переходе фокуса) и `LaunchedEffect(started, obscured, interactive, locked)`: если `started && !obscured && interactive && locked`, опрашивать `keyguard.isKeyguardLocked` раз в `200ms` до `4s` пока блокировка не снимется.
- **Почему:** На Android 14–17 (Pixel 10 Pro, разблокировка лицом/отпечатком) `ON_RESUME` часто приходит за 100–250 мс до фактического снятия `isKeyguardLocked`, а `ACTION_USER_PRESENT` не гарантирует синхронность. Фокус окна (`isWindowFocused`) + короткий ограниченный опрос гарантируют выход из `locked = true` без фонового расхода батареи.

### 4. Самовосстановление конечного автомата и watchdog первого кадра (`GooseClayGlVideo.kt`, `GooseClayMachine.kt`)
- **Решение:**
  1. Вынести чистую логику решений watchdog/восстановления (`ClayTileWatchdogState` / helper-функции в `GooseClayMachine.kt` или новом файле `GooseClayRecovery.kt`), чтобы тестировать на JVM без Android-фреймворка.
  2. В `ClayTileVideoController`:
     - При `portalClip != prevPortal` и выходе из портала (`portalClip == null`): если `slots[activeSlot].player == null || !slots[activeSlot].hasFrame || !prevActive`, выполнять `startImmediate(desiredTarget)` вместо кроссфейда с пустым слотом.
     - В `beginCrossfadeTo`: если активный слот пуст (`!cur.hasFrame`), немедленно запускать целевой клип (`startImmediate(next)`).
     - В `onTick`: если `desiredActive && desiredPortal == null && cur.player == null && !crossfading`, запускать `startImmediate(desiredTarget)`.
     - Если `S00_IDLE` получил `completed == true`, перезапускать его (`seekTo(0)` + `start()`, либо `startImmediate(S00_IDLE)`).
     - Если слот открыт (`!prewarmOnly`) и `hasFrame == false` дольше `900ms` — 1 автоматический перезапуск `MediaPlayer`; если через следующие `900ms` кадра всё ещё нет (или кроссфейд ждёт `incoming.hasFrame` дольше `1200ms`, или `eglSwapBuffers` вернул ошибку) — перевод на `onFailedMain` (`clayVideoFailed = true`) и сброс `onFrameReady(false)`.
     - При возврате `visible` из `false → true`, если ранее случился временный `clayVideoFailed` (например, камера заняла аппаратный декодер), разрешить 1 повторную попытку восстановления видео (при этом `Canvas` остаётся видимым до `clayFrameReady == true`, так что пользователь не видит ни мигания, ни пустого квадрата).

## Risks / Trade-offs

- [Риск: задержка `onSurfaceTextureDestroyed` при возврате `false` на редких драйверах] → Митигация: `glHandler` сразу снимает `tickRunnable`, освобождает `MediaPlayer` и `ClayGlPipeline`, затем вызывает `surface.release()` в `runCatching`; отдельный `glThread` не заблокирован тяжёлыми операциями, поэтому освобождение занимает единицы миллисекунд.
- [Риск: короткое появление воксельного 3D-гуся при первом холодном открытии до кадра 0 (~80–150 мс)] → Митигация: это строго лучше пустого чёрного квадрата; при обычных сворачиваниях/разблокировках последний глиняный кадр сохраняется на поверхности `TextureView`, поэтому воксельный фоллбэк вообще не появляется.
- [Риск: циклический retry при постоянно сломанном декодере] → Митигация: лимит `1` retry на запуск клипа + не более `1` авто-восстановления на переход `visible: false → true` (с ограничением общего числа попыток на жизненный цикл композиции), после чего стабильно остаётся резервный 3D-рендер.

## Migration Plan

Миграция данных, `ManagedFiles`, `rootfs` или языка OWL не требуется. Изменения затрагивают только runtime-рендер плитки и политику видимости; откат — стандартный `git revert` коммита.
