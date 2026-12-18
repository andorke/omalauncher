package dev.omalauncher.ui.home.openui

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.MainActivity
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.ui.home.LocalCompactChat
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.OpenUiBlockKey
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiLayoutDeviceTest {
    @Test fun textFitsWhenTheSameCardMovesBetweenPanels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val block = OpenUiBlockKey("layout", 0)
        val interaction = CardInteraction()
        val width = mutableStateOf(324)
        val streaming = mutableStateOf(true)
        val price = "1 234 567,89 ₽"
        val item = "Доставка продуктов к корпоративу с подъёмом на этаж"
        val action = "Подтвердить доставку по новому адресу"
        val longValue = "RU1234567890123456789012345678901234567890"
        val message = "Курьер свяжется с вами за полчаса до прибытия. ".repeat(5).trim()
        val source = """
            ${'$'}quantity = 2
            ${'$'}choice = "fast"
            ${'$'}tab = 0
            ${'$'}mode = "Обычная"
            ${'$'}bar = 0
            ${'$'}seconds = 120
            ${'$'}running = false
            root = Stack([k, l, m, c, a, step, card, tabs, chart, timer, modePicker, footer])
            step = StepperRow("$item", ${'$'}quantity, 250, 1, 10, " ₽")
            card = OptionCard("$item", ${'$'}choice, "fast", "Курьер свяжется с вами", "$price")
            tabs = TabPanel(["Общая информация", "Реквизиты для оплаты"], ${'$'}tab, [t1, t2])
            t1 = KeyVal("Тариф", "Дневной")
            t2 = KeyVal("Зачисление", "Мгновенно")
            chart = BarChart([p1, p2], ${'$'}bar, " ₽")
            p1 = BarPoint("Прошлый понедельник", 500, "Стоимость доставки")
            p2 = BarPoint("Текущая неделя", 700, "Стоимость заказа")
            timer = TimerRow(${'$'}seconds, ${'$'}running, 60)
            modePicker = SegmentedControl(["Обычная", "Экспресс-доставка"], ${'$'}mode)
            footer = ActionFooter("Итоговая стоимость", "$price", "Посмотреть доступные варианты")
            k = KeyVal("$item", "$price")
            l = ListRow("Реквизиты", "$message", "$longValue")
            m = MetricGrid([p, q, r], 3)
            p = MetricTile("Общая стоимость заказа", "$price")
            q = MetricTile("Доставка", "0 ₽")
            r = MetricTile("К возврату", "350 ₽")
            c = Callout("info", "Сроки доставки", "$message")
            a = ActionRow([x, y, z])
            x = ActionButton("$action")
            y = ActionButton("Изменить время")
            z = ActionButton("Отменить заказ")
        """.trimIndent()
        lateinit var root: RootForTest
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        root = LocalView.current as RootForTest
                        val compact = width.value == 232
                        CompositionLocalProvider(
                            LocalCompactChat provides compact,
                            LocalDensity provides Density(LocalDensity.current.density, if (compact) 2f else 1f),
                            LocalLayoutDirection provides if (compact) LayoutDirection.Rtl else LayoutDirection.Ltr,
                        ) {
                            Column(Modifier.systemBarsPadding().width(width.value.dp).verticalScroll(rememberScrollState())) {
                                val scheme = MaterialTheme.colorScheme
                                DeckOpenUiBubble(
                                    blockKey = block,
                                    interaction = interaction,
                                    source = if (streaming.value) source.replace(item, "Предварительная стоимость") else source,
                                    isStreaming = streaming.value,
                                    savedStateJson = interaction.snapshot,
                                    collapsedSummary = null,
                                    approvalMode = ApprovalMode.Auto,
                                    bubbleShape = RoundedCornerShape(16.dp),
                                    bubbleFill = scheme.surface,
                                    bubbleBorder = scheme.outline,
                                    onSaveState = interaction::save,
                                    onCollapse = {},
                                    onExpand = {},
                                    onContinueConversation = {},
                                    onRunPhone = { _, _ -> false },
                                )
                            }
                        }
                    }
                }
            }
            for ((index, size) in listOf(324, 324, 232, 324).withIndex()) {
                instrumentation.runOnMainSync {
                    if (index == 2) {
                        val tab = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).single { node ->
                            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Реквизиты для оплаты" } == true
                        }
                        assertTrue(tab.config[SemanticsActions.OnClick].action?.invoke() == true)
                    }
                    streaming.value = index == 0
                    width.value = size
                }
                val expectedTab = if (index < 2) "Тариф" else "Зачисление"
                val expectedTitle = if (index == 0) "Предварительная стоимость" else item
                val expectedScale = if (size == 232) 2f else 1f
                val end = SystemClock.uptimeMillis() + 5000
                val layouts = mutableListOf<TextLayoutResult>()
                var texts: List<String>
                do {
                    SystemClock.sleep(80)
                    instrumentation.waitForIdleSync()
                    instrumentation.runOnMainSync {
                        layouts.clear()
                        for (node in root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        }
                    }
                    texts = layouts.filter { it.layoutInput.density.fontScale == expectedScale }.map { it.layoutInput.text.text }
                } while ((expectedTab !in texts || expectedTitle !in texts) && SystemClock.uptimeMillis() < end)
                val expected = listOf(
                    expectedTitle, price, longValue, action, message, expectedTab,
                    "Прошлый понедельник", "Посмотреть доступные варианты",
                )
                assertTrue("$size dp missing ${expected - texts.toSet()}", texts.containsAll(expected))
                val clipped = layouts.filter { text ->
                    text.didOverflowHeight || (0 until text.lineCount).any { line ->
                        text.isLineEllipsized(line) ||
                            text.getLineRight(line) - text.getLineLeft(line) > text.size.width + 1
                    }
                }
                assertTrue("$size dp: ${clipped.map { it.layoutInput.text.text }}", clipped.isEmpty())
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
