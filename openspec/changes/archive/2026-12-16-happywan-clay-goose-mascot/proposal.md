# Proposal

## Why

Сейчас 3D-режим маскота Гуся Петра (`Style.MASCOT_3D = true`) рисуется процедурными вокселями в `Goose3D.kt`, которые выглядят угловато и заметно уступают живому стоп-моушн-персонажу. Готовый набор из 12 спрайтшитов HappyWan (`12 fps RGBA WebP`) даёт кинематографичного пластилинового Петра в стиле Aardman: чёткая крупная рожа в плитке `78dp` и `168dp`, нейтральная поза «крылья вниз», плавные переходы между реакциями без платных парных клипов и зрелищные переходы `2D ↔ 3D`.

## What Changes

- Поставить в `app/src/main/assets/goose/` 12 оптимизированных WebP-спрайтшитов HappyWan (`~5.86 МБ` суммарно): 2 полноэкранных перехода (`V1` `2D→3D`, `V4` `3D→2D`), 2 портальных клипа плитки (`V2` вход, `V3` выход), базовый `S00` Idle и 7 реакций (`R01` код, `R02` лупа, `R03` размышление, `R04` наушники/голос, `R05` готово/конфетти, `R06` кофе/ошибка, `R07` сон), привязанных к единому якорному кадру `#00_neutral` («крылья вниз»).
- Добавить декларативный каталог клипов (`GooseClayCatalog.kt`), асинхронный декодер с LRU-кэшем (`GooseClayAtlas.kt`), чистую тестируемую state-machine переходов (`GooseClayMachine.kt`) и рендер-слой (`GooseClayRenderer.kt`).
- Заменить в `GooseKingMatrix.kt` воксельный 3D-рендер плитки (`is3d && !mini`) на `GooseClayMachine` с бесплатными плавными переходами `A → B` (`Intro → Loop → Outro`, ускоренный `Outro 2.2×` + `Overlap-Crossfade`, `Reverse-Intro` при ранней отмене, `Aardman Pop`, реактивный `audioLevel` для `VoiceScreen 168dp` и мягкий параллакс от `gazeProvider`).
- Обновить переходы `2D → 3D` и `3D → 2D` в `AgentDeckView.kt` и `GooseKingMatrix.kt`:
  - `2D → 3D`: вылет цельного `24×24` LED-гуся из `78dp` в точку входа `V1 HappyWan` (разворот `2D→3D` + прыжковая вертушка Брюса Ли боком с хаптиком на `f_035..f_038` + портал Таноса) → `V2` в `78dp` → `S00 Idle`.
  - `3D → 2D`: `V3` в `78dp` → `V4 HappyWan` (выход сбоку, 6 камней на тыльной стороне Перчатки, `✨ ЩЕЛК!` + 2 кольца + хаптик на `f_038`, постепенная золотая пыль строго внутри кадра) → 125 нативных `ThanosAssemblyPixel` собирают `24×24` LED в `78dp`, с поддержкой `RewindSnap` в обратную сторону.
- Сохранить без изменений 2D LED-режим (`GooseKingFrames.kt`), все локализованные строки (`R.string.goose_snap_word`, цитаты пасхалок) и существующие контракты `Goose3D.kt` / `GooseChatFlight.kt` / `GooseSnapPortal.kt` для обратной совместимости и безопасного фоллбэка.

### Границы изменения

- Входит: `app/src/main/assets/goose/`, новые `GooseClay*.kt`, точечная интеграция в `GooseKingMatrix.kt` и `AgentDeckView.kt`, JVM unit-тесты `GooseClayMachineTest.kt`.
- Не входит: удаление `Goose3D.kt` и старых тестов (`GooseChatFlightTest`, `GoosePawMemoryTest`, `AgentDeckRoutingTest`), изменение 2D-матрицы, правка `owl/`, манифестов, разрешений или строковых ресурсов, а также любые чужие незакоммиченные файлы в `git status`.

## Capabilities

### New Capabilities
- `clay-goose-mascot`: рендеринг 3D-маскота Гуся Петра через 12 fps RGBA WebP-спрайтшиты, хабовый автомат плавных переходов реакций, синхронизированные переходы `2D ↔ 3D` с нативной `24×24` LED-матрицей и управление памятью атласов.

### Modified Capabilities
<!-- Существующие спеки в openspec/specs/ не описывают 3D-рендер маскота и не требуют изменений -->

## Impact

- Затронутые файлы: `app/src/main/assets/goose/*.webp` (новые), `app/src/main/kotlin/dev/omalauncher/ui/home/GooseClay*.kt` (новые), `GooseKingMatrix.kt`, `AgentDeckView.kt`, `app/src/test/kotlin/dev/omalauncher/ui/home/GooseClayMachineTest.kt` (новый).
- Оба варианта сборки (`foss` и `play`) получают одинаковый набор ассетов и логику, без новых зависимостей, разрешений или изменений `Style` / миграций данных (`Style.MASCOT_3D` остаётся прежним).
- Вес APK вырастет примерно на `~5.86 МБ`; пик RAM ограничен LRU-кэшем (`~19–28 МБ` в работе, `~38 МБ` на 5 секунд перехода `2D↔3D`, `0 МБ` при выключенном 3D или скрытом экране).
