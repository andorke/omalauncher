<img src="art/app-icon.svg" width="72" alt="Гусь Пётр в короне">

# GooseLauncher

Android-лаунчер на базе [Omalauncher](https://github.com/SimonSchubert/omalauncher) с рабочими столами, чатом с Петром и опциональным Arch Linux ARM. Кандидат 0.1.1 работает на Android 10 и новее с arm64-v8a. У GooseLauncher отдельный пакет `dev.gooselauncher`. Данные старого лаунчера остаются у него.

## Быстрый старт

1. Установи проверенный APK GooseLauncher и открой его по значку. Для пробы оставь прежний домашний экран. Если Android просит разрешить установку из этого источника, проверь источник и после установки отключи разрешение.
2. Выбери тему. Для обычного рабочего стола можно пропустить Linux. Для чата отметь Linux и выбери агента, например OpenCode. Если интернет работает, пропусти настройку прокси. Для Linux с OpenCode, Claude Code, Codex и Antigravity лучше освободить 4 ГБ. На тестовом планшете установка заняла около получаса. Загрузка продолжится в фоне. Установку можно начать позже в «Настройки → Linux».
3. Проведи вверх, зажми приложение и выбери «На экран». Поверни телефон вертикально, чтобы увидеть Петра и два ряда по пять мест. Перетащи значок на другой, открой папку и коснись названия. Для дока потяни ярлык вниз. Для нового стола задержи ярлык или папку у правого края и отпусти на свободном месте. Порядок меняется в «Настройки → Страницы». Свайп вправо с крайнего левого стола открывает подключённую ленту. Если Google отказывает во встроенной ленте, тот же жест открывает приложение Google. Наличие новостей зависит от сервиса. В «Настройки → Оформление → Лента слева» можно сменить источник или выключить жест.
4. Открой «Настройки → Разрешения». Выдай доступ только нужным функциям. Для команд Android через Shizuku [скачай приложение](https://shizuku.rikka.app/download/), [запусти службу](https://shizuku.rikka.app/guide/setup/) через беспроводную отладку или компьютер, вернись, нажми «Проверить» и разреши доступ GooseLauncher. После перезагрузки может понадобиться повторный запуск. Для папок и дока Shizuku не нужен.
5. Дождись установки агента, при необходимости войди в его аккаунт и попроси Петра написать «готово». Терминал доступен из меню AgentDeck. При ошибке открой вывод в «Настройки → Linux», проверь сеть, место и прокси, затем повтори установку. После смены прокси агент закончит текущий ответ и переподключится при следующем запросе. Открытый терминал перезапусти. Отдельные программы могут игнорировать системные переменные прокси.
6. Когда всё устроит, выбери «Настройки → Лаунчер по умолчанию» и подтверди GooseLauncher в Android. Для возврата открой настройки Android, найди выбор домашнего приложения и укажи прежний лаунчер. Ярлыки собираются вручную. Чаты, ключи, настройки и Linux старого лаунчера не копируются.

<p>
  <img src="art/gooselauncher/start.png" width="24%" alt="Выбор темы и Linux">
  <img src="art/gooselauncher/folder.png" width="24%" alt="Папка под AgentDeck">
  <img src="art/gooselauncher/permissions.png" width="24%" alt="Разрешения и Shizuku">
  <img src="art/gooselauncher/chat.png" width="24%" alt="Ответ агента в AgentDeck">
</p>

В «Обновлениях системы» сначала нажми «Проверить». Разверни список, сохрани работу и сделай копию важных файлов. Linux обновляет пакеты Arch, инструменты обновляют программы mise. Проверяй терминал и ответ агента после каждого этапа. Старый список при ошибке проверки нельзя применить. Автоматического отката нет. Виджеты обновляются отдельно. В FOSS выключены обновления APK из репозитория оригинала. APK Omalauncher не подходит для обновления GooseLauncher.

## Как подключить агента

Свайп вверх → «Настройки» → «ИИ-агенты». Нажми «Установить» напротив нужного агента и дождись «Открыть». Если установка остановилась, разверни вывод и проверь сеть и свободное место.

Нажми «Открыть». Если внизу терминала нет клавиатуры, нажми её значок справа внизу. Выбирай стрелками ↑ и ↓, подтверждай клавишей Enter.

1. [Claude Code](https://code.claude.com/docs/en/quickstart) — выбери цветовую тему и нажми Enter. Для личной подписки выбери Claude account, для оплаты API через Anthropic — Console. В первом случае откроется `claude.ai`.
2. [Antigravity](https://antigravity.google/docs/install/?tab=cli) — выбери Continue with Google. На `accounts.google.com` проверь название Google Antigravity. Для корпоративной учётной записи может потребоваться SSO. Имя в терминале и в списке чата — `agy`.
3. [Codex](https://developers.openai.com/codex/auth/) — выбери Sign in with ChatGPT. В браузере откроется `auth.openai.com`. Если нужен другой браузер и доступен вход по коду устройства, выбери Sign in with Device Code.

Заверши вход в браузере. Если сервис попросит перенести код, вернись в тот же терминал. Не отправляй пароли, коды и ссылки для входа в чат.

На главном экране нажми на имя агента слева вверху. Выбери нужного и отправь «Ответь одним словом — готово». Если уже есть запрос с кнопкой «Войти», после авторизации вернись к нему и нажми «Повторить». Доступ к моделям зависит от аккаунта.

## Голос без интернета

1. Открой «Настройки → Голос на рабочем столе». Для начала достаточно служб Android. Их работа без сети зависит от телефона.
2. Для диктовки нажми «Скачать» под Parakeet (671 МБ), для чтения ответов — под Supertonic (145 МБ). Можно выбрать одну модель. Linux и аккаунт не нужны.
3. После загрузки нажми «Проверить микрофон» и произнеси фразу. Текст останется на экране. Нажми «Послушать пример», чтобы проверить озвучку. Обе модели поддерживают русский.
4. Чтобы вернуться к системному движку, нажми на название установленной модели и выбери Android. Удалять файлы не нужно. Если загрузка прервалась, нажми «продолжить».

## Сеть

1. **Обычный интернет** — ничего не заполняй.
2. **VPN** — включи свой VPN в Android. Проверь, что GooseLauncher входит в список приложений, которые используют туннель. Отдельный прокси внутри лаунчера не требуется. После смены сети запусти новый запрос. [Как Android направляет трафик приложений через VPN](https://developer.android.com/develop/connectivity/vpn).
3. **Свой прокси** — в «Настройки → Linux» нажми «HTTP-прокси». Введи выданные владельцем сервера адрес и порт в формате `host:port`, нажми «Проверить», затем «Сохранить». Подходит HTTP CONNECT без пароля. Адрес 127.0.0.1 указывает на само устройство и подходит только при наличии локальной службы. Для отключения нажми на сохранённый адрес и выбери «Выключить».

## Quick start

1. Install the trusted GooseLauncher APK alongside your current launcher. Open it from the app list. Pick a theme and skip Linux for a home screen only. For chat, select Linux and an agent such as OpenCode. A CONNECT proxy is optional. Allow about 4 GB of free space for Linux with OpenCode, Claude Code, Codex and Antigravity. Installation continues in the background. You can resume from Settings → Linux.
2. In portrait, AgentDeck sits above two rows of five slots. Swipe up, hold an app and pin it. Drag onto another icon to make a folder, down to the dock or to the right edge to create a page. Swipe right from the leftmost page for a connected feed. If Google rejects the embedded feed, a full swipe opens the Google app. Stories depend on the service. Arrange your own shortcuts. Previous apps keep their private data.
3. In Settings → Permissions, choose the features you need. For Android shell access, install and start Shizuku using the [official guide](https://shizuku.rikka.app/guide/setup/), return and grant access. Sign in if required by the agent and send a test message.
4. Use Settings → Default launcher to switch. Choose your old home app in Android settings to go back. Back up your work before updating Linux and tools separately. The original launcher APK cannot update this fork.

[Установка с компьютера](INSTALL_AGENT.md) · [Состав кандидата](docs/releases/gooselauncher-0.1.1.md) · [Выпуск](docs/RELEASING.md)

## Features

- **Themes**: all 23 Omarchy themes, with their wallpapers, applied to the
  launcher and to the Linux apps, plus the community themes from
  [omarchy.org/themes](https://omarchy.org/themes/), or your own in
  `~/.config/omarchy/themes`
- **Widgets** written in OWL, a small declarative language you can edit on the
  phone, plus a [widget store](https://github.com/SimonSchubert/omarchy-widgets)
- **Linux, optional**: pacman and the AUR, Linux apps in their own windows,
  terminal widgets, a file manager, and opt-in GPU acceleration on Mali and Adreno 6xx+ GPUs
- **Coding agents**: the bar at the bottom sends a prompt to Claude Code, Codex,
  Copilot, opencode and others, which open in a terminal
- No account, no ads, no tracking

Needs an arm64 phone with Android 10 or newer. Without Linux, the launcher still
has the themes, wallpapers, Android apps and the widgets that don't run commands.

## Using it

The bar: the one input at the bottom of the home screen opens apps and asks
coding agents. Focusing it opens the list of Linux and Android apps; typing
narrows the list, and Enter opens the highlighted app or sends the text to the
agent. Short queries that name an app open it, sentences go to the agent; Tab
and the arrow keys move the highlight. Tap the agent's name to pick another
installed one; the choice is saved in `~/.config/omalauncher/agent`. Hold the mic to talk and release to send, or tap it to dictate
into the field. Speech is recognized by Android or, after download, by Parakeet on the phone.
Only text reaches Linux.

The app drawer is a widget too, `drawer.owl` in the widgets folder, so an
agent can rewrite it. Here Grok sorts it into folders:

<img src="art/drawer-folders.webp" width="360" alt="Grok rewrites drawer.owl, and the app drawer opens sorted into folders">

### Пётр без смены домашнего экрана

1. В настройках Android выбери GooseLauncher как цифрового ассистента. Текущий домашний экран можно оставить. Разблокируй телефон и вызови ассистента системным жестом или кнопкой.
2. Если Linux ещё нет, в панели Петра нажми «Настройки» и запусти установку. После установки открой управление агентами, выбери агента и пройди его авторизацию. Чтобы вернуться к чату, снова вызови ассистента. Сам вызов не устанавливает Linux.
3. Нажми диагональную стрелку на нижней панели или сбоку. Во время ввода снизу стрелка скрывается до закрытия клавиатуры, в боковом кармане можно раскрыть чат сразу. Откроется отдельный экран GooseLauncher с диалогом и полем ввода. Компактный Пётр закроется. Обратная стрелка вернёт тебя в исходное приложение. Снова вызвать Петра можно системным жестом. Если GooseLauncher уже назначен домашним экраном или Android не позволяет определить другой HOME, доступен обычный компактный режим.
4. Установленный Linux запускается при вызове Петра. Можно сменить лаунчер или закрыть панель во время работы. Пока жив процесс GooseLauncher, агент продолжает принятый запрос. После остановки Linux в настройках его нужно запустить явно. Android может выгрузить процесс даже с уведомлением. Новый вызов не повторяет предыдущую команду.
5. Если после обновления жест не открывает Петра, проверь выбор ассистента в текущем профиле и назначь его заново. При отказе Android запускать фоновую службу повтори запуск из видимой панели.

### Android-виджеты

Удерживай свободное место рабочего стола и выбери **Виджеты**: каталог показывает
виджеты установленных Android-приложений, их превью и размеры. Поиск работает по
приложению и названию виджета. В стандартном меню значка приложения, включая
OneSearch и папки, **Виджеты** открывает тот же каталог сразу с нужным фильтром.
Пункт появляется только у приложений с доступными виджетами.

Нажми **Добавить**. Если Android запросит разрешение или приложение откроет свою
настройку, заверши её. Виджет займёт свободное место текущей страницы; если места
нет, откроется подходящая следующая или новая страница. Удержание выделяет виджет
для перемещения и удаления. Ручки изменения размера и действие **Настроить**
появляются только при поддержке приложением. Отмена первоначальной настройки
не оставляет пустую плитку.

Android-виджеты работают без Linux, Shizuku и агента в обеих сборках. Их экземпляры
и расположение сохраняются при перезапуске и обновлении APK поверх установки.
Если приложение или профиль недоступен, показывается заглушка; её можно удалить
или явно добавить виджет заново. Перенос одной раскладки на другой телефон не
переносит конфигурацию виджета — потребуется повторное добавление.

Создание OWL-виджетов через агента остаётся отдельным действием.

### The `omalauncher` command

Scripts and agents in Linux reach the phone through `omalauncher`:

```sh
omalauncher location          # approximate {lat, lon, accuracy, time}
omalauncher calendar 7        # the events of the next 7 days (14 if not given)
omalauncher battery           # level, charging, temperature, health...
omalauncher airpods anc       # the connected AirPods: read them, or change a mode or setting
omalauncher notify "build done" "all tests passed"
omalauncher share report.pdf  # Android's share sheet, for you to pick an app
omalauncher folders           # the phone folders you let Linux reach
omalauncher ls Camera         # what's in one
omalauncher get Camera/IMG_1.jpg .          # copy from one into Linux
omalauncher put report.pdf Documents        # and back
omalauncher pick              # Android's file picker; what you pick is copied to ~/Downloads
omalauncher devices          # the other phones and Omarchy computers that sync with this one
omalauncher tasks list       # JSON summary of active watches and tasks
omalauncher tasks show <id>  # JSON details and last result of one watch/task
omalauncher tasks watch <goal> [constraints]  # register a background watch from chat
omalauncher tasks pause|resume|stop <id>      # control a saved watch from chat
omalauncher version          # the launcher's version and the commands it has
```

It prints JSON and only uses what the launcher was already allowed: it never
asks for a permission itself. Exit codes: 1 nothing to say (no location fix
yet, no AirPods connected), 2 wrong arguments, 3 the launcher isn't allowed
it, 4 the launcher isn't running or didn't answer. `omalauncher --help` has the details. The
coding agents are told about it, so you can ask one to tell you when a long
task is done. `phone`, its name before 0.20, still works.

### Assistant tasks (opt-in background follow-through)

Background watches are created naturally from normal agent chat (e.g. ask the
agent to keep checking something periodically — it calls `omalauncher tasks watch`,
`list`, `pause`, `resume`, `stop`), and appear as a compact indicator in AgentDeck
only when something is actively watched, needs a one-tap background opt-in, or has
a ready result. Empty-chat prompts stay untouched.

- **Off by default**: both background follow-through and task notifications start
  disabled on fresh installs and upgrades. Existing chats, queues, `USER_PROMPT.md`,
  and normal agent settings are preserved untouched.
- **Explicit sources and read-only CLI**: only explicitly connected chats or
  selected files are read; revoking a source clears its quotes from working
  context and stops dependent runs. Normal agents can inspect saved tasks read-only
  via `omalauncher tasks list` and `omalauncher tasks show <id>`.
- **Restricted background runs & Android constraints**: when opted in, background
  runs use an isolated restricted profile (verified `claude` or `codex` only;
  ACP/unverified agents stay manual-only) with strict budgets (1 active run,
  up to 3 per rolling 24h, 180s / 16 ops, quiet hours 22:00–09:00). WorkManager
  schedules hourly best-effort checks subject to Android Doze/battery limits and
  adds no new Google Play permissions.
- **Stop, offline reading, and rollback**: disable background follow-through in
  the task sheet to immediately cancel scheduled jobs and active background runs.
  Saved tasks and generated text artifacts (`files/assistant/`) live outside
  `files/arch`, so they stay readable even if Linux is stopped or removed;
  downgrading to an older APK leaves the folder intact, and an unknown future
  schema opens read-only.

### Phone files

The launcher asks for no storage permission. Linux has `/sdcard`, but Android
shows it only the files Linux saved there itself: what it puts in
`/sdcard/Download` or `/sdcard/Documents` (pictures in `/sdcard/Pictures`), your
other apps see too (Android 11 and newer). For your own photos, downloads and
documents, add folders at the top of settings, permissions, in Android's folder
picker. Files shows them under "phone folders", where you can open, copy, move,
rename and delete files and copy them to and from Linux; agents reach them
through the `omalauncher` commands above. Android keeps the access until you
remove the folder there.

Files also get into Linux from Android's share sheet: while Linux is installed,
other apps' share sheets list **Linux**, and what you share there is saved in
Linux's `~/Downloads`, where `omalauncher pick` saves what you pick. A link or
text becomes a small `shared-<date>-<time>.txt` file.

Touch input in Linux windows: tap is a left click, long press is a right
click, drag scrolls; apps with touch support (foot, GTK) get real touch.

### Keyboard and gamepad

| Keys | Where | What it does |
| --- | --- | --- |
| Super+D | home | the app drawer |
| Super+T | home | a terminal |
| Super+Down | home | the swipe-down panel |
| Super+1..9 | home | home pages |
| Super+W | Linux window | close it |
| Super+Esc, gamepad B | Linux window, terminal tile | leave it without closing it, since Esc itself is theirs (the gamepad's buttons stay the launcher's) |
| Arrows, Tab, D-pad | home, drawer, panels, widgets | move between tiles and what takes taps, past the first or last tile to the next page |
| Right / Left | widget | into its own buttons / back out to its tile |
| Up | the bar | back to the tiles, or into the open drawer |
| Enter (A) | tile | open it; on a terminal tile, go into it, then type into it or restart it once it has exited |
| Menu, or hold Enter | tile | long-press it, which selects a home tile for editing |
| Esc (B) | drawer, panel, widget screen | close it, like Back |
| Arrows, Page Up/Down | long text (a license, a file being shared) | scroll until it has all been shown, a screenful at a time with Page Up/Down |
| Enter, then arrows | pages screen | pick a page up by its ≡ and move it, until Enter or Esc puts it down |
| Menu | notification in the swipe-down panel | dismiss it |

Android keeps Super on its own, Super+Space, Super+A and Super+Enter for
itself, so Omarchy's Super+Space and Super+Enter can't be used.

## Building

Use JDK 17 for Sherpa and an Android SDK configured for this checkout.

```sh
./scripts/fetch-proot.sh
./scripts/fetch-ghostty-vt.sh
./scripts/fetch-sherpa.sh
./gradlew :app:assembleFossDebug
```

Для установки GooseLauncher следуй [инструкции](INSTALL_AGENT.md). Отладочный APK лежит в `app/build/outputs/apk/foss/debug/`. Чтобы сохранить данные, обновляй сборкой с той же подписью. Скрипт `deploy-foss.py` из main работает с Omalauncher.

Tests: `./gradlew :owl:test :app:testFossDebugUnitTest`. `./gradlew :owl:owlJar`
builds `owl/build/cli/owl.jar`, the checker the widget store's CI runs.

In debug builds you can launch guest commands with
`adb shell am start -n dev.gooselauncher/dev.omalauncher.MainActivity --es exec foot`.

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the compositor, rendering, GPU
  acceleration, and how updates reach existing installs
- [docs/RELEASING.md](docs/RELEASING.md): GooseLauncher releases and original Play instructions
- [app/src/main/assets/widgets/README.md](app/src/main/assets/widgets/README.md):
  the widget language
- [AGENTS.md](AGENTS.md): working on the code, as a person or a coding agent:
  build and test, the rules for changes, commit style

### Локальная сборка GigaEdge

Обычная сборка работает без GigaEdge. Для личной сборки нужны macOS arm64, JDK 17, Android NDK 28.0.13004108, `uv`, Git LFS, `rg` и два локальных репозитория. Подготовь зависимости из раздела Building, затем используй GigaEdge SDK `9186e92d` и GigaEdge Models `fdcd38c` с загруженными файлами LFS.

```sh
./scripts/fetch-giga-edge.sh "$HOME/sber_projects/giga-edge-sdk" "$HOME/sber_projects/giga-edge-models"
./gradlew -PlocalEdge=true :app:assembleFossDebug
```

1. Получишь `app/build/outputs/apk/foss/debug/app-foss-debug.apk` для arm64. Скопируй нужные ZIP из `build/edge/` в `Download/GigaEdge` во внутренней памяти устройства. В настройках «Цифровой ассистент» → GigaEdge нажми «Загрузить ZIP». Если файловый менеджер открыл «Недавние», перейди в эту папку через боковое меню. Импортируй `edge-asr.zip` для GigaAM и один из `edge-voice_2.zip`, `edge-voice_3.zip` для VITS.
2. Если есть свой HTTPS-каталог с этими же архивами, его адрес без логина, пароля и параметров можно передать скрипту третьим аргументом. В настройках появится скачивание с докачкой. Скрипт ничего не публикует. Локальные модели и AAR остаются за пределами Git.
3. Включи быстрые команды, начни диктовку и после фразы нажми стрелку. Отпускание микрофона оставляет черновик. Работают «тише на двадцать», «громкость 40», «пауза», «следующий трек», «шумодав», «открой телегу», «включи фонарик», «выключи не беспокоить», «когда будильник» и «статус прокси». Нужны обычные разрешения телефона. Ввод с клавиатуры, диктовка, вложения и ответы агенту обходят этот маршрут. При ошибке действия повторной отправки агенту нет.
4. В Voice Mode начни разговор кнопкой. Для проверки перебивания во время ответа VITS см. пункты 13 и 14.
5. В «Настройки → Цифровой ассистент» выбери язык, распознавание и озвучку. Для рабочего стола и Voice Mode открой «Настройки → Голос на рабочем столе». Импорт общих файлов не меняет выбор. В «Авто» сохраняются старые приоритеты. При явном локальном выборе без модели проверь список ZIP внизу страницы.
6. Для пробы на русском выбери GigaAM и VITS voice_3 у Петра, Android и VITS voice_2 на рабочем столе. Другая комбинация — GigaAM и Android у Петра, GigaAM и VITS voice_3 на рабочем столе. GigaAM принимает RU и EN, оба VITS озвучивают RU. Нажми «Проверить без действий» и скажи фразу. Ни текст, ни проба озвучки не отправляются агенту. В авиарежиме для обеих проб выбери GigaAM и VITS. Для ответа сетевого агента по-прежнему потребуется связь.
7. Назначь Omalauncher цифровым ассистентом Android, выбери GigaAM и открой «Wake word». Нажми запись, дождись «Говори», скажи одно слово и помолчи секунду или нажми «Готово». Повтори одно слово шесть раз вслух и четыре шёпотом. Одиннадцатая запись проверяет и сохраняет wake word.
8. После проверки слова ожидание включается автоматически, если разрешён микрофон, назначен ассистент и доступен локальный ASR. Выбор «Где слушать wake word» и выключатель видны ещё до записи. Для новой настройки в FOSS по умолчанию действует «Также при блокировке», без фоновой службы доступен только рабочий стол. Ранее выбранная область сохраняется. На заблокированном телефоне идёт только поиск слова, пока Android разрешает работу. Разблокируй телефон и повтори команду.
   Быстро выключить или включить ожидание можно в меню с именем агента на рабочем столе (например, **agy → Wake word**). До записи слова пункт ведёт в настройки. Остановка из уведомления или настроек выключает тот же переключатель. Ручной выбор переживает перезапуск, повторять обучение не нужно.
9. Скажи «Ома», дождись Петра, задай вопрос и нажми стрелку. Сверни его к краю и скажи «Ома, тише на двадцать» и нажми стрелку. Для локальной проверки включи быстрые команды и отключи передачу экрана. Системный жест работает и без wake word. Тап по Петру внизу запускает запись, у края открывает панель.
   Паузы и конец фразы не отправляют запрос. Квадрат останавливает захват звука сразу при нажатии и оставляет черновик, клавиатура открывает его для правки. При ошибке распознавания проверь текст перед отправкой. Стрелка дожидается результата распознавания и отправляет сообщение. В режиме «Только владелец» текст скрыт до проверки, кнопка «Стоп» отменяет запись. Отдельный голосовой режим сохраняет настройку отправки после паузы.
10. Для «Только владелец» скачай WeSpeaker, подтверди привязку в Android, запиши три разные фразы длительностью 2–3 секунды. Четвёртая фраза проверяет профиль. Затем включи «Только владелец». Старый профиль сравнения потребуется записать заново. Управление профилем требует настроенной блокировки телефона.
11. В «Где проверять голос» по умолчанию выбрано «Везде». Выбери GigaAM для всех защищённых входов. Каждую команду произноси полностью. Для ручного входа прочитай четыре показанные цифры. При отказе прежняя команда отбрасывается. Сброс профиля при включённой защите оставляет голосовой доступ закрытым до новой регистрации или явного отключения защиты. Wake word можно сбросить отдельно.
12. Сравнение голоса экспериментальное. Запись и синтез могут пройти проверку. Пётр не снимает системную блокировку. Для защищённого действия агента сохраняется ручное подтверждение. Перед возвратом к более раннему APK отключи защиту в настройках текущей версии. Удалять приложение, модели и Linux не нужно.

13. Чтобы перебить Петра в открытом голосовом диалоге, выбери GigaAM и начни следующую фразу во время ответа. «Стоп» и «Прекрати озвучку» останавливают чтение без нового запроса. Для свёрнутого Петра или чтения сообщения с рабочего стола сперва произнеси wake word. Настройка «Перебивать озвучку голосом» общая для Петра и Voice Mode. По умолчанию она включена, прежнее ручное выключение сохраняется.
14. Для одновременного прослушивания и озвучки нужно активное системное эхоподавление или подтверждённый вывод VITS в наушники. Во время чтения в левой части строки ввода AgentDeck нажми на квадрат с волнами («Прекратить озвучку»). Кнопка работает без доступа к микрофону и не останавливает задачу агента.

[Проверки голосового диалога](openspec/changes/activate-owner-voice-assistant/verification.md) · [Импорт и ограничения поставки](openspec/changes/integrate-giga-edge-voice/verification.md)

## Настройка Codex

Проектные скиллы Codex находятся в `.agents/skills/`: OpenSpec и Android-набор
(`material-3`, `android-hidden-api`, `android-native-cpp`, `android-ml-hardware`,
`litert`). Требования и задачи новых изменений ведём в `openspec/`.
Состав установки и контрольные суммы записаны в `.project-kit/installed.json`.

OpenSpec запускается через `./scripts/openspec`; требуется Node.js 22.20+.
На другой машине сначала установите закреплённую версию:

```sh
npm install --prefix "$HOME/.local/share/project-kit/openspec-2.2.0" --save-exact --ignore-scripts --no-audit --no-fund @fission-ai/openspec@2.2.0
./scripts/openspec --version
```

## Layout

- `app/`: the Android app (Kotlin, Jetpack Compose, and the JNI bridge in `src/main/cpp`)
- `owl/`: the widget language and the `owl` command line, plain Kotlin
- `art/`: SVG masters for the app, agent and store icons
- `store/`: Play listing sources (screenshot frames, privacy policy)
- `fastlane/`: the Play listing and the upload lanes
- `scripts/`: fetching proot and theme colors, rendering icons, screenshots and widget previews

## License

MIT, see [LICENSE](LICENSE), for Omalauncher's own code and artwork. The
coding agents' logos, the symbol font and Omarchy's theme colors are not
covered; [THIRD_PARTY.md](THIRD_PARTY.md) lists them with their sources and
licenses. The app also ships proot (GPL-2.0, built from Termux's source with
`patches/proot`), talloc and libandroid-shmem (LGPL-3.0 and BSD-3-Clause,
built from source the way Termux builds them) and libghostty-vt (MIT) with what it builds in, listed in
the app under settings › licenses.

Omalauncher is an independent project and is not affiliated with or endorsed
by Omarchy, Arch Linux, or the makers of the coding agents it installs.
