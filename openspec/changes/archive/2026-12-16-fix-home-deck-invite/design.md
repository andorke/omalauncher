# Design

## Context

В `HomeGrid.kt` на каждой странице, где активна панель агента в режиме `Split` (`isDeckHere == true`), `TiledPage` рисуется под `deckSlot` внутри одного `Box`. Внутри `TiledPage` при отсутствии плиток сетки проверялось:

```kotlin
if (items.none { it.key != carried }) {
    if (carried != null) {
        ...
    } else if (page > FACE_PAGE && (LauncherStyle.emptyPageRight || page == 1)) {
        invite()
    }
}
```

Так как `TiledPage` не знал о наличии `AgentDeck`, на пустой странице `1` всегда вызывался `invite()` (`PageInvite`), центрируемый на весь `fillMaxSize()` позади `AgentDeckView`.

## Goals / Non-Goals

**Goals:**
- Гарантировать отсутствие `PageInvite` на странице с активным `AgentDeck` (`isDeckHere == true`).
- Сохранить прежнее поведение `PageInvite` для главной страницы без `AgentDeck`, пустой правой страницы (при `emptyPageRight`) и чистого пустого состояния левой страницы (`page <= FACE_PAGE`).
- Сделать условие показа приглашения проверяемым обычным JVM юнит-тестом без Compose UI-раннера.

**Non-Goals:**
- Не менять `HomeStore`, `HomeFile` и формат `layout.toml` v3.
- Не менять язык OWL, `Compiler.LEVEL`, переводы или ресурсы.
- Не трогать поведение перетаскивания (`home_drop_here`) и геометрию `deckGrid`.

## Decisions

1. **Чистая функция `shouldShowPageInvite` в `HomeGrid.kt`:**
   `internal fun shouldShowPageInvite(page: Int, hasVisibleItems: Boolean, carrying: Boolean, emptyPageRight: Boolean, deckHere: Boolean): Boolean`
   Возвращает `!hasVisibleItems && !carrying && !deckHere && page > FACE_PAGE && (emptyPageRight || page == 1)`.
2. **Передача `deckHere = isDeckHere` в `TiledPage`:**
   `HomeGrid` уже вычисляет `val isDeckHere = deckPage != null && deckSlot != null && deckGrid != null && page == deckPage && !full(page)` прямо перед вызовом `TiledPage`. Передаём его параметром `deckHere = isDeckHere` (по умолчанию `false`).
3. **Обновление существующих установок:**
   Изменение чисто UI-уровня; сохранённые файлы (`layout.toml`, `shortcuts.xml`, `widget_grid.xml`, `native-widgets.json`) и схема данных не меняются, миграция не требуется.

## Risks / Trade-offs

- **Риск:** пользователь с включённым `AgentDeck` и пустой главной страницей не увидит текстовую подсказку создания OWL-виджета на странице `1`.
  **Смягчение:** долгое нажатие на пустое место страницы по-прежнему открывает `HomeMenu` со всеми пунктами («Виджеты», «Магазин», создание OWL-виджета), а на пустой правой странице `PageInvite` сохраняется.
