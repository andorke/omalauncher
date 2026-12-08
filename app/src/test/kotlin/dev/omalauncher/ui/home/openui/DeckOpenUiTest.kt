package dev.omalauncher.ui.home.openui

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
    val bodyRuns = HashMap<String, Int>()
    val lastCounterValues = HashMap<String, Int>()
    var lastTotal: Int = -1

    fun hit(key: String) {
        bodyRuns[key] = (bodyRuns[key] ?: 0) + 1
    }

    fun reset() {
        bindings.clear()
        switches.clear()
        bodyRuns.clear()
        lastCounterValues.clear()
        lastTotal = -1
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

private val ProbeLibrary =
    OpenUILibrary(
        root = ProbeStackComponent,
        components = listOf(ProbeStackComponent, ProbeCounterComponent, ProbeSwitchComponent, ProbeTotalComponent),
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
    }

    @Test
    fun promptAndLibraryStayInSync() {
        val spec = JSONObject(DeckOpenUiLibrary.specJson)
        val components = spec.getJSONObject("components")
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
}
