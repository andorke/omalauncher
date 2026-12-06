# Design

## Context

См. `proposal.md` (раздел Why). На базе `main` сейчас работает прежний `ProxyBridge` с 5-секундным циклом опроса портов, а в `.worktrees/plush-agy` (коммит `f2fe4a55`) уже внедрён событийный `ProxyTunnelSupervisor` с отслеживанием `NetworkCapabilities`, `awaitExit()`, диагностикой stderr и 60-секундными проверками. В обеих версиях:
- `Runtime` запускает `proxyBridge.start()` асинхронно в `scope.launch(Dispatchers.IO)` без барьера готовности;
- `ProxyTunnelSupervisor` применяет `delay(debounceMs)` (1500 мс) даже на первом старте при уже доступной сети;
- `AgentHub` не знает о `ProxyBridge`, запускает процесс агента синхронно в `ensureStarted` и отправляет промпт сразу, даже когда локальный порт обёртки (`8896` для AGY, `8890` для Codex) ещё не слушает.

## Goals / Non-Goals

**Goals:**
- Перенести событийный `ProxyTunnelSupervisor` и улучшения `ProxyBridge` в единую базу `main` без расхождения с `plush-agy`.
- Убрать гонку старта и переподключения прокси перед запуском/отправкой запроса агента без блокировки главного потока.
- Сохранить нулевую задержку в случаях, когда прокси отключён, не нужен данному `bin` или порт уже готов.
- Дать предсказуемую отмену ожидания и понятную диагностику, когда туннель не поднялся.

**Non-Goals:**
- Изменение формата `~/.config/omalauncher/proxy.json` или CLI-контракта `omalauncher proxy status/restart`.
- Проксирование обычных Android-приложений или вмешательство в системный VPN телефона.
- Автоматический перезапуск уже запущенного внешнего процесса терминала, запущенного пользователем вне `AgentHub`.

## Decisions

1. **Единая модель супервизора (`ProxyTunnelSupervisor`) с быстрым первым стартом и пробуждением.**
   - Перенести `ProxyTunnelSupervisor` (и его тесты) в `main`, доработав два места:
     - Первое поступление `usable == true` на холодном запуске не ждёт `debounceMs` (1500 мс); `debounceMs` применяется только при последующих сменах сетевого ключа/состояния.
     - Добавить сигнал пробуждения (`MutableSharedFlow<Unit>(extraBufferCapacity = 1)` / `Channel.CONFLATED`), который прерывает ожидание `delay(backoffMs[...])` в цикле супервизора при запросе готовности по требованию (если сеть доступна и туннель не `up`).
   - *Альтернатива*: запускать `ssh` напрямую из wrapper-скрипта `~/.local/bin/<bin>`. Отклонено: это создаёт конкурирующие SSH-процессы на одном порту, обходит супервизор сети и не даёт диагностики в UI.

2. **Контракт готовности в `ProxyBridge`: `awaitReadyForBin(bin, timeoutMs)`.**
   - `ProxyBridge` при загрузке `ProxyConfig` сохраняет карту `wrapperPorts: Map<String, Int>` (из `config.wrappers`) и карту `portToTunnel: Map<Int, String>` (из `config.tunnels`).
   - Метод `suspend fun awaitReadyForBin(bin: String, timeoutMs: Long = 15_000L): ProxyReadiness` возвращает:
     - `ProxyReadiness.NotRequired` — если прокси выключен, конфига нет или у `bin` нет wrapper;
     - `ProxyReadiness.Ready` — немедленно, если статус туннеля `up` и локальный порт слушает (быстрый путь без ожидания);
     - если туннель `waiting-network` — сразу `ProxyReadiness.Unavailable(reason)` (или ждёт короткое окно, если сеть только инициализируется при самом старте `ProxyBridge`);
     - если туннель `starting` / `connecting` / `reconnecting` / `down` — шлёт сигнал пробуждения супервизору и подписывается на `StateFlow` статусов туннеля до `state == "up"` либо истечения `timeoutMs`, возвращая `Ready` или `Unavailable(lastError)`.
   - *Альтернатива*: поллинг `tcpListening` из `AgentHub`. Отклонено: `AgentHub` не видит состояние маршрутов, отсутствие сети, ошибки SSH и не может разбудить супервизор из backoff.

3. **Неблокирующая интеграция в `AgentHub`.**
   - Передать в `AgentHub` опциональный коллбэк `ensureProxyReady: suspend (bin: String) -> ProxyReadiness = { ProxyReadiness.NotRequired }` (по умолчанию без прокси — старые тесты и установки без `proxy.json` не ломаются).
   - В `Runtime` связать `AgentHub` с `proxyBridge::awaitReadyForBin`.
   - При вызове `sendPrompt` / `ensureStarted`:
     - Если синхронная быстрая проверка `isReadyOrNotRequired(bin)` возвращает `true`, путь остаётся полностью синхронным, как сейчас.
     - Если нужно ожидание готовности — `AgentHub` переводит вкладку в `Starting` (с пометкой ожидания прокси), запускает корутину в `scope` с привязкой к текущему `tab.generation`, ждёт `ensureProxyReady(bin)` на `Dispatchers.IO`, после чего на главном потоке проверяет `tab.generation == gen`:
       - при `Ready` — запускает процесс (если ещё не запущен) и отправляет ожидающий промпт;
       - при `Unavailable(reason)` — вызывает обработчик сбоя вкладки с понятным текстом причины, снимая `busy` и сохраняя сообщение/очередь;
       - при отмене (`stop`, `restart`, смена `generation`) — корутина отменяется без побочных эффектов.
   - При уже запущенном процессе (`t.handle != null`) во время `sendPrompt` также выполняется быстрая проверка готовности порта: если туннель в этот момент переподключается после смены сети, отправка ждёт восстановления порта тем же неблокирующим путём.

4. **Совместимость и обновление существующих установок.**
   - Существующие `~/.config/omalauncher/proxy.json` и скрипты в `~/.local/bin/` продолжают работать без миграции.
   - Новые UI-строки (если добавляется локализованный текст статуса/ошибки прокси) помещаются в `res/values/strings_agent_deck.xml` и все 15 локалей, без изменения baseline комментариев.

## Risks / Trade-offs

- **Ложная готовность при «полумёртвом» SSH-порте** → `ProxyTunnelSupervisor` переводит статус в `up` только после прохождения `probeProxyPorts` (TCP + HTTP `CONNECT` до `probeUrl`, если он задан). При потере сети статус переходит в `waiting-network`/`reconnecting`, что сразу видит `awaitReadyForBin`.
- **Увеличение времени до ошибки при реально сломанном прокси** → ограничить таймаут ожидания в `AgentHub` (по умолчанию 15 с) и возвращать немедленно при `waiting-network`, показывая последнюю диагностику SSH из `ProxyDiagnostics`.
- **Повторное нажатие Send во время ожидания прокси** → при активном ожидании прокси вкладка считается занятой (`busy = true`), поэтому новые сообщения штатно уходят в `PromptQueue` и не плодят параллельные запуски процесса.

## Migration Plan

1. Перенести и согласовать `ProxyTunnelSupervisor` в `main` с доработками быстрого холодного старта и пробуждения.
2. Добавить `awaitReadyForBin` в `ProxyBridge` и неблокирующую интеграцию в `AgentHub` / `Runtime`.
3. При переносе на `plush-agy` выполнить чистый merge/cherry-pick поверх `f2fe4a55`, проверив отсутствие дублей и регрессий.
