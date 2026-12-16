# Proposal

## Why

В Omalauncher сейчас нет поддержки нативного экрана Google Discover (ленты новостей слева), как в Pixel Launcher: свайп вправо с крайней левой страницы виджетов просто упирается в край пейджера. Пользователю нужна полноценная плавная Google-лента на самом левом экране — левее страницы виджетов (`[Google Discover] ← [Виджеты] ← [Главная]`), с 1:1 отслеживанием жеста, синхронизацией темы и без тормозного WebView.

## What Changes

- **Нативный клиент Launcher3 Overlay (`ILauncherOverlay` / `ILauncherOverlayCallback`)**: добавить поддержку стандартного межпроцессного протокола `com.android.launcher3.WINDOW_OVERLAY` (схема `app://`) для подключения Google Discover напрямую (где это разрешает Google App, например в `fossDebug` / системной среде) или через стандартный установленный провайдер-мост (`AIDLBridge` / `Pixel Bridge` / `Lawnfeed` / совместимый `WINDOW_OVERLAY`-провайдер) в `fossRelease` и `play`.
- **Плавный 1:1 свайп левее крайней левой страницы**: при свайпе вправо с крайней левой страницы рабочего стола (поверх пустой области, обычных плиток и Android-виджетов) рабочий стол плавно вытягивает нативное окно ленты 1:1 за пальцем с синхронным сдвигом/затемнением домашнего экрана и нижней панели, а при отпускании завершает переход через пружинную физику провайдера.
- **Полная синхронизация жизненного цикла и темы**: привязка окна, передача светлой/тёмной темы и акцентных подсказок Omarchy/Nothing, автоматическое закрытие ленты по кнопке Home, жесту «Назад», смене конфигурации и при открытии настроек/меню.
- **Выбор провайдера и честный статус в настройках**: настройка `home.left-feed` (`Выкл` / `Авто` / конкретный обнаруженный `WINDOW_OVERLAY`-провайдер) в Настройках › Стиль › Главный экран, с отображением живого статуса подключения и понятным пояснением, если Google App отклоняет прямое подключение в release-сборке и нужен совместимый провайдер-мост.
- **Границы изменения**:
  - В скоупе: AIDL-интерфейсы `ILauncherOverlay`/`ILauncherOverlayCallback`, `LauncherOverlayClient`, обнаружение провайдеров и `<queries>` в `AndroidManifest.xml`, правила R8 для Binder/AIDL, перехват свайпа в `Home`/`HomeGrid`/`Launcher`, жизненный цикл в `MainActivity`, настройка `home.left-feed` в `Style`/`StyleScreen`, локализации во всех 15 локалях и модульные тесты.
  - Вне скоупа: модификация системных разделов, root/обход проверок подписи Google App, встраивание закрытых библиотек Google, собственный WebView-клон ленты, изменение языка OWL/`Compiler.LEVEL`, добавление новых разрешений Play (`app/play-permissions.txt`).

## Capabilities

### New Capabilities
- `google-discover-feed`: Нативная Google-лента (Discover / совместимый `WINDOW_OVERLAY`-провайдер) на самом левом экране левее страницы виджетов с 1:1 отслеживанием свайпа, синхронизацией темы, жизненным циклом и выбором провайдера в настройках.

### Modified Capabilities
<!-- Ни одно существующее требование других спек не меняется: страница виджетов слева (left-widget-page) и размещение Android-виджетов (native-android-widgets) сохраняют прежнее поведение. -->

## Impact

- Протокол и клиент оверлея: `app/src/main/aidl/com/google/android/libraries/launcherclient/ILauncherOverlay.aidl`, `ILauncherOverlayCallback.aidl`, новый пакет `app/src/main/kotlin/dev/omalauncher/overlay/` (`OverlayClient`, `OverlayProviders`, `OverlayGesture`).
- Сборка и манифест: `app/build.gradle.kts` (`buildFeatures { aidl = true }`), `app/proguard-overlay.pro`, `app/src/main/AndroidManifest.xml` (`<queries>` для `com.android.launcher3.WINDOW_OVERLAY` со схемой `app`; `app/play-permissions.txt` не меняется).
- Жизненный цикл и UI рабочего стола: `MainActivity.kt`, `Launcher.kt`, `LauncherState.kt`, `Home.kt`, `HomeGrid.kt`, `NativeWidgetView.kt`.
- Настройки и локализации: `theme/Style.kt`, `ui/Theme.kt`, `ui/settings/StyleScreen.kt`, 15 локалей `res/values*/strings_style.xml`.
- Тесты: модульные тесты выбора провайдера, расчёта прогресса/перехвата жеста оверлея, состояний подключения и сериализации `Style.LEFT_FEED`.
