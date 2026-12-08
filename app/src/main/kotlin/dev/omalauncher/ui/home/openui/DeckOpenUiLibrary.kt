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
    )

internal val OPENUI_DECK_ACTION_NAMES: Set<String> = setOf("Collapse", "RunPhone")

const val OPENUI_DECK_PROMPT: String =
    "Когда интерактивный мини-интерфейс реально экономит ходы (корзина/чекпоинт, 2x2 статус девайса, график с выбором, форма параметров, быстрый пульт/таймер), можно вернуть один компактный блок ```openui ... ``` на OpenUI Lang (построчно: `root = Stack([...])`). " +
        "На простых вопросах отвечай обычным текстом. Внутри карточки ничего лишнего: без декоративных шапок, эмодзи-заголовков и повторения текста. " +
        "Доступные компоненты (позиционные аргументы): " +
        "Stack(children), ListRow(title, subtitle?, value?), KeyVal(label, value, tone?), " +
        "MetricTile(label, value, status?), MetricGrid(children, columns?), " +
        "StepperRow(title, \$qty, unitPrice?, min?, max?, suffix?), " +
        "SegmentedControl(options, \$selected, onChange?), SwitchRow(label, \$checked, onChange?), " +
        "CheckRow(label, \$checked, onChange?), SliderRow(label, min, max, \$value, step?, suffix?, onChange?), " +
        "BarPoint(label, value, detail?), BarChart(bars, \$selected, suffix?), ShareBar(label, valueLabel, fraction), " +
        "TimerRow(\$seconds, \$running, stepSeconds?), ActionButton(label, action?, emphasis?), " +
        "ActionFooter(label, value, buttonLabel, action?). " +
        "Каждый контрол привязывай к своей \$переменной, чтобы обновлялся точечно. " +
        "Действия: @ToAssistant(message, context?), @OpenUrl(url), @Set(\$var, val), " +
        "@Collapse(summary), @RunPhone(command, args?, confirm?) " +
        "(разрешены только: airpods, volume, modes, proxy, shizuku.reconnect, share, notify, launch). " +
        "Другие компоненты не выдумывай."
