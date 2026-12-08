# Tasks

## 1. Модель страниц, формат `layout.toml` и порядок страниц

- [x] 1.1 Обновить `HomeItems.homeItemsByPage` (сохранять пустую страницу `1` при наличии не-face плиток на `page <= 0`) и `WidgetEngine` (запускать стартовую нормализацию только когда `1 !in pages`; в `arrangePages` привязывать нумерацию к якорю страницы `1`, чтобы удаление и перестановка страниц в `PagesScreen` сохраняли статус главной). Добавить модульные тесты в `NativeWidgetLayoutTest` и новый тест порядка/удаления страниц и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*NativeWidgetLayoutTest*' --tests '*PageOrderTest*'`.
- [x] 1.2 Обновить `HomeFile` (`VERSION = 3`, опциональный ключ `home = true` в `[[page]]`, сохранение пустых `tiles = []` для `version >= 2`, валидация типа и дубликатов `home`, обновлённый `HomeFile.numbers` и комментарий `HEADER`) и `HomeStore.snapshot` (записывать `home = true` на странице `1` при наличии не-face страниц слева). Добавить кейсы round-trip v3 с левой страницей плиток, пустой страницей `1`, `[cover]`/`[unfolded]`, ошибок `home` и совместимости v1/v2 в `HomeFileTest` и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*HomeFileTest*'`.
- [x] 1.3 Обновить управляемую документацию агентов `app/src/main/assets/widgets/docs/home.md` и `app/src/main/assets/widgets/docs/faces.md` (левая страница сетки, `home = true` в `layout.toml`, поведение `home.empty-page-left` и полноэкранных `face`) и убедиться, что файлы модуля `owl/` и `Compiler.LEVEL` не изменены.

## 2. Размещение Android-виджетов на левой странице сетки

- [x] 2.1 Обновить `NativeWidgetHost.place` (исключать только страницы с фактическим `face`, убрав `page <= 0`) и `NativeWidgetSizing.nativeWidgetPlacement` (проверять `source` даже для пустой левой страницы `0`, затем страницы `> source`, затем новую страницу в конце; пропускать страницы с `face`). Добавить в `NativeWidgetSizingTest` сценарии размещения на пустой и частично занятой странице `0`, переполнения страницы `0` на `1`/`2` и пропуска `face` на `0`, затем проверить через `./gradlew :app:testFossDebugUnitTest --tests '*NativeWidgetSizingTest*'`.

## 3. Пейджер, сетка и UI левого экрана

- [x] 3.1 Обновить `Home.kt`: определять `full(page)` только по `faceOn(page) != null`, убрать ограничение `it >= 1` при вычислении `state.currentPage`, обновить `pagerPages` (добавлять пустую левую страницу при `pages.first() > FACE_PAGE || firstIsFace`, не создавая лишнюю `-1` после появления плиток на `0`) и `slotsOf` (не объединять `page <= 0` со страницей `>= 1` в режиме `per == 2`). Обновить и расширить `PagerPagesTest` (включая `slotsOf` и `barShift`) и проверить через `./gradlew :app:testFossDebugUnitTest --tests '*PagerPagesTest*'`.
- [x] 3.2 Обновить `HomeGrid.kt` (в `TiledPage` оставить чистое пустое состояние для `page <= 0` без `feed`/`invite` и показывать `home_drop_here` при переносе; в `updateCarry` запрещать перенос только при конфликте с фактическим `face` на странице), а также `HomeMenu.kt` и `WidgetPrompts.kt` (передача контекста левой страницы при создании OWL-виджета агентом). Проверить компиляцию и юнит-тесты через `./gradlew :app:testFossDebugUnitTest`.
- [x] 3.3 Обновить описание `Style.EMPTY_PAGE_LEFT` в `Style.kt`, обновить строку `pages_intro` и удалить неиспользуемые `home_face_invite_*` и `home_drop_face_only` во всех 15 локалях (`res/values` и `res/values-{ar,de,es,fa,fr,in,it,ja,pt,ru,tr,uk,vi,zh}`). Проверить `StyleTest`, `HardcodedTextTest`, `CommentPolicyTest` (снизить `comment-baseline.txt`, если удалены комментарии) и lint через `./gradlew :app:testFossDebugUnitTest --tests '*StyleTest*' --tests '*HardcodedTextTest*' --tests '*CommentPolicyTest*' :app:lintFossDebug :app:lintPlayDebug`.

## 4. Интеграционная проверка

- [x] 4.1 Выполнить полный набор применимых проверок из `AGENTS.md`: `./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar` и `./gradlew :app:assembleFossDebug :app:lintFossDebug :app:lintPlayDebug`; убедиться в успешном завершении всех задач, отсутствии изменений в `app/play-permissions.txt` и сохранности посторонних правок в рабочем дереве.
