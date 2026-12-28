package dev.omalauncher.ui.home.openui

import com.openui.annotations.OpenUIAction
import com.openui.compose.OpenUILibrary

@OpenUIAction
data class Collapse(
    val summary: String,
)

@OpenUIAction
data class RunPhone(
    val command: String,
    val args: List<String> = emptyList(),
    val confirm: Boolean = false,
)

val DeckOpenUiLibrary: OpenUILibrary =
    OpenUILibrary(
        root = StackComponent,
        components =
            listOf(
                StackComponent,
                ListRowComponent,
                KeyValComponent,
                MetricTileComponent,
                MetricGridComponent,
                StepperRowComponent,
                SegmentedControlComponent,
                SwitchRowComponent,
                CheckRowComponent,
                SliderRowComponent,
                BarPointModel,
                BarChartComponent,
                ShareBarComponent,
                TimerRowComponent,
                ActionButtonComponent,
                ActionFooterComponent,
                ActionRowComponent,
                ChipGroupComponent,
                TextInputComponent,
                CalloutComponent,
                SparklineComponent,
                AccordionComponent,
                TabPanelComponent,
                OptionCardComponent,
                FocusQueueComponent,
                TransferDraftComponent,
                ShowWhenComponent,
                SceneComponent,
                FlightComponent,
                ConnectionComponent,
                PriceSummaryComponent,
                ProgressStepperComponent,
            ),
        actions = listOf(CollapseAction, RunPhoneAction),
    )

internal val OPENUI_DECK_COMPONENT_NAMES: Set<String> =
    setOf(
        "Stack",
        "ListRow",
        "KeyVal",
        "MetricTile",
        "MetricGrid",
        "StepperRow",
        "SegmentedControl",
        "SwitchRow",
        "CheckRow",
        "SliderRow",
        "BarPoint",
        "BarChart",
        "ShareBar",
        "TimerRow",
        "ActionButton",
        "ActionFooter",
        "ActionRow",
        "ChipGroup",
        "TextInput",
        "Callout",
        "Sparkline",
        "Accordion",
        "TabPanel",
        "OptionCard",
        "FocusQueue",
        "TransferDraft",
        "ShowWhen",
        "Scene",
        "Flight",
        "Connection",
        "PriceSummary",
        "ProgressStepper",
    )

internal val OPENUI_DECK_ACTION_NAMES: Set<String> = setOf("Collapse", "RunPhone")

const val OPENUI_DECK_PROMPT: String =
    "Когда интерактивный мини-интерфейс реально экономит ходы (корзина/чекпоинт, 2x2 статус девайса, график/тренд с выбором, форма параметров, выбор варианта, быстрый пульт/таймер, прогресс шагов), можно вернуть один компактный блок ```openui ... ``` на OpenUI Lang (построчно: `root = Stack([...])`). " +
        "На простых вопросах отвечай обычным текстом. Внутри карточки ничего лишнего: без декоративных шапок, эмодзи-иконок и повторения текста. " +
        "Доступные компоненты (позиционные аргументы): " +
        "Stack(children), ListRow(title, subtitle?, value?), KeyVal(label, value, tone?), " +
        "MetricTile(label, value, status?), MetricGrid(children, columns?), " +
        "StepperRow(title, \$qty, unitPrice?, min?, max?, suffix?), " +
        "SegmentedControl(options, \$selected, onChange?), SwitchRow(label, \$checked, onChange?), " +
        "CheckRow(label, \$checked, onChange?), SliderRow(label, min, max, \$value, step?, suffix?, onChange?), " +
        "BarPoint(label, value, detail?), BarChart(bars, \$selected, suffix?), ShareBar(label, valueLabel, fraction), " +
        "TimerRow(\$seconds, \$running, stepSeconds?), ActionButton(label, action?, emphasis?: primary|tonal|ghost|danger), " +
        "ActionFooter(label, value, buttonLabel, action?), ActionRow(children), " +
        "ChipGroup(options, \$selectedList, multi?, onChange?), TextInput(label, \$value, placeholder?, error?, multiline?), " +
        "Callout(tone: info|ok|warn|err, title, body?), Sparkline(points, label?, value?, delta?, tone?), " +
        "Accordion(title, \$expanded, children, subtitle?), TabPanel(tabs, \$activeIdx, children), " +
        "OptionCard(title, \$selected, value, subtitle?, badge?, onChange?), ProgressStepper(steps, activeIndex). " +
        "Для разбора списка по одному пункту используй FocusQueue(title, tasks, choices, \$index, \$answers), tasks и choices — массивы строк, \$index = 0, \$answers = []. " +
        "Решения локальны, для передачи их агенту добавь отдельную кнопку с @ToAssistant. " +
        "Для перевода денег покажи только черновик TransferDraft(recipient, bank, account, \$amount, currency, fee?, quotedAmount?). " +
        "recipient = имя и только последние четыре цифры, bank = банк получателя, account = откуда, \$amount = строка с суммой, currency = знак валюты. " +
        "Не угадывай реквизиты. Если неизвестны адресат, банк или источник, уточни. Для выбора из известных вариантов используй SegmentedControl. " +
        "Только для известной фиксированной комиссии передай её числом вместе с исходной суммой quotedAmount. Не запрашивай полный номер карты, PIN, CVV или код. " +
        "Без внешних действий, ссылок, команд, обещаний оплаты и статуса успеха. Пользователь открывает свой банк сам. " +
        "ShowWhen(condition, children) — отобрази блоки по условию, например ShowWhen(\$pickup, [address]). " +
        "Scene(kind) — иллюстрация из каталога kazan, kazan_dusk, meal, meeting, delivery, hotel, hotel_dusk. " +
        "Flight(from, to, departure, arrival, duration, price?, scene?) — все строки, цена с валютой. " +
        "Connection(label) — время пересадки. PriceSummary(label, amount, unit, \$draft, budget?, updated?) — сумма и бюджет числами, unit — знак валюты, \$draft — отдельная пустая строка. " +
        "Выбирай простейшую форму. Один рейс — Flight с уместной сценой, стыковка — Flight, Connection, Flight без картинок. " +
        "Сравнение — Scene по теме, MetricGrid, OptionCard или TabPanel. Не больше одной иллюстрации за ответ. " +
        "Для подбора свяжи компоненты общими переменными. Объявляй начальные значения до root, каждый узел с новой строки, ссылайся на узлы по имени. " +
        "Пример синтаксиса (значения только для примера):\n\$slot = \"Утро\"\n\$bag = false\n\$draft = \"\"\nroot = Stack([pick, extra, total])\n" +
        "pick = SegmentedControl([\"Утро\", \"Вечер\"], \$slot)\nextra = SwitchRow(\"Багаж +900 ₽\", \$bag)\n" +
        "total = PriceSummary(\$slot, (\$slot == \"Утро\" ? 4900 : 5600) + (\$bag ? 900 : 0), \"₽\", \$draft, 6000)\n" +
        "Если используешь PriceSummary, передавай null вместо цены в Flight. amount и updated включают все выбранные доплаты. updated передавай только если новая сумма уже известна. Принятие меняет лишь черновик. " +
        "Не выдумывай цены, рейсы и проверки. Для обновления данных предложи отдельное явное действие через ActionButton и Action([@ToAssistant(...)]). " +
        "Действия: @ToAssistant(message, context?) (в message пиши короткую естественную фразу от лица пользователя без JSON и служебных ключей; параметры передавай в context или \$переменных), @OpenUrl(url), @Set(\$var, val), " +
        "@Collapse(summary), @RunPhone(command, args?, confirm?) " +
        "(разрешены только: airpods, volume, modes, proxy, shizuku.reconnect, share, notify, launch). " +
        "Другие компоненты не выдумывай."
