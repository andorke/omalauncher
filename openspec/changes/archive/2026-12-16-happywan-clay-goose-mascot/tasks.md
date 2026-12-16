# Tasks

## 1. Подготовка чистого worktree и ассетов HappyWan

- [x] 1.1 Создать изолированный git worktree от актуального `main` (`6e86f62b`), перенести туда `openspec/changes/happywan-clay-goose-mascot/` и скопировать `app/src/main/jniLibs/` и `local.properties` (проверка: `git status` чистый, `ls app/src/main/jniLibs/` и `local.properties` на месте)
- [x] 1.2 Скопировать все 12 готовых WebP-спрайтшитов HappyWan (`sheet_s00.webp`, `sheet_r01.webp`..`sheet_r07.webp`, `sheet_v1.webp`..`sheet_v4.webp`) из `research/goose-aardman-pack-neutral/sheets/` в `app/src/main/assets/goose/` и проверить их целостность и суммарный вес `~5.86 МБ` (проверка: все 12 файлов открываются без ошибок, ожидаемые размеры сетки `1792×1344` и `2880×1728`)

## 2. Каталог клипов, автомат переходов и unit-тесты

- [x] 2.1 Реализовать `GooseClayCatalog.kt` (`@Immutable` спецификации всех 12 клипов, границы `introEnd` / `loopStart..loopEnd` / `outroStart`, опорные кадры `V1`/`V4`, полный маппинг всех 17 `Goose3DWorkScene` и 10 `GooseEasterEgg`) и покрыть полноту маппинга тестом в `GooseClayMachineTest.kt` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*'`)
- [x] 2.2 Реализовать чистую state-machine `GooseClayMachine.kt` (`INTRO`, `LOOP`/пинг-понг, `ONESHOT`, `REVERSE_INTRO`, ускоренный `OUTRO 2.2×` + `Overlap-Crossfade`, `Aardman Pop`, модуляция `audioLevel`, таймлайн `2D→3D` и `3D→2D` + `RewindSnap`) и добавить JVM unit-тесты всех веток переходов и прерываний в `GooseClayMachineTest.kt` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*'`)

## 3. Асинхронный LRU-кэш атласов и рендер-слой

- [x] 3.1 Реализовать `GooseClayAtlas.kt` (фоновое декодирование `assets/goose/*.webp` на `Dispatchers.IO`, закрепление `S00_IDLE` при `is3d && exposed`, LRU на 2 реакционных/портальных атласа, транзиентный слот для `V1`/`V4` с выгрузкой через `3 с`, безопасный возврат `null` при ошибке декодирования и очистка при скрытии экрана) и проверить работу LRU/выгрузки в `GooseClayMachineTest.kt` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*GooseClayMachineTest*'`)
- [x] 3.2 Реализовать `GooseClayOverlay.kt` (безаллокационная отрисовка тайла `drawGooseClayTile` с параллаксом `gaze` и пульсом `audioLevel`, полноэкранный `2D→3D` `drawGooseClayTo3dOverlay` с вылетом цельного `24×24` LED-гуся + `V1` + ударными дугами, полноэкранный `3D→2D` `drawGooseClayTo2dOverlay` с `V4` + ударными кольцами на Перчатке справа + 125 `ThanosAssemblyPixel` из внутрикадровой пыли в `snapSquareBounds`) и проверить компиляцию и `CommentPolicyTest` / `HardcodedTextTest` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*CommentPolicyTest*' --tests '*HardcodedTextTest*'`)

## 4. Интеграция в GooseKingMatrix и AgentDeckView (без рекомпозиций ленты)

- [x] 4.1 Подключить `GooseClayMachine` и `GooseClayAtlas` в `GooseKingMatrix.kt` для ветки `is3d && !mini` (`78dp` в `AgentDeckView` и `168dp` в `VoiceScreen`), сохранив 2D-матрицу, `reducedMotion`/отключённые анимации, тап-пасхалки `GooseEasterEgg`, фоллбэк на `Goose3D` при недоступном атласе и остановку тикера при `exposed = false` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*Goose*' --tests '*AgentDeckRoutingTest*'`)
- [x] 4.2 Подключить полноэкранные переходы `V1` (`2D→3D` в `Canvas zIndex 2.5f` через `GooseProjection`) и `V3+V4` (`3D→2D` + `RewindSnap` в `snapActive zIndex 5.5f` с родными `R.string.goose_snap_word`, цитатой и учётом `imeOverlapPx`) в `AgentDeckView.kt` с чтением кадрового состояния строго внутри `DrawScope` / `graphicsLayer` (проверка: `./gradlew :app:testFossDebugUnitTest --tests '*DeckFeedStabilityTest*' --tests '*GooseChatFlightTest*'`)

## 5. Полная верификация по AGENTS.md

- [x] 5.1 Прогнать полный набор тестов и проверок проекта из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar` и `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug` (проверка: все задачи завершаются с кодом 0, `CommentPolicyTest` и `HardcodedTextTest` зелёные, `play-permissions.txt` не нарушен)
- [x] 5.2 Проверить `git status` и `git diff` в worktree: ни один посторонний файл не изменён, старые контракты `Goose3D` / `GooseChatFlight` / `GooseSnapPortal` сохранены

## Workflow follow-up

- После ревью и проверки сборки на устройстве (по отдельной команде пользователя) синхронизировать delta-спеку и заархивировать change.
