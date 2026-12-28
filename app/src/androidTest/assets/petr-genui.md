Утренний перелёт из Москвы в Казань займёт 1 ч 30 мин.
===
```openui
root = Stack([flight])
flight = Flight("Москва", "Казань", "08:20", "09:50", "1 ч 30 мин", "4 900 ₽", "kazan")
```
===
```openui
root = Stack([first, transfer, second])
first = Flight("Москва", "Казань", "08:20", "09:50", "1 ч 30 мин", "4 900 ₽")
transfer = Connection("Пересадка в Казани · 1 ч 15 мин")
second = Flight("Казань", "Уфа", "11:05", "14:10", "2 ч 05 мин", "2 900 ₽")
```
===
```openui
root = Stack([view, comparison])
view = Scene("kazan_dusk")
comparison = MetricGrid([morning, evening], 2)
morning = MetricTile("Утро · 08:20–09:50", "4 900 ₽", "1 ч 30 мин")
evening = MetricTile("Вечер · 19:25–21:00", "5 600 ₽", "1 ч 35 мин")
```
===
```openui
$slot = "Вечер"
$bag = false
$draft = ""
root = Stack([pick, flight, extra, total])
pick = SegmentedControl(["Утро", "Вечер"], $slot)
flight = Flight("Москва", "Казань", $slot == "Утро" ? "08:20" : "19:25", $slot == "Утро" ? "09:50" : "21:00", $slot == "Утро" ? "1 ч 30 мин" : "1 ч 35 мин", $slot == "Утро" ? "4 900 ₽" : "5 600 ₽", $slot == "Утро" ? "kazan" : "kazan_dusk")
extra = SwitchRow("Багаж +900 ₽", $bag)
total = PriceSummary($slot, ($slot == "Утро" ? 4900 : 5600) + ($bag ? 900 : 0), "₽", $draft, 6000, $slot == "Вечер" ? 5900 + ($bag ? 900 : 0) : null)
```
===
```openui
$beef = 1
$beet = 2
$cream = 1
$draft = ""
root = Stack([beef, beet, cream, total])
beef = StepperRow("Говядина", $beef, 720, 0, 20, " уп.")
beet = StepperRow("Свёкла", $beet, 50, 0, 30, " шт.")
cream = StepperRow("Сметана", $cream, 115, 0, 20, " шт.")
total = PriceSummary("Корзина для борща", $beef * 720 + $beet * 50 + $cream * 115, "₽", $draft, 2000)
```
===
```openui
$time = "11:00"
root = Stack([time, warning])
time = SegmentedControl(["11:00", "14:00", "17:30"], $time)
warning = ShowWhen($time == "17:30", [late])
late = Callout("warn", "Конец рабочего дня", "Встреча может затянуться до вечера.")
```
===
```openui
$mode = "Самовывоз"
$address = ""
$draft = ""
root = Stack([mode, courier, total])
mode = SegmentedControl(["Самовывоз", "Доставка +250 ₽"], $mode)
courier = ShowWhen($mode == "Доставка +250 ₽", [address])
address = TextInput("Адрес доставки", $address, "Улица, дом, квартира")
total = PriceSummary("Итого", 1300 + ($mode == "Доставка +250 ₽" ? 250 : 0), "₽", $draft)
```
===
```openui
$nights = 2
$breakfast = true
$draft = ""
root = Stack([nights, breakfast, total])
nights = StepperRow("Ночей", $nights, 3600, 1, 5)
breakfast = SwitchRow("Завтрак +450 ₽ за ночь", $breakfast)
total = PriceSummary("Стоимость проживания", $nights * (3600 + ($breakfast ? 450 : 0)), "₽", $draft)
```
===
```openui
$account = "Основной •• 1122"
$amount = "2500"
root = Stack([source, draft])
source = SegmentedControl(["Основной •• 1122", "Запасной •• 3344"], $account)
draft = TransferDraft("Анна К. •• 1234", "Север", $account, $amount, "₽")
```
===
```openui
$index = 0
$answers = []
root = Stack([queue, submit])
queue = FocusQueue("Фокус", ["Выбрать рейс", "Назначить встречу", "Подготовить отчёт"], ["Сделать", "Перенести", "Убрать"], $index, $answers)
submit = ActionButton("Подвести итоги", Action([@ToAssistant("Покажи мои решения без изменения задач", $answers)]), "primary")
```
