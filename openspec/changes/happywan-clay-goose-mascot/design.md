# Design

## Context

См. `proposal.md` (раздел **Why**) для мотивации и `specs/clay-goose-mascot/spec.md` для контракта поведения.

Текущее состояние кода на актуальном `main` (`6e86f62b`, включая `d9349be3` — `agent-deck-feed-stability`):
- `minSdk = 29`, `targetSdk = 37` — нативное декодирование RGBA WebP через `BitmapFactory` доступно на всех целевых устройствах без сторонних библиотек.
- Единственные точки рендеринга маскота — `GooseKingMatrix` (`GooseKingMatrix.kt`), вызываемая из `AgentDeckView.kt` (`78dp` + полноэкранные слои `zIndex 1.5f / 2.5f / 5.5f`) и `VoiceScreen.kt` (`168dp`, с `audioLevel`).
- После `d9349be3` в `AgentDeckView.kt` действует строгий инвариант стабильности ленты: кадровые тикеры (`snapElapsedState`, `stageDim`) читаются только внутри `Canvas`/`DrawScope` и `graphicsLayer`, чтобы не вызывать рекомпозиции `AgentTabFeed`.
- Существующие JVM-тесты (`AgentDeckRoutingTest`, `GooseChatFlightTest`, `GoosePawMemoryTest`) напрямую проверяют `resolveGoose3DWorkScene`, `GOOSE_CHAT_LIFT_MS`, `gooseSnapPortalPose` и `Goose3DModel.voxels`.
- В `app/src/main/res/values*/strings_agent_deck.xml` уже присутствуют локализованные строки `R.string.goose_snap_word`, цитата Таноса и 10 цитат `GooseEasterEgg` — новые строковые ресурсы не требуются.
- Данные пользователя, `Style.MASCOT_3D`, `layout.toml`, rootfs и OWL не меняются — миграция существующих установок не нужна.

## Goals / Non-Goals

**Goals:**
- Заменить визуальный 3D-рендер маскота и переходы `2D ↔ 3D` на 12 готовых спрайтшитов HappyWan (`12 fps RGBA WebP`, `~5.86 МБ` в `app/src/main/assets/goose/`).
- Обеспечить плавные бесплатные переходы `A → B` между любыми реакциями через единый якорь `#00_neutral` («крылья вниз») и 3-фазный покадровый автомат `GooseClayMachine`.
- Сохранить нулевые покадровые рекомпозиции `AgentDeckView` и `AgentTabFeed`, ограничить пик RAM жёстким LRU-бюджетом и оставить безопасный фоллбэк на существующий рендер.
- Покрыть чистую логику переходов, прерываний и таймингов `2D ↔ 3D` JVM unit-тестами `GooseClayMachineTest.kt`, сохранив зелёными все существующие тесты, `CommentPolicyTest`, `HardcodedTextTest` и lint для `foss` и `play`.

**Non-Goals:**
- Удалять `Goose3D.kt`, `GooseKickRig.kt` или ломать существующие константы и тесты `GooseChatFlightTest` / `GoosePawMemoryTest` / `AgentDeckRoutingTest`.
- Менять 2D LED-матрицу (`GooseKingFrames.kt`), `owl/`, манифесты или добавлять внешние зависимости для медиа/видео.
- Устанавливать APK на устройство или трогать чужие незакоммиченные изменения в рабочем дереве.

## Decisions

### 1. WebP-спрайтшиты в `assets/goose/` вместо `AnimatedImageDrawable` или `MediaCodec`/MP4

- **Выбор:** хранить 12 клипов как плоские RGBA WebP-спрайтшиты (`8×6` = 48 кадров `224×224` для плитки и `10×6` = 60 кадров `288×288` для `V1`/`V4`), декодируемые в `ImageBitmap` и рисуемые через `DrawScope.drawImage(srcOffset, srcSize, dstOffset, dstSize)`.
- **Почему:** `AnimatedImageDrawable` не поддерживает произвольный доступ к кадру, обратное воспроизведение (`Reverse-Intro`, `RewindSnap`), пинг-понг средней петли `loopStart..loopEnd`, ускорение `Outro 2.2×` и 2-кадровый `Overlap-Crossfade` двух клипов. `MediaCodec` не поддерживает прозрачный альфа-канал в H.264/HEVC и добавляет задержку запуска декодера. Спрайтшит даёт `<0.3 мс`/кадр в Compose `Canvas`, единый формат для `foss`/`play` и вес `5.86 МБ` за весь пак.
- **Альтернативы:** отдельные PNG-кадры (в 4–6× тяжелее в APK и сотни IO-открытий), `AnimatedImageDrawable` (ломает плавные переходы и `RewindSnap`).

### 2. Архитектура 4 новых модулей в `dev.omalauncher.ui.home`

1. **`GooseClayCatalog.kt`** — immutable-реестр `GooseClayClipId` (`S00_IDLE`, `R01_CODE`, `R02_SEARCH`, `R03_THINK`, `R04_VOICE`, `R05_DONE`, `R06_ERROR`, `R07_SLEEP`, `V2_IN`, `V3_OUT`, `V1_TO3D`, `V4_TO2D`) с параметрами сетки (`cols`, `cellSize`, `frames`, `fps = 12f`), точными границами фаз (`introEnd`, `loopStart`, `loopEnd`, `outroStart`, `pingPong`, `kind`), опорными кадрами событий (`V1` хаптик `f_035..f_038`, `V4` щелчок `f_038` / старт пыли `f_041`) и детерминированным маппингом:
   - всех 17 `Goose3DWorkScene` → `GooseClayClipId` (`Idle → S00`, `CodeLaptop/BuildFlask/WidgetGear/PlanBoard → R01`, `SearchLens/WebGlobe/Calendar → R02`, `ThinkOrbit/AskQuestion/ChatBubble/SubtaskMiniGoose → R03`, `VoiceEq → R04`, `DoneConfetti → R05`, `ErrorSmoke/DeleteShred → R06`, `SleepZzz → R07`);
   - всех 10 `GooseEasterEgg` → подходящая короткая реакция при тапе в 3D.
2. **`GooseClayAtlas.kt`** — потокобезопасный кэш декодированных `ImageBitmap` на `Dispatchers.IO`:
   - `S00_IDLE` закреплён, пока `is3d && exposed` (`~9.6 МБ` ARGB_8888);
   - LRU-кэш максимум на **2 реакционных/портальных атласа** (`~19.2 МБ`), чтобы при `Overlap-Crossfade` оба клипа `A` и `B` одновременно лежали в памяти без вытеснения друг друга;
   - отдельный транзиентный слот для полноэкранных `V1_TO3D` / `V4_TO2D` (`~19.9 МБ`), автоматически очищаемый через `3_000 мс` после завершения перехода;
   - полная очистка неактивных слотов при `exposed = false` или выключении 3D.
3. **`GooseClayMachine.kt`** — чистый Kotlin без Android-зависимостей (тестируется на JVM), реализующий:
   - фазы `INTRO`, `LOOP` (пинг-понг для `R01..R04`, `R07`, круговая петля для `S00`), `ONESHOT` (`R05`, `R06`, `V2`, `V3`), `REVERSE_INTRO`, `OUTRO`;
   - переходы `A → B` через хаб `#00_neutral`:
     - из `S00` → прямой `180 мс` кроссфейд в `B.INTRO`;
     - из `INTRO` (`frame <= introEnd`) → `REVERSE_INTRO` на `2.1×`, перекрытие последних `3` кадров с `B.INTRO`;
     - из `LOOP` → прыжок в `outroStart` и ускоренный `OUTRO` на `2.2×`, на последних `3.5` кадрах включается `Overlap-Crossfade` с `B.INTRO` + `Aardman Pop` (`200 мс`, `scaleX/Y ±4.5%`, `rot ±1.8°`);
   - выдачу неизменяемого снимка `GooseClayDrawState(primaryClip, primaryFrame, primaryAlpha, overlayClip, overlayFrame, overlayAlpha, scaleX, scaleY, rotationDeg)`.
4. **`GooseClayOverlay.kt`** — чистая отрисовка в `DrawScope` без аллокаций на кадр:
   - тайловый рендер (`drawGooseClayTile`) с параллаксом от `gaze` (`±2.5dp`), реактивным пульсом от `audioLevel` для `R04_VOICE` и обводкой плитки под цвет активного состояния;
   - полноэкранный `2D → 3D` (`drawGooseClayTo3dOverlay`): `0..540 мс` полёт цельного `24×24` LED-гуся из `tileBounds` в верхнюю точку входа `V1` с лёгким разворотом `cos(fly * 0.55f)` → `420..5420 мс` `V1_TO3D` по центру видимой области с ударными дугами и хаптиком на `f_035..f_038` → `4950..8250 мс` `V2_IN` внутри плитки `78dp` (с обрезкой первых 5 пустых кадров для мгновенного раскрытия портала);
   - полноэкранный `3D → 2D` (`drawGooseClayTo2dOverlay`): `0..3150 мс` `V3_OUT` в плитке `78dp` → `2350..7350 мс` `V4_TO2D` в видимом центре с учётом `imeOverlapPx`, на `5433 мс` (`f_038`) золотое и фиолетовое ударные кольца + бейдж `R.string.goose_snap_word` ровно на Перчатке справа (`+42dp/-12dp` относительно центра спрайта), на `5760..7900 мс` 125 `ThanosAssemblyPixel` стартуют прямо из внутрикадрового облака золотой пыли и приземляются в актуальный `snapSquareBounds`.

### 3. Состояние переходов без лишних рекомпозиций (`d9349be3`)

- В `GooseProjection` добавляются примитивные `MutableFloatState` / `MutableState` (`clayTo3dElapsedMs`, `clayTo3dActive`), читаемые **только** внутри `Canvas(zIndex 1.5f / 2.5f)` и `GooseKingMatrix.drawWithCache`.
- Для `3D → 2D` переиспользуется существующий цикл `snapActive` / `snapElapsedState` / `snapRewinding` в `AgentDeckView.kt` с обновлением длительности активного прогона под `GOOSE_CLAY_TO2D_DURATION_SEC = 7.9f` и контакта щелчка `GOOSE_CLAY_TO2D_SNAP_SEC = 5.433f` (при этом старые константы `GOOSE_SNAP_SCENE_*` и `GOOSE_CHAT_LIFT_MS` в `GooseSnapPortal.kt` / `GooseChatFlight.kt` не меняются, чтобы старые тесты остались 100% зелёными!).
- При `snapRewinding = true` `snapElapsedState` мотается назад к `0f` с ускорением `3.5×`, поэтому `V4_TO2D` и `V3_OUT` физически проигрываются задом наперёд (пыль собирается в Петра → Пётр улетает обратно в `78dp`) — бесплатно за счёт покадровой выборки из спрайтшита.

### 4. Соответствие правилам репозитория

- Все новые `.kt` файлы пишутся без пояснительных комментариев (`CommentPolicyTest` не позволяет повышать baseline) и без строковых литералов в UI (`HardcodedTextTest`).
- Никаких `inline` кросс-модульных функций; `owl/` не затрагивается.
- Проверить `app/compose-stability.conf` — новые классы состояния (`GooseClayClipSpec`, `GooseClayDrawState`) помечаются `@Immutable`, чтобы Compose-компилятор гарантировал skippability.

## Risks / Trade-offs

- **[Увеличение размера APK на ~5.86 МБ]** → Приемлемо для 12 полноценных RGBA-роликов; при необходимости можно дополнительно пережать `V4` (`1.32 МБ`) и `V1` (`0.84 МБ`) до `quality=72` (~`-0.8 МБ`) без изменения кода.
- **[Задержка первого декодирования `V1`/`V4` на медленных устройствах (~35–80 мс)]** → Предзагружаем `V1`/`V4` на `Dispatchers.IO` с таймаутом ожидания `250 мс` перед стартом кадра `0`; если декодирование не успело или файл повреждён, автоматически срабатывает фоллбэк на существующий рендер без падения.
- **[Пик RAM ~38 МБ во время 5-секундного перехода `2D ↔ 3D`]** → Транзиентные `V1`/`V4` принудительно освобождаются через `3 с` после перехода, LRU тайловых реакций ограничен 2 слотами, при уходе с экрана кэш сбрасывается.
- **[Конфликт с незакоммиченными чужими правками на `main`]** → Реализация (`apply`) будет выполняться в отдельном чистом git worktree, созданном от актуального коммита `main` (`6e86f62b`), с переносом `openspec/changes/happywan-clay-goose-mascot/` и копированием `app/src/main/jniLibs/` + `local.properties` согласно `AGENTS.md`.

## Migration Plan

1. Миграций сохранённых данных и rootfs не требуется (`Style.MASCOT_3D` сохраняет прежний формат и значение по умолчанию).
2. Откат сводится к удалению `assets/goose/` и возврату ветки рендера в `GooseKingMatrix.kt` / `AgentDeckView.kt` к сохраняемому `Goose3D.kt`.
