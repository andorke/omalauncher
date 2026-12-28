package dev.omalauncher.ui.home.openui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIRenderObserver
import com.openui.compose.OpenUIActionEvent
import com.openui.compose.OpenUIActionPlan
import com.openui.compose.OpenUIBinding
import com.openui.compose.OpenUIChildren
import com.openui.compose.OpenUILibrary
import com.openui.compose.OpenUINodeInfo
import com.openui.compose.OpenUIRenderObserver
import com.openui.compose.OpenUISession
import com.openui.compose.OpenUIStateSnapshot
import com.openui.compose.OpenUIView
import com.openui.lang.OpenUIInternalApi
import com.openui.lang.OpenUIValue
import dev.omalauncher.ui.home.DeckContentSegment
import dev.omalauncher.ui.home.DeckRenderBlock
import dev.omalauncher.ui.home.extractOpenUiSources
import dev.omalauncher.ui.home.groupDeckRenderBlocks
import dev.omalauncher.ui.home.parseDeckMarkdownSegments
import dev.omalauncher.ui.home.stripOpenUiBlocks
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.OpenUiBlockKey
import dev.omalauncher.voice.VOICE_PROMPT
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private object ProbeHooks {
    val bindings = HashMap<String, OpenUIBinding<Int>>()
    val switches = HashMap<String, OpenUIBinding<Boolean>>()
    val chips = HashMap<String, OpenUIBinding<List<String>>>()
    val texts = HashMap<String, OpenUIBinding<String>>()
    val bodyRuns = HashMap<String, Int>()
    val lastCounterValues = HashMap<String, Int>()
    var lastChips: List<String> = emptyList()
    var lastText: String = ""
    var lastTotal: Int = -1
    var lastAction: OpenUIActionPlan? = null

    fun hit(key: String) {
        bodyRuns[key] = (bodyRuns[key] ?: 0) + 1
    }

    fun reset() {
        bindings.clear()
        switches.clear()
        chips.clear()
        texts.clear()
        bodyRuns.clear()
        lastCounterValues.clear()
        lastChips = emptyList()
        lastText = ""
        lastTotal = -1
        lastAction = null
    }
}

@OpenUIComponent
@Composable
fun ProbeStack(children: OpenUIChildren) {
    ProbeHooks.hit("ProbeStack")
    children()
}

@OpenUIComponent
@Composable
fun ProbeCounter(
    id: String,
    qty: OpenUIBinding<Int>,
) {
    ProbeHooks.hit("ProbeCounter:$id")
    ProbeHooks.bindings[id] = qty
    ProbeHooks.lastCounterValues[id] = qty.value
}

@OpenUIComponent
@Composable
fun ProbeSwitch(
    id: String,
    checked: OpenUIBinding<Boolean>,
) {
    ProbeHooks.hit("ProbeSwitch:$id")
    ProbeHooks.switches[id] = checked
    checked.value
}

@OpenUIComponent
@Composable
fun ProbeTotal(value: Int) {
    ProbeHooks.hit("ProbeTotal")
    ProbeHooks.lastTotal = value
}

@OpenUIComponent
@Composable
fun ProbeChips(
    id: String,
    tags: OpenUIBinding<List<String>>,
) {
    ProbeHooks.hit("ProbeChips:$id")
    ProbeHooks.chips[id] = tags
    ProbeHooks.lastChips = tags.value
}

@OpenUIComponent
@Composable
fun ProbeText(
    id: String,
    text: OpenUIBinding<String>,
) {
    ProbeHooks.hit("ProbeText:$id")
    ProbeHooks.texts[id] = text
    ProbeHooks.lastText = text.value
}

@OpenUIComponent
@Composable
fun ProbeActionButton(
    label: String,
    action: OpenUIActionPlan? = null,
) {
    ProbeHooks.hit("ProbeActionButton:$label")
    ProbeHooks.lastAction = action
}

private val ProbeLibrary =
    OpenUILibrary(
        root = ProbeStackComponent,
        components =
            listOf(
                ProbeStackComponent,
                ProbeCounterComponent,
                ProbeSwitchComponent,
                ProbeTotalComponent,
                ProbeChipsComponent,
                ProbeTextComponent,
                ProbeActionButtonComponent,
            ),
        actions = listOf(CollapseAction, RunPhoneAction),
    )

private class NoopApplier : AbstractApplier<Any?>(Unit) {
    override fun insertTopDown(
        index: Int,
        instance: Any?,
    ) {}

    override fun insertBottomUp(
        index: Int,
        instance: Any?,
    ) {}

    override fun remove(
        index: Int,
        count: Int,
    ) {}

    override fun move(
        from: Int,
        to: Int,
        count: Int,
    ) {}

    override fun apply(
        block: Any?.(Any?) -> Unit,
        value: Any?,
    ) {}

    override fun onClear() {}
}

private object ImmediateFrameClock : MonotonicFrameClock {
    private var nanos = 0L

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        nanos += 16_000_000L
        return onFrame(nanos)
    }
}

private class StepFrameClock : MonotonicFrameClock {
    private var nanos = 0L
    private val waiters = ArrayList<Pair<(Long) -> Any?, kotlinx.coroutines.CancellableContinuation<Any?>>>()

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            @Suppress("UNCHECKED_CAST")
            waiters += (onFrame as (Long) -> Any?) to (cont as kotlinx.coroutines.CancellableContinuation<Any?>)
        }

    fun advanceFrame(deltaNanos: Long = 32_000_000L) {
        nanos += deltaNanos
        val batch = waiters.toList()
        waiters.clear()
        for ((cb, cont) in batch) {
            if (cont.isActive) {
                cont.resumeWith(runCatching { cb(nanos) })
            }
        }
    }
}

class DeckOpenUiTest {
    @Test
    fun parsesClosedAndStreamingOpenUiFencesWithoutBreakingCodeBlocks() {
        val mixed =
            """
            Вот корзина:

            ```openui
            root = Stack([a])
            a = ListRow("Молоко", "125 ₽")
            ```

            ```kotlin
            val x = 1
            ```
            """.trimIndent()
        val segments = parseDeckMarkdownSegments(mixed)
        assertEquals(3, segments.size)
        assertTrue(segments[0] is DeckContentSegment.Markdown)
        val openUi = segments[1] as DeckContentSegment.OpenUi
        assertTrue(openUi.closed)
        assertTrue(openUi.source.contains("root = Stack([a])"))
        val trailing = segments[2] as DeckContentSegment.Markdown
        assertTrue(trailing.text.contains("```kotlin"))

        val blocks = groupDeckRenderBlocks(emptyList(), segments)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is DeckRenderBlock.Markdown)
        val uiBlock = blocks[1] as DeckRenderBlock.OpenUi
        assertEquals(0, uiBlock.blockIndex)
        assertTrue(uiBlock.closed)
        assertTrue(blocks[2] is DeckRenderBlock.Markdown)

        val streaming = "Смотри:\n```openui\nroot = Stack([a])\na = ListRow(\"Молоко\")"
        val streamBlocks = groupDeckRenderBlocks(emptyList(), parseDeckMarkdownSegments(streaming))
        assertEquals(2, streamBlocks.size)
        val partial = streamBlocks[1] as DeckRenderBlock.OpenUi
        assertFalse(partial.closed)
        assertTrue(partial.source.contains("root = Stack([a])"))

        val emptyStreaming = "```openui\n   "
        assertTrue(parseDeckMarkdownSegments(emptyStreaming).isEmpty())
    }

    @Test
    fun stripsOpenUiBlocksFromSpokenTtsAndExtractsSources() {
        val reply =
            """
            Корзина готова.

            ```openui
            root = Stack([row])
            row = StepperRow("Молоко", ${'$'}milk, 125)
            ```

            Проверь количество.
            """.trimIndent()
        val stripped = stripOpenUiBlocks(reply)
        assertEquals("Корзина готова.\n\nПроверь количество.", stripped)
        assertFalse(VoiceSession.spokenText(reply).contains("StepperRow"))
        assertTrue(VoiceSession.spokenText(reply).contains("Корзина готова"))

        val unclosed = "Минутку.\n```openui\nroot = Stack([a])\na = KeyVal(\"Proxy\", \"38 ms\")"
        assertEquals("Минутку.", stripOpenUiBlocks(unclosed))
        assertEquals("Минутку.", VoiceSession.spokenText(unclosed))

        val sources = extractOpenUiSources(reply)
        assertEquals(1, sources.size)
        assertTrue(sources[0].contains("StepperRow"))
    }

    @Test
    fun projectionPersistsOpenUiStateAndCollapsePerBlockKey() {
        val projection = AgentChatProjection()
        val k0 = OpenUiBlockKey("a-1", 0)
        val k1 = OpenUiBlockKey("a-1", 1)

        projection.saveOpenUiState(k0, """{"milk":3}""")
        projection.saveOpenUiState(k1, """{"anc":"Шумодав"}""")
        projection.collapseOpenUi(k0, "СБП открыт · 1 265 ₽")

        assertEquals("""{"milk":3}""", projection.openUiState(k0))
        assertEquals("""{"anc":"Шумодав"}""", projection.openUiState(k1))
        assertEquals("СБП открыт · 1 265 ₽", projection.openUiCollapsed[k0])
        assertNull(projection.openUiCollapsed[k1])

        projection.expandOpenUi(k0)
        assertNull(projection.openUiCollapsed[k0])
        assertEquals("""{"milk":3}""", projection.openUiState(k0))

        projection.reset()
        assertNull(projection.openUiState(k0))
        assertTrue(projection.openUiCollapsed.isEmpty())
    }

    @Test
    fun actionsEnforceUrlAndPhoneCommandAllowlistAndApprovalMode() {
        assertTrue(DeckOpenUiActions.isAllowedUrl("https://omalauncher.dev"))
        assertTrue(DeckOpenUiActions.isAllowedUrl("http://example.com"))
        assertFalse(DeckOpenUiActions.isAllowedUrl("javascript:alert(1)"))
        assertFalse(DeckOpenUiActions.isAllowedUrl("file:///etc/passwd"))
        assertFalse(DeckOpenUiActions.isAllowedUrl("intent://pay"))

        assertEquals(OpenUiPhoneDecision.Deny, DeckOpenUiActions.evaluatePhoneCommand("shell", listOf("rm -rf /"), false, ApprovalMode.Auto))
        assertEquals(OpenUiPhoneDecision.Deny, DeckOpenUiActions.evaluatePhoneCommand("sms", listOf("read"), false, ApprovalMode.Auto))
        assertEquals(OpenUiPhoneDecision.Deny, DeckOpenUiActions.evaluatePhoneCommand("calls", emptyList(), false, ApprovalMode.Auto))

        assertEquals(OpenUiPhoneDecision.Allow, DeckOpenUiActions.evaluatePhoneCommand("proxy", listOf("status"), false, ApprovalMode.Safe))
        assertEquals(OpenUiPhoneDecision.RequireConfirm, DeckOpenUiActions.evaluatePhoneCommand("proxy", listOf("restart"), false, ApprovalMode.Safe))
        assertEquals(OpenUiPhoneDecision.Allow, DeckOpenUiActions.evaluatePhoneCommand("proxy", listOf("restart"), false, ApprovalMode.Auto))
        assertEquals(OpenUiPhoneDecision.RequireConfirm, DeckOpenUiActions.evaluatePhoneCommand("proxy", listOf("restart"), true, ApprovalMode.Auto))
        assertEquals(OpenUiPhoneDecision.RequireConfirm, DeckOpenUiActions.evaluatePhoneCommand("proxy", listOf("status"), false, ApprovalMode.Ask))

        val event =
            OpenUIActionEvent.ContinueConversation(
                message = "Запустить ночной прогон",
                context = OpenUIValue.from(mapOf("hours" to 5)),
                formName = null,
                formState = OpenUIStateSnapshot.fromJson("""{"hours":5}"""),
            )
        val prompt = DeckOpenUiActions.formatContinuePrompt(event)
        assertTrue(prompt.startsWith("Запустить ночной прогон"))
        assertTrue(prompt.contains("5"))

        val submission = DeckOpenUiActions.formatContinueSubmission(event)!!
        assertEquals(prompt, submission.agentPrompt)
        assertEquals("Запустить ночной прогон", submission.displayText)
        assertFalse(submission.displayText.contains("{"))
        assertFalse(submission.displayText.contains("hours"))

        val dirtyEvent =
            OpenUIActionEvent.ContinueConversation(
                message = "Подтверждаю заказ {\"cart_id\":42,\"confirm\":true}",
                context = OpenUIValue.from(mapOf("cart_id" to 42)),
                formName = "checkout",
                formState = OpenUIStateSnapshot.fromJson("""{"slot":"15-25 мин","door":true}"""),
            )
        val dirtySubmission = DeckOpenUiActions.formatContinueSubmission(dirtyEvent)!!
        assertEquals("Подтверждаю заказ", dirtySubmission.displayText)
        assertTrue(dirtySubmission.agentPrompt.contains("cart_id"))
        assertTrue(dirtySubmission.agentPrompt.contains("15-25 мин"))

        val formOnlyEvent =
            OpenUIActionEvent.ContinueConversation(
                message = "",
                context = OpenUIValue.from(mapOf("total" to 420)),
                formName = "order",
                formState = OpenUIStateSnapshot.fromJson("""{"item":"Молоко 3.2%","slot":"15–25 мин","door":true}"""),
            )
        val formOnlySubmission = DeckOpenUiActions.formatContinueSubmission(formOnlyEvent)!!
        assertEquals("Молоко 3.2% · 15–25 мин", formOnlySubmission.displayText)
        assertFalse(formOnlySubmission.displayText.contains("{"))
        assertTrue(formOnlySubmission.agentPrompt.contains("420"))
    }

    @Test
    fun editsDismissAConfirmationOfPreviousValues() {
        val interaction = CardInteraction()
        val request = RunPhone("volume", listOf("50"))
        interaction.save("""{"level":50}""")
        interaction.ask(request)
        interaction.save("""{"level":25}""")
        assertNull(interaction.pending)
        assertFalse(interaction.begin(request, true))
        interaction.invalidate()
        interaction.save("""{"level":100}""")
        assertEquals("""{"level":25}""", interaction.snapshot)
    }

    @Test
    fun promptAndLibraryStayInSync() {
        val spec = JSONObject(DeckOpenUiLibrary.specJson)
        val components = spec.getJSONObject("components")
        assertEquals(32, OPENUI_DECK_COMPONENT_NAMES.size)
        assertEquals(OPENUI_DECK_COMPONENT_NAMES.size, components.length())
        for (name in OPENUI_DECK_COMPONENT_NAMES) {
            assertTrue("missing component $name in library spec", components.has(name))
            assertTrue("missing component $name in OPENUI_DECK_PROMPT", OPENUI_DECK_PROMPT.contains(name))
        }
        val actions = spec.getJSONObject("actions")
        for (name in OPENUI_DECK_ACTION_NAMES) {
            assertTrue("missing action $name in library spec", actions.has(name))
            assertTrue("missing action $name in OPENUI_DECK_PROMPT", OPENUI_DECK_PROMPT.contains("@$name"))
        }
        assertTrue(VOICE_PROMPT.contains(OPENUI_DECK_PROMPT))
    }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun allFiveScenariosParseWithoutErrorsAgainstDeckLibrary() {
        val scenarios =
            listOf(
                """
                ${'$'}milk = 2
                ${'$'}eggs = 1
                ${'$'}slot = "15–25 мин"
                ${'$'}door = true
                root = Stack([m, e, s, d, f])
                m = StepperRow("Молоко 3.2%", ${'$'}milk, 125, 0, 10, " ₽")
                e = StepperRow("Яйца С0", ${'$'}eggs, 170, 0, 10, " ₽")
                s = SegmentedControl(["15–25 мин", "к 20:00"], ${'$'}slot)
                d = SwitchRow("Оставить у двери", ${'$'}door)
                f = ActionFooter("Итого", "420 ₽", "Оплатить", Action([@ToAssistant("Оплатить"), @Collapse("СБП открыт · 420 ₽")]))
                """.trimIndent(),
                """
                root = Stack([g, b])
                g = MetricGrid([p, sh, dk, bt], 2)
                p = MetricTile("Proxy", "38 ms", "ok")
                sh = MetricTile("Shizuku", "Offline", "err")
                dk = MetricTile("Диск", "18.4 ГБ", "warn")
                bt = MetricTile("Батарея", "74%", "ok")
                b = ActionButton("Поднять Shizuku", Action([@RunPhone("shizuku.reconnect", [], false)]))
                """.trimIndent(),
                """
                ${'$'}day = 4
                root = Stack([ch, s1])
                ch = BarChart([b1, b2], ${'$'}day, " ₽")
                b1 = BarPoint("Пн", 1850, "Продукты")
                b2 = BarPoint("Пт", 5890, "Кафе")
                s1 = ShareBar("Кафе и доставка", "41%", 0.41)
                """.trimIndent(),
                """
                ${'$'}c1 = true
                ${'$'}hours = 5
                ${'$'}mode = "Safe"
                root = Stack([r1, sl, md, go])
                r1 = CheckRow("folder-dock-parity", ${'$'}c1)
                sl = SliderRow("Окно", 1, 8, ${'$'}hours, 1, " ч")
                md = SegmentedControl(["План", "Safe", "Полный"], ${'$'}mode)
                go = ActionButton("Запустить", Action([@ToAssistant("night-shift"), @Collapse("Запланировано")]))
                """.trimIndent(),
                """
                ${'$'}anc = "Шумодав"
                ${'$'}vol = 64
                ${'$'}sec = 1500
                ${'$'}run = false
                root = Stack([kv, seg, sl, tm])
                kv = KeyVal("AirPods Pro 2", "84%", "ok")
                seg = SegmentedControl(["Шумодав", "Прозрачн.", "Выкл"], ${'$'}anc, Action([@RunPhone("airpods", ["anc"], false)]))
                sl = SliderRow("Громкость", 0, 100, ${'$'}vol, 1, "%")
                tm = TimerRow(${'$'}sec, ${'$'}run, 300)
                """.trimIndent(),
            )
        for ((idx, src) in scenarios.withIndex()) {
            var reported = emptyList<com.openui.lang.OpenUIError>()
            val session =
                OpenUISession(
                    library = DeckOpenUiLibrary,
                    onError = { reported = it },
                    coroutineContext = Dispatchers.Unconfined,
                )
            session.replace(src, isStreaming = false)
            assertFalse("scenario $idx failed with errors: $reported", hasFatalOpenUiError(src, reported, false))
            assertTrue("scenario $idx had errors: $reported", reported.isEmpty())
        }
    }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun allV2ComponentsParseWithoutErrorsAgainstDeckLibrary() {
        val scenarios =
            listOf(
                """
                ${'$'}tags = ["Сегодня 19:00", "У двери"]
                ${'$'}note = "Код 42#"
                root = Stack([cal, ch, inp, row])
                cal = Callout("warn", "VPN активен", "Локальный ADB недоступен")
                ch = ChipGroup(["Сегодня 19:00", "Без лука", "У двери"], ${'$'}tags, true)
                inp = TextInput("Комментарий курьеру", ${'$'}note, "Код домофона")
                row = ActionRow([b1, b2])
                b1 = ActionButton("Отмена", Action([@Collapse("Отменено")]), "ghost")
                b2 = ActionButton("Очистить", Action([@RunPhone("proxy", ["status"], false)]), "danger")
                """.trimIndent(),
                """
                ${'$'}open = false
                ${'$'}tab = 0
                ${'$'}ship = "fast"
                root = Stack([sp, acc, tp, o1, o2, ps])
                sp = Sparkline([28, 24, 31, 19, 17, 22, 15, 14], "Пинг 24ч", "14 ms", "-22%", "ok")
                acc = Accordion("Детали доставки", ${'$'}open, [k1], "3 позиции")
                k1 = KeyVal("Доставка", "0 ₽", "ok")
                tp = TabPanel(["Сводка", "Детали"], ${'$'}tab, [p1, p2])
                p1 = KeyVal("Статус", "OK", "ok")
                p2 = KeyVal("Сборка", "75 МБ")
                o1 = OptionCard("Экспресс · 25 мин", ${'$'}ship, "fast", "Курьер рядом", "149 ₽")
                o2 = OptionCard("Обычная · 50 мин", ${'$'}ship, "std", "От 800 ₽", "0 ₽")
                ps = ProgressStepper(["Сборка APK", "Установка", "Проверка Shizuku"], 1)
                """.trimIndent(),
            )
        for ((idx, src) in scenarios.withIndex()) {
            var reported = emptyList<com.openui.lang.OpenUIError>()
            val session =
                OpenUISession(
                    library = DeckOpenUiLibrary,
                    onError = { reported = it },
                    coroutineContext = Dispatchers.Unconfined,
                )
            session.replace(src, isStreaming = false)
            assertFalse("v2 scenario $idx failed with errors: $reported", hasFatalOpenUiError(src, reported, false))
            assertTrue("v2 scenario $idx had errors: $reported", reported.isEmpty())
        }
    }

    @Test
    fun motionTokensRespectSpatialEffectsSplitAndReducedMotion() {
        val snappy = DeckOpenUiMotion.spatialSnappy<Float>(false) as SpringSpec<Float>
        val standard = DeckOpenUiMotion.spatialStandard<Float>(false) as SpringSpec<Float>
        val expressive = DeckOpenUiMotion.spatialExpressive<Float>(false) as SpringSpec<Float>
        val effFast = DeckOpenUiMotion.effectsFast<Float>(false) as SpringSpec<Float>
        val effStd = DeckOpenUiMotion.effectsStandard<Float>(false) as SpringSpec<Float>

        assertTrue(snappy.dampingRatio < 1f)
        assertTrue(standard.dampingRatio < 1f)
        assertTrue(expressive.dampingRatio < 1f)
        assertEquals(1.0f, effFast.dampingRatio)
        assertEquals(1.0f, effStd.dampingRatio)

        assertTrue(DeckOpenUiMotion.spatialSnappy<Float>(true) is SnapSpec<Float>)
        assertTrue(DeckOpenUiMotion.spatialStandard<Float>(true) is SnapSpec<Float>)
        assertTrue(DeckOpenUiMotion.spatialExpressive<Float>(true) is SnapSpec<Float>)
        assertTrue(DeckOpenUiMotion.effectsFast<Float>(true) is SnapSpec<Float>)
        assertTrue(DeckOpenUiMotion.effectsStandard<Float>(true) is SnapSpec<Float>)
    }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun updatingListAndStringBindingsRecomposesOnlyTargetLeaves() =
        runBlocking(ImmediateFrameClock) {
            ProbeHooks.reset()
            val source =
                """
                ${'$'}tags = ["У двери"]
                ${'$'}note = "42#"
                ${'$'}door = true
                root = ProbeStack([ch, tx, sw])
                ch = ProbeChips("tags", ${'$'}tags)
                tx = ProbeText("note", ${'$'}note)
                sw = ProbeSwitch("door", ${'$'}door)
                """.trimIndent()

            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoopApplier(), recomposer)
            try {
                composition.setContent {
                    OpenUIView(
                        source = source,
                        isStreaming = false,
                        library = ProbeLibrary,
                        content = { Content() },
                    )
                }
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                assertEquals(listOf("У двери"), ProbeHooks.lastChips)
                assertEquals("42#", ProbeHooks.lastText)
                val before = ProbeHooks.bodyRuns.toMap()

                ProbeHooks.chips.getValue("tags").value = listOf("У двери", "Без лука")
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                val afterChips = ProbeHooks.bodyRuns.toMap()
                assertEquals(listOf("У двери", "Без лука"), ProbeHooks.lastChips)
                assertEquals((before["ProbeChips:tags"] ?: 0) + 1, afterChips["ProbeChips:tags"])
                assertEquals(before["ProbeText:note"], afterChips["ProbeText:note"])
                assertEquals(before["ProbeSwitch:door"], afterChips["ProbeSwitch:door"])
                assertEquals(before["ProbeStack"], afterChips["ProbeStack"])

                ProbeHooks.texts.getValue("note").value = "Домофон 12"
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                val afterText = ProbeHooks.bodyRuns.toMap()
                assertEquals("Домофон 12", ProbeHooks.lastText)
                assertEquals((afterChips["ProbeText:note"] ?: 0) + 1, afterText["ProbeText:note"])
                assertEquals(afterChips["ProbeChips:tags"], afterText["ProbeChips:tags"])
                assertEquals(afterChips["ProbeSwitch:door"], afterText["ProbeSwitch:door"])
            } finally {
                composition.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun updatingOneBindingRecomposesOnlyAffectedLeavesAndSkipsSiblings() =
        runBlocking(ImmediateFrameClock) {
            ProbeHooks.reset()
            val renderCountsByKey = HashMap<String, Int>()
            val observer =
                object : OpenUIRenderObserver {
                    private fun tag(node: OpenUINodeInfo): String {
                        val id = node.props.firstOrNull { it.first == "id" }?.second?.toJson()?.trim('"')
                        return if (id != null) "${node.typeName}:$id" else node.typeName
                    }

                    override fun didRender(node: OpenUINodeInfo) {
                        val k = tag(node)
                        renderCountsByKey[k] = (renderCountsByKey[k] ?: 0) + 1
                    }

                    override fun didMount(node: OpenUINodeInfo) {}

                    override fun didUnmount(node: OpenUINodeInfo) {}
                }

            val source =
                """
                ${'$'}milk = 2
                ${'$'}eggs = 1
                ${'$'}door = true
                root = ProbeStack([c1, c2, sw, tot])
                c1 = ProbeCounter("milk", ${'$'}milk)
                c2 = ProbeCounter("eggs", ${'$'}eggs)
                sw = ProbeSwitch("door", ${'$'}door)
                tot = ProbeTotal(${'$'}milk * 125 + ${'$'}eggs * 170)
                """.trimIndent()

            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoopApplier(), recomposer)
            try {
                composition.setContent {
                    CompositionLocalProvider(LocalOpenUIRenderObserver provides observer) {
                        OpenUIView(
                            source = source,
                            isStreaming = false,
                            library = ProbeLibrary,
                            content = { Content() },
                        )
                    }
                }
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                assertEquals(420, ProbeHooks.lastTotal)
                assertEquals(2, ProbeHooks.lastCounterValues["milk"])
                val beforeObserver = renderCountsByKey.toMap()
                val beforeBody = ProbeHooks.bodyRuns.toMap()

                ProbeHooks.bindings.getValue("milk").value = 3
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                val afterObserver = renderCountsByKey.toMap()
                val afterBody = ProbeHooks.bodyRuns.toMap()
                assertEquals(3, ProbeHooks.lastCounterValues["milk"])
                assertEquals(545, ProbeHooks.lastTotal)
                assertEquals("milk body runs: before=$beforeBody after=$afterBody", (beforeBody["ProbeCounter:milk"] ?: 0) + 1, afterBody["ProbeCounter:milk"])
                assertEquals("total body runs: before=$beforeBody after=$afterBody", (beforeBody["ProbeTotal"] ?: 0) + 1, afterBody["ProbeTotal"])
                assertEquals("stack must NOT recompose", beforeBody["ProbeStack"], afterBody["ProbeStack"])
                assertEquals("eggs must NOT recompose", beforeBody["ProbeCounter:eggs"], afterBody["ProbeCounter:eggs"])
                assertEquals("door switch must NOT recompose", beforeBody["ProbeSwitch:door"], afterBody["ProbeSwitch:door"])
                assertEquals("observer stack unchanged", beforeObserver["ProbeStack"], afterObserver["ProbeStack"])
                assertEquals("observer eggs unchanged", beforeObserver["ProbeCounter:eggs"], afterObserver["ProbeCounter:eggs"])
                assertEquals("observer door unchanged", beforeObserver["ProbeSwitch:door"], afterObserver["ProbeSwitch:door"])
            } finally {
                composition.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun sessionPoolReusesSessionAcrossScrollDetachPreservesStateAndEvictsLru() =
        runBlocking(ImmediateFrameClock) {
            ProbeHooks.reset()
            val source =
                """
                ${'$'}milk = 2
                root = ProbeStack([c1])
                c1 = ProbeCounter("milk", ${'$'}milk)
                """.trimIndent()
            val pool = OpenUiSessionPool(library = ProbeLibrary, maxEntries = 2, sessionContext = Dispatchers.Unconfined)
            val k1 = OpenUiBlockKey("m1", 0)
            val k2 = OpenUiBlockKey("m2", 0)
            val k3 = OpenUiBlockKey("m3", 0)
            var savedJson: String? = null

            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            try {
                val entry1 =
                    pool.acquire(
                        key = k1,
                        source = source,
                        isStreaming = false,
                        savedStateJson = null,
                        onAction = {},
                        onError = {},
                        onStateUpdate = { savedJson = it.toJson() },
                    )
                val comp1 = Composition(NoopApplier(), recomposer)
                comp1.setContent {
                    OpenUIView(session = entry1.session)
                }
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                assertEquals(2, ProbeHooks.lastCounterValues["milk"])

                ProbeHooks.bindings.getValue("milk").value = 5
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                assertEquals(5, ProbeHooks.lastCounterValues["milk"])
                assertTrue(savedJson.orEmpty().contains("5"))

                comp1.dispose()

                val reacquired =
                    pool.acquire(
                        key = k1,
                        source = source,
                        isStreaming = false,
                        savedStateJson = savedJson,
                        onAction = {},
                        onError = {},
                        onStateUpdate = {},
                    )
                assertTrue(entry1.session === reacquired.session)
                assertEquals(1, pool.createCount)
                assertEquals(1, pool.updateCount)

                val comp2 = Composition(NoopApplier(), recomposer)
                comp2.setContent {
                    OpenUIView(session = reacquired.session)
                }
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()
                assertEquals(5, ProbeHooks.lastCounterValues["milk"])
                comp2.dispose()

                val other = OpenUiSessionPool(library = ProbeLibrary, sessionContext = Dispatchers.Unconfined)
                val sibling = other.acquire(k2, source, false, null, {}, {}, {})
                other.acquire(k1, source, false, null, {}, {}, {})
                val synced = other.acquire(k1, source, false, savedJson, {}, {}, {})
                assertEquals(3, other.createCount)
                assertTrue(sibling === other.acquire(k2, source, false, null, {}, {}, {}))
                assertTrue(synced === other.acquire(k1, source, false, savedJson, {}, {}, {}))
                assertEquals(3, other.updateCount)
                other.clear()

                pool.acquire(k2, source, false, null, {}, {}, {})
                pool.acquire(k3, source, false, null, {}, {}, {})
                assertEquals(2, pool.size)
                assertEquals(3, pool.createCount)

                pool.retainMessageIds(setOf("m3"))
                assertEquals(1, pool.size)
            } finally {
                pool.clear()
                recomposer.cancel()
                job.cancel()
            }
        }

    @OptIn(OpenUIInternalApi::class)
    @Test
    fun pooledSessionDispatchesAndDecodesCollapseAndRunPhoneCustomActions() =
        runBlocking(ImmediateFrameClock) {
            ProbeHooks.reset()
            val source =
                """
                root = ProbeStack([btn])
                btn = ProbeActionButton("Go", Action([@Collapse("Готово · 420 ₽"), @RunPhone("proxy", ["status"], true)]))
                """.trimIndent()
            val decoded = mutableListOf<DeckOpenUiCustomAction>()
            val pool = OpenUiSessionPool(library = ProbeLibrary, sessionContext = Dispatchers.Unconfined)
            val key = OpenUiBlockKey("m-act", 0)
            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val comp = Composition(NoopApplier(), recomposer)
            try {
                val entry =
                    pool.acquire(
                        key = key,
                        source = source,
                        isStreaming = false,
                        savedStateJson = null,
                        onAction = { ev ->
                            if (ev is OpenUIActionEvent.Custom) {
                                DeckOpenUiActions.decodeCustomAction(ev)?.let { decoded += it }
                            }
                        },
                        onError = {},
                        onStateUpdate = {},
                    )
                comp.setContent {
                    OpenUIView(session = entry.session)
                }
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                ProbeHooks.lastAction!!.invoke()
                yield()
                Snapshot.sendApplyNotifications()
                recomposer.awaitIdle()

                assertEquals(2, decoded.size)
                assertEquals(DeckOpenUiCustomAction.CollapseCard("Готово · 420 ₽"), decoded[0])
                assertEquals(
                    DeckOpenUiCustomAction.RunPhoneCommand(RunPhone("proxy", listOf("status"), true)),
                    decoded[1],
                )
            } finally {
                comp.dispose()
                pool.clear()
                recomposer.cancel()
                job.cancel()
            }
        }

    @Test
    fun revealRegistryTracksOneShotRevealsAndPrunesRemovedMessages() {
        val registry = OpenUiRevealRegistry()
        assertFalse(registry.isRevealed("m1:0:bar:4"))
        registry.markRevealed("m1:0:bar:4")
        registry.markRevealed("m2:0:spark:8")
        assertTrue(registry.isRevealed("m1:0:bar:4"))
        assertTrue(registry.isRevealed("m2:0:spark:8"))

        registry.retainMessageIds(setOf("m2"))
        assertFalse(registry.isRevealed("m1:0:bar:4"))
        assertTrue(registry.isRevealed("m2:0:spark:8"))

        registry.clear()
        assertFalse(registry.isRevealed("m2:0:spark:8"))
    }

    @Composable
    private fun IsolatedPulseLeaf(
        onCompose: () -> Unit,
        onState: (androidx.compose.runtime.State<Float>) -> Unit,
    ) {
        onCompose()
        onState(rememberActiveStepPulseState(reduced = false))
    }

    @Test
    fun activeStepPulseDoesNotRecomposeHostAcrossAnimationFrames() {
        val clock = StepFrameClock()
        runBlocking(clock) {
            var hostRuns = 0
            var leafRuns = 0
            lateinit var pulseState: androidx.compose.runtime.State<Float>
            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val comp = Composition(NoopApplier(), recomposer)
            try {
                comp.setContent {
                    hostRuns++
                    IsolatedPulseLeaf(
                        onCompose = { leafRuns++ },
                        onState = { pulseState = it },
                    )
                }
                repeat(2) {
                    yield()
                    clock.advanceFrame(60_000_000L)
                    yield()
                    Snapshot.sendApplyNotifications()
                    yield()
                }
                val baseHostRuns = hostRuns
                val baseLeafRuns = leafRuns
                val sampled = HashSet<Float>()
                repeat(20) {
                    yield()
                    clock.advanceFrame(60_000_000L)
                    yield()
                    Snapshot.sendApplyNotifications()
                    yield()
                    sampled += pulseState.value
                }
                assertEquals(baseHostRuns, hostRuns)
                assertEquals(baseLeafRuns, leafRuns)
                assertTrue("expected pulse animation to advance across frames, got $sampled", sampled.size > 3)
            } finally {
                comp.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }
    }

    @Test
    fun odometerOnlyRollsForChangedDigitsInAnExistingValue() {
        assertFalse(canRollDigits("4 150 ₽", "4 150 ₽"))
        assertTrue(canRollDigits("4 150 ₽", "3 890 ₽"))
        assertTrue(canRollDigits("07:10", "08:00"))
        assertFalse(canRollDigits("999", "1000"))
        assertFalse(canRollDigits("42 kg", "43 kg"))
        assertFalse(canRollDigits("4 ₽", "4 $"))
        assertFalse(canRollDigits("—", "1"))
    }

    @Test
    fun lazyAnimatedFloatStaysIdleOnMountAndAnimatesOnMutation() {
        val clock = StepFrameClock()
        runBlocking(clock) {
            val target = androidx.compose.runtime.mutableFloatStateOf(0f)
            var hostRuns = 0
            lateinit var state: androidx.compose.runtime.State<Float>
            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val comp = Composition(NoopApplier(), recomposer)
            try {
                comp.setContent {
                    hostRuns++
                    state =
                        rememberLazyAnimatedFloatState(
                            target = target.floatValue,
                            reduced = false,
                            spec = DeckOpenUiMotion.spatialStandard(false),
                        )
                }
                repeat(2) {
                    yield()
                    clock.advanceFrame()
                    yield()
                    Snapshot.sendApplyNotifications()
                    yield()
                }
                val idleBaseline = hostRuns
                repeat(5) {
                    yield()
                    clock.advanceFrame()
                    yield()
                    Snapshot.sendApplyNotifications()
                    yield()
                }
                assertEquals(idleBaseline, hostRuns)
                assertEquals(0f, state.value, 0.0001f)

                target.floatValue = 1f
                Snapshot.sendApplyNotifications()
                repeat(6) {
                    yield()
                    clock.advanceFrame(32_000_000L)
                    yield()
                    Snapshot.sendApplyNotifications()
                    yield()
                }
                assertEquals(idleBaseline + 1, hostRuns)
                assertTrue("expected animation to progress toward 1f, got ${state.value}", state.value > 0f)
            } finally {
                comp.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }
    }
}
