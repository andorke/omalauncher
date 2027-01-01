package dev.omalauncher.ui.home

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt
import dev.omalauncher.digitalassistant.state.AssistantChoice
import dev.omalauncher.digitalassistant.state.AssistantContent
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.AssistantHistory
import dev.omalauncher.digitalassistant.ui.AssistantHistoryList
import dev.omalauncher.digitalassistant.ui.BottomBlackSpaceContent
import dev.omalauncher.digitalassistant.ui.SidePocketContent
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Appearance
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentSessionHandle
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.CorrectionResult
import dev.omalauncher.voice.DeckAttachment
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
import dev.omalauncher.voice.QueuedPrompt
import dev.omalauncher.voice.QueueState
import dev.omalauncher.voice.VoiceSession
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class ChatCardsDeviceTest {
    @Test fun bottomVoiceControlsStayCenteredAsWordsArrive() = checkVoiceControls(DockEdge.Bottom)

    @Test fun sideVoiceControlsStayCenteredAsWordsArrive() {
        checkVoiceControls(DockEdge.Left)
        checkVoiceControls(DockEdge.Right)
    }

    private fun checkVoiceControls(edge: DockEdge) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(
            Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (inst.targetContext.applicationContext as App).runtime
        val history = AssistantHistory(null)
        val automation = inst.uiAutomation
        val minimum = 48f * activity.resources.displayMetrics.density
        var words by mutableStateOf("")
        var compact by mutableStateOf(false)
        var stops = 0
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null || node.contentDescription?.toString() == label || node.text?.toString() == label) return node
            for (i in 0 until node.childCount) find(node.getChild(i), label)?.let { return it }
            return null
        }
        try {
            inst.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                            val density = LocalDensity.current
                            CompositionLocalProvider(
                                LocalDensity provides Density(density.density, if (compact) 1.5f else 1f),
                                LocalReduceMotion provides compact,
                            ) {
                                val state = AssistantOverlayState(
                                    visible = true, dock = edge, mode = PresentationMode.Listening,
                                    content = AssistantContent(liveTranscript = words),
                                )
                                if (edge != DockEdge.Bottom) {
                                    SidePocketContent(
                                        {}, 186.dp, history, runtime, {}, state, {}, {}, {}, {},
                                        {}, {}, {}, { stops++ }, { _, _ -> },
                                        modifier = Modifier.widthIn(max = if (edge == DockEdge.Left) 160.dp else 186.dp),
                                    )
                                } else BottomBlackSpaceContent(
                                    history, {}, runtime, { _, _ -> }, state, { 0f }, {}, {}, {},
                                    {}, {}, {}, {}, { stops++ }, { _, _ -> }, {}, {}, {}, {}, {},
                                    modifier = if (compact) Modifier.widthIn(max = 320.dp) else Modifier,
                                )
                            }
                        }
                    }
                }
            }
            var origin: Rect? = null
            for (text in listOf("", "Пётр", "Пётр, покажи мне дорогу домой. ".repeat(18))) {
                inst.runOnMainSync {
                    words = text
                    compact = text.length > 100
                }
                inst.waitForIdleSync()
                automation.waitForIdle(300, 5000)
                if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
                val caption = text.trim().ifBlank { activity.getString(dev.omalauncher.R.string.prompt_listening) }
                val deadline = SystemClock.uptimeMillis() + 5000
                var root = automation.rootInActiveWindow
                while (find(root, caption) == null && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(60)
                    if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
                    root = automation.rootInActiveWindow
                }
                val window = checkNotNull(root)
                val label = checkNotNull(find(window, caption)) { "Missing caption for ${text.length} characters" }
                val nodes = listOf(
                    dev.omalauncher.R.string.voice_type,
                    dev.omalauncher.R.string.voice_stop,
                    dev.omalauncher.R.string.voice_send,
                ).map { checkNotNull(find(window, activity.getString(it))) }
                val (type, stop, send) = nodes.map { Rect().also(it::getBoundsInScreen) }
                assertTrue(listOf(type, stop, send).all { it.width() >= minimum - 1 && it.height() >= minimum - 1 })
                assertTrue(type.right < stop.left && stop.right < send.left)
                assertTrue(kotlin.math.abs(Rect().also(window::getBoundsInScreen).centerX() - stop.centerX()) <= 1)
                val captionBounds = Rect().also(label::getBoundsInScreen)
                assertTrue(kotlin.math.abs(captionBounds.centerX() - stop.centerX()) <= 1)
                assertTrue("Caption $captionBounds overlaps stop $stop", captionBounds.bottom <= stop.top)
                assertTrue(kotlin.math.abs(type.centerY() - stop.centerY()) <= 1)
                assertTrue(kotlin.math.abs(send.centerY() - stop.centerY()) <= 1)
                assertEquals(text.isNotEmpty(), nodes.last().isEnabled)
                if (origin != null) assertEquals(origin, stop)
                origin = stop
                if (text.isEmpty()) assertTrue(nodes[1].performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            assertEquals(1, stops)
        } finally {
            inst.runOnMainSync { activity.finish() }
        }
    }

    @Test fun aSuggestionWaitsForTheDraftAndSnoozesOnce() {
        org.junit.Assume.assumeTrue(android.os.Build.MODEL.contains("sdk", true))
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val activity = inst.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val coordinator = runtime.assistantTasks
        val state = coordinator.store.snapshot()
        val hub = AgentHub(listOf(AgentTabSpec("flight", "Flight", "test", "/root")), launcher = { _, _, _ -> null })
        val tab = requireNotNull(hub.activeTab)
        val controller = DeckScrollController()
        val topic = "Review the test inbox"
        val rule = dev.omalauncher.assistant.FollowRule(suggest = topic)
        val automation = inst.uiAutomation
        fun find(text: String): AccessibilityNodeInfo? {
            fun locate(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null || node.text?.toString() == text || node.contentDescription?.toString() == text) return node
                for (i in 0 until node.childCount) locate(node.getChild(i))?.let { return it }
                return null
            }
            if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
            return locate(automation.rootInActiveWindow)
        }
        fun await(test: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 30000L
            while (!test()) {
                check(SystemClock.uptimeMillis() < end) { "suggestion not ready, shown=${coordinator.uiState.followThrough.shown.size}" }
                SystemClock.sleep(120)
            }
        }
        try {
            coordinator.store.updateState { it.copy(
                settings = it.settings.copy(quietStartHour = 0, quietEndHour = 0),
                followThrough = dev.omalauncher.assistant.FollowThrough(rules = mapOf("all" to rule)),
            ) }
            coordinator.refreshState()
            inst.runOnMainSync {
                hub.appendUser(tab.bin, "Previous conversation")
                tab.draft = "Typing"
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize()) {
                            AgentTabFeed(tab, hub, controller, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false }, runtime = runtime)
                        }
                    }
                }
            }
            await { find("Previous conversation") != null }
            SystemClock.sleep(2300)
            assertTrue(coordinator.uiState.followThrough.shown.isEmpty())
            inst.runOnMainSync { tab.draft = "" }
            await { find(topic) != null }
            assertEquals(1, coordinator.uiState.followThrough.shown.size)
            val later = activity.getString(R.string.assistant_tasks_action_later)
            await { find(later) != null }
            val button = generateSequence(find(later)) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await { coordinator.uiState.followThrough.history.isNotEmpty() && find(topic) == null }
            assertEquals("Later", coordinator.uiState.followThrough.history.single().action)
            assertFalse(tab.busy)
            assertTrue(tab.queue.isEmpty())
        } finally {
            inst.runOnMainSync { activity.finish() }
            coordinator.store.updateState { state }
            coordinator.refreshState()
        }
    }

    @Test fun outgoingBubbleFollowsTheKeyboardAndKeepsItsMeasuredShape() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val activity = inst.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val automation = inst.uiAutomation
        val tab = checkNotNull(runtime.agentHub.activeTab)
        val original = tab.draft
        val state = LauncherState().apply { agentDeckActive = true }
        val hub = AgentHub(listOf(AgentTabSpec("flight", "Flight", "test", "/root")), launcher = { _, _, _ -> null })
        val chatTab = checkNotNull(hub.activeTab)
        val chat = chatTab.chat
        val controller = DeckScrollController()
        val motion = PromptMotion()
        val view = activity.window.decorView
        val ime = androidx.core.view.WindowInsetsCompat.Type.ime()
        var reduced by mutableStateOf(false)
        fun waitFor(label: String, condition: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 5000
            do {
                var ready = false
                inst.runOnMainSync { ready = condition() }
                if (ready) return
                SystemClock.sleep(16)
            } while (SystemClock.uptimeMillis() < end)
            error("Missing $label")
        }
        fun editor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || node.isEditable) return node
            for (i in 0 until node.childCount) editor(node.getChild(i))?.let { return it }
            return null
        }
        fun accept(text: String, keyboard: Boolean = false, file: Boolean = false): PromptFlight {
            lateinit var sent: PromptFlight
            inst.runOnMainSync {
                val files = if (file) listOf(DeckAttachment.FileItem(
                    "note", context.cacheDir.resolve("note.pdf"), "/note.pdf", "note.pdf", "application/pdf", 4,
                )) else emptyList()
                chat.onUserPrompt(text, attachments = files)
                motion.accepted(chat, chat.state.messages.last { it.role == dev.ai.elements.core.model.Role.USER }.id)
                sent = checkNotNull(motion.flight)
                tab.draft = ""
                if (keyboard) androidx.core.view.WindowCompat.getInsetsController(activity.window, view).hide(ime)
            }
            return sent
        }
        fun submit(text: String, keyboard: Boolean = false, file: Boolean = false): PromptFlight {
            inst.runOnMainSync { tab.draft = text }
            automation.waitForIdle(240, 3000)
            if (keyboard) assertTrue(checkNotNull(editor(automation.rootInActiveWindow)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor("IME visible=$keyboard") {
                val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view) ?: return@waitFor false
                val field = motion.field?.takeIf { it.isAttached } ?: return@waitFor false
                val height = insets.getInsets(ime).bottom
                insets.isVisible(ime) == keyboard && if (keyboard) height > 0 && field.boundsInRoot().bottom <= view.height - height else height == 0
            }
            automation.waitForIdle(240, 3000)
            return accept(text, keyboard, file)
        }
        fun checkFlight(sent: PromptFlight) {
            waitFor("measured bubble") {
                val layer = sent.layer ?: return@waitFor false
                !layer.isReleased && layer.size == sent.target?.size && layer.size.height > 0
            }
            waitFor("landing") { motion.flight == null }
            waitFor("detached layer") { sent.layer == null }
        }
        try {
            inst.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        CompositionLocalProvider(LocalPromptMotion provides motion, LocalReduceMotion provides reduced) {
                            Box(Modifier.fillMaxSize()) {
                                val density = LocalDensity.current
                                val keyboard = WindowInsets.ime
                                val overlap = { keyboard.getBottom(density) }
                                Column(Modifier.fillMaxSize().padding(top = 52.dp, bottom = 36.dp)) {
                                    Box(Modifier.weight(1f)) {
                                        AgentTabFeed(
                                            chatTab, hub, controller, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false },
                                            imeOverlapPx = overlap,
                                        )
                                    }
                                    Column(Modifier.graphicsLayer { translationY = -overlap().toFloat() }) {
                                        PromptBar(runtime, state)
                                    }
                                }
                                PromptFlightOverlay(motion)
                            }
                        }
                    }
                }
            }
            waitFor("input") { motion.field?.isAttached == true }
            checkFlight(submit("Петь, ты тут? 🪿"))
            lateinit var queued: PromptFlight
            inst.runOnMainSync {
                val submission = PromptSubmission(chatTab)
                chatTab.queue += QueuedPrompt("waiting", "А потом покажи маршрут", queuedAtMs = 1L)
                assertTrue(submission.accepted(motion))
                queued = checkNotNull(motion.flight)
            }
            checkFlight(queued)
            inst.runOnMainSync {
                val picked = chatTab.queue.removeAt(0)
                chat.onUserPrompt(picked.text, promptId = picked.id)
            }
            automation.waitForIdle(300, 3000)
            checkFlight(submit("Собери мне лук на корпоратив\nУ меня три тысячи, дресс-код диско.", keyboard = true))
            checkFlight(submit("Проверь, что в файле", file = true))
            checkFlight(submit("Сделай ещё один вариант. ".repeat(11)))
            val first = submit("Ещё один")
            waitFor("first flight") { first.layer != null }
            val second = accept("И последний")
            checkFlight(second)
            assertNull(first.layer)
            val clipped = submit("Очень длинное сообщение\n".repeat(90))
            waitFor("clipped bubble") { motion.flight == null }
            assertEquals(0f, clipped.progress.value)
            inst.runOnMainSync { controller.browseResult() }
            val browsing = submit("Пока читаю историю")
            waitFor("browsing history") { motion.flight == null }
            assertFalse(controller.isFollowing)
            assertEquals(0f, browsing.progress.value)
            inst.runOnMainSync {
                controller.onUserSubmittedPrompt()
                reduced = true
            }
            val instant = submit("Без анимации")
            waitFor("reduced motion") { motion.flight == null }
            assertEquals(0f, instant.progress.value)
            val sent = chat.state.messages.filter { it.role == dev.ai.elements.core.model.Role.USER }
            assertEquals(9, sent.count { it.id != "waiting" })
            assertEquals(1, sent.count { it.id == "waiting" })
        } finally {
            inst.runOnMainSync {
                tab.draft = original
                activity.finish()
            }
        }
    }

    @Test fun questionSurvivesDockChangesAndOnlyOneAnswerIsAccepted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val savedStyle = LauncherStyle.style
        val hub = AgentHub(
            listOf(AgentTabSpec("demo", "Demo", "test", "/root"), AgentTabSpec("other", "Other", "test", "/root")),
            launcher = { _, _, _ -> null },
        )
        val tab = checkNotNull(hub.activeTab)
        val question = VoiceSession.Approval("q", Act(Act.Verb.Tool), "Какой дресс-код?", "", "", "", listOf("Диско", "Деловой"))
        tab.chat.onUserPrompt("Петь, собери лук на корпоратив до трёх тысяч")
        tab.chat.onText("Соберу комплект. Осталось уточнить одну деталь.")
        tab.chat.onPlanUpdate(listOf(
            PlanStep("1", "Проверить бюджет", PlanStepStatus.Completed),
            PlanStep("2", "Подобрать одежду", PlanStepStatus.InProgress),
        ))
        tab.approvals.add(question)
        tab.chat.onQuestion(question)
        val history = AssistantHistory(tab)
        val controller = DeckScrollController()
        var edge by mutableStateOf<DockEdge?>(null)
        val rendered = AtomicReference<Pair<Appearance, DockEdge?>>()
        val content = AssistantContent(
            approval = AssistantApprovalPrompt("q", question.label, "", allowAlways = false, isQuestion = true),
            choices = question.choices.orEmpty().map { AssistantChoice(it, it) },
        )
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 5000
            while (!condition() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(32)
            assertTrue("Timed out waiting for the chat to settle", condition())
            instrumentation.waitForIdleSync()
        }
        fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
            if (node == null || node.text?.toString() == text) return node
            for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
            return null
        }
        fun click(label: String) {
            waitFor { find(automation.rootInActiveWindow, label)?.isVisibleToUser == true }
            val text = checkNotNull(find(automation.rootInActiveWindow, label))
            val button = generateSequence(text) { it.parent }.first { it.isClickable }
            assertTrue(button.isVisibleToUser && button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        val dock = edge
                        val theme = LauncherStyle.appearance
                        LaunchedEffect(theme, dock) {
                            withFrameNanos { rendered.set(theme to dock) }
                        }
                        val large = LauncherStyle.isNothing
                        val density = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(density.density, if (large) 1.4f else 1f),
                            LocalLayoutDirection provides if (large) LayoutDirection.Rtl else LayoutDirection.Ltr,
                            LocalReduceMotion provides large,
                        ) {
                            Box(Modifier.fillMaxSize().padding(vertical = 44.dp), contentAlignment = Alignment.BottomCenter) {
                                if (dock == null) {
                                    AgentTabFeed(tab, hub, controller, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false })
                                } else {
                                    val state = AssistantOverlayState(visible = true, dock = dock, mode = PresentationMode.Approval, content = content)
                                    if (dock == DockEdge.Bottom) {
                                        BottomBlackSpaceContent(
                                            history, {}, runtime, { _, _ -> }, state, { 0f }, {}, {}, {},
                                            {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {},
                                        )
                                    } else {
                                        SidePocketContent(
                                            {}, 238.dp, history, runtime, {}, state, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> },
                                            Modifier.widthIn(max = 238.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            for (appearance in Appearance.entries) {
                for (dock in listOf(null, DockEdge.Left, DockEdge.Bottom, DockEdge.Right, null)) {
                    instrumentation.runOnMainSync {
                        LauncherStyle.style = savedStyle.with(Style.APPEARANCE, appearance.id)
                        edge = dock
                    }
                    waitFor { rendered.get() == (appearance to dock) }
                    automation.waitForIdle(200, 4000)
                    if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
                    waitFor { find(automation.rootInActiveWindow, "Диско")?.isVisibleToUser == true }
                    val root = automation.rootInActiveWindow
                    val choice = checkNotNull(find(root, "Диско")) { "Missing response in $appearance / $dock" }
                    val bounds = Rect().also(choice::getBoundsInScreen)
                    assertTrue("Choice is off screen in $appearance / $dock", choice.isVisibleToUser && !bounds.isEmpty)
                    assertNotNull(find(root, question.label))
                    assertNull(find(root, activity.getString(dev.omalauncher.R.string.mascot_act_thinking)))
                }
            }
            val choice = checkNotNull(find(automation.rootInActiveWindow, "Диско"))
            val bounds = Rect().also(choice::getBoundsInScreen)
            val tap = automation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
            waitFor { tab.approvals.isEmpty() }
            instrumentation.runOnMainSync { hub.answerQuestion(question.id, "Деловой", tab.bin) }
            assertEquals(1, tab.transcript.count { it.who == "you" && it.text == "Диско" })
            assertFalse(tab.transcript.any { it.who == "you" && it.text == "Деловой" })

            val free = question.copy(id = "free", label = "Какой размер?", choices = emptyList())
            instrumentation.runOnMainSync {
                tab.approvals.add(free)
                tab.chat.onQuestion(free)
            }
            instrumentation.waitForIdleSync()
            automation.waitForIdle(200, 4000)
            fun editable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null || node.isEditable || node.className == "android.widget.EditText" ||
                    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return node
                for (i in 0 until node.childCount) editable(node.getChild(i))?.let { return it }
                return null
            }
            waitFor { editable(automation.rootInActiveWindow) != null }
            val window = automation.rootInActiveWindow
            val field = checkNotNull(editable(window)) {
                "Missing edit field: question visible=${find(window, free.label) != null}, " +
                    "hint visible=${find(window, activity.getString(dev.omalauncher.R.string.device_control_reply_hint)) != null}, " +
                    "items=${controller.listState.layoutInfo.visibleItemsInfo.map { it.key }}"
            }
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            automation.waitForIdle(200, 4000)
            waitFor { editable(automation.rootInActiveWindow)?.isFocused == true }
            val focused = checkNotNull(editable(automation.rootInActiveWindow))
            assertTrue(focused.isFocused)
            assertTrue(focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "XL")
            }))
            automation.waitForIdle(200, 4000)
            click(activity.getString(dev.omalauncher.R.string.voice_send))
            assertEquals(1, tab.transcript.count { it.who == "you" && it.text == "XL" })

            val permission = VoiceSession.Approval("ask", Act(Act.Verb.Tool), "Разрешить действие?", "", "", "test", guarded = true)
            instrumentation.runOnMainSync {
                LauncherStyle.style = savedStyle
                tab.chat.onDone(null, false)
                tab.chat.onUserPrompt("Проверь доступ")
                tab.approvals.add(permission)
                tab.chat.onAsk(permission)
            }
            val deny = activity.getString(dev.omalauncher.R.string.deck_deny)
            waitFor { find(automation.rootInActiveWindow, deny) != null }
            assertNull(find(automation.rootInActiveWindow, activity.getString(dev.omalauncher.R.string.deck_always)))
            instrumentation.runOnMainSync { hub.selectTab("other") }
            waitFor { find(automation.rootInActiveWindow, deny) == null }
            assertSame(permission, tab.approvals.single())
            instrumentation.runOnMainSync { hub.selectTab(tab.bin) }
            click(deny)
            assertTrue(tab.approvals.isEmpty())

            val missing = DeckAttachment.FileItem(
                "file", context.cacheDir.resolve("missing-test.pdf"), "/missing-test.pdf", "missing-test.pdf", "application/pdf", 4,
            )
            instrumentation.runOnMainSync {
                tab.chat.onDone(null, true)
                tab.chat.onUserPrompt("Открой файл", attachments = listOf(missing))
            }
            click(missing.displayName)
            val unavailable = activity.getString(dev.omalauncher.R.string.deck_file_unavailable)
            waitFor { find(automation.rootInActiveWindow, unavailable) != null }
            instrumentation.runOnMainSync {
                tab.chat.onText("Успел проверить размер.")
                tab.chat.onFailed("Нет связи")
            }
            val retry = activity.getString(dev.omalauncher.R.string.deck_action_retry)
            waitFor { find(automation.rootInActiveWindow, retry) != null }
            click(activity.getString(dev.omalauncher.R.string.deck_error_dismiss))
            assertNull(tab.chat.state.error)
            assertEquals("Успел проверить размер.", tab.chat.state.messages.last().text)

            instrumentation.runOnMainSync {
                repeat(40) {
                    tab.chat.onUserPrompt("Вариант ${it + 1}")
                    tab.chat.onText("Цена ${1000 + it} ₽")
                    tab.chat.onDone(null, false)
                }
                tab.chat.onUserPrompt("Сравни цены")
                tab.chat.onText("Самый доступный")
            }
            instrumentation.waitForIdleSync()
            automation.waitForIdle(300, 4000)
            val list = controller.listState
            waitFor { list.layoutInfo.totalItemsCount >= 81 }
            instrumentation.runOnMainSync {
                controller.browseResult()
                list.requestScrollToItem(20, 15)
            }
            instrumentation.waitForIdleSync()
            automation.waitForIdle(300, 4000)
            fun anchor() = list.layoutInfo.visibleItemsInfo.minBy { it.offset }.let { it.key to it.offset }
            waitFor { list.firstVisibleItemIndex >= 19 }
            assertTrue(list.firstVisibleItemIndex >= 19)
            val reading = anchor()
            instrumentation.runOnMainSync { tab.chat.onText(" — первый вариант. ".repeat(120)) }
            waitFor { controller.hasUnreadBelow }
            instrumentation.waitForIdleSync()
            automation.waitForIdle(300, 4000)
            assertEquals(reading, anchor())
        } finally {
            instrumentation.runOnMainSync {
                LauncherStyle.style = savedStyle
                activity.finish()
            }
        }
    }

    @Test fun toolGroupReopensWithTheSameKeysAndNoUnreadMessages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val hub = AgentHub(listOf(AgentTabSpec("tools", "Tools", "test", "/root")), launcher = { _, _, _ -> null })
        val tab = checkNotNull(hub.activeTab)
        val controller = DeckScrollController()
        val list = controller.listState
        val label = activity.getString(dev.omalauncher.R.string.deck_tools_steps, 3)
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || node.text?.contains(label) == true) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        fun toggle() {
            automation.waitForIdle(320, 3000)
            val text = checkNotNull(find(automation.rootInActiveWindow)) { "Missing $label" }
            val button = generateSequence(text) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        fun visibleSteps(expected: Int): List<Any> {
            val end = SystemClock.uptimeMillis() + 4000
            while (true) {
                val keys = list.layoutInfo.visibleItemsInfo.map { it.key }
                val steps = keys.filter { it.toString().startsWith("tool-") }
                if (steps.size == expected) return steps
                check(SystemClock.uptimeMillis() < end) { "Expected $expected visible steps, got $keys" }
                SystemClock.sleep(16)
            }
        }
        try {
            instrumentation.runOnMainSync {
                tab.chat.onUserPrompt("Проверь файлы")
                repeat(3) {
                    tab.chat.onStep(Act(Act.Verb.Read, "file$it"), "read $it", sub = false, callId = "id$it")
                    tab.chat.onStepUpdate(callId = "id$it", error = null, done = true)
                }
                tab.chat.onText("Готово")
                tab.chat.onDone(null, false)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize().padding(vertical = 48.dp)) {
                            AgentTabFeed(tab, hub, controller, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false })
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            android.os.Trace.beginSection("deckToolGroup")
            try {
                toggle()
                val keys = visibleSteps(3)
                toggle()
                visibleSteps(0)
                toggle()
                assertEquals(keys, visibleSteps(3))
                automation.waitForIdle(300, 3000)
                assertFalse(controller.hasUnreadBelow)
            } finally {
                android.os.Trace.endSection()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun queuedTasksCanSteerAndResumeInOrderInBothDeckWidths() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(
            Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val automation = inst.uiAutomation
        fun nodes(text: String): List<AccessibilityNodeInfo> {
            if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
            val matches = mutableListOf<AccessibilityNodeInfo>()
            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null) return
                if (node.text?.toString() == text) matches += node
                for (i in 0 until node.childCount) walk(node.getChild(i))
            }
            walk(automation.rootInActiveWindow)
            return matches
        }
        fun await(text: String, count: Int = 1) {
            val end = SystemClock.uptimeMillis() + 7000
            while (nodes(text).size != count && SystemClock.uptimeMillis() < end) SystemClock.sleep(80)
            assertEquals(text, count, nodes(text).size)
        }
        fun tap(label: Int) {
            val text = activity.getString(label)
            await(text)
            val button = generateSequence(nodes(text).single()) { it.parent }.first { it.isClickable }
            assertTrue(text, button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            inst.waitForIdleSync()
        }
        try {
            for (width in listOf(390, 280)) {
                val sent = mutableListOf<String>()
                val edits = mutableListOf<String>()
                lateinit var emit: (List<LinkEvent>) -> Unit
                val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/root")), launcher = { _, _, onEvents ->
                    emit = onEvents
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) { sent += text }
                        override fun correct(id: String, text: String): Boolean {
                            edits += text
                            emit(listOf(LinkEvent.CorrectionSent(id), LinkEvent.Correction(id, CorrectionResult.Accepted)))
                            return true
                        }
                        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                        override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                        override fun sendCancel() = error("Interrupted the active turn")
                        override fun close() = Unit
                    }
                })
                val tab = checkNotNull(hub.activeTab)
                val scroll = DeckScrollController()
                inst.runOnMainSync {
                    hub.sendPrompt("Сравни маршруты")
                    hub.sendPrompt("Без пересадок")
                    activity.setContent {
                        OmalauncherExpressiveTheme {
                            Box(Modifier.widthIn(max = width.dp).fillMaxSize().padding(vertical = 48.dp)) {
                                AgentTabFeed(tab, hub, scroll, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false })
                            }
                        }
                    }
                }
                await(activity.getString(R.string.deck_then))
                tap(R.string.deck_queue_send_now)
                await("Без пересадок")
                assertEquals(listOf("Без пересадок"), edits)
                inst.runOnMainSync {
                    hub.sendPrompt("Покажи время в пути")
                    hub.sendPrompt("Сравни цены")
                }
                for (position in 1..2) await(activity.getString(R.string.deck_queue_position, position, 2))
                inst.runOnMainSync { emit(listOf(LinkEvent.Done(error = "offline"))) }
                await(activity.getString(R.string.assistant_tasks_status_paused), 2)
                tap(R.string.deck_queue_resume)
                assertEquals(listOf("Сравни маршруты", "Покажи время в пути"), sent)
                await(activity.getString(R.string.deck_then))
                inst.runOnMainSync { emit(listOf(LinkEvent.Done())) }
                await("Сравни цены")
                await(activity.getString(R.string.deck_then), 0)
                assertEquals(listOf("Сравни маршруты", "Покажи время в пути", "Сравни цены"), sent)
                assertTrue(tab.queue.isEmpty())
                inst.runOnMainSync {
                    emit(listOf(LinkEvent.Done()))
                    hub.closeAll()
                }
            }
        } finally {
            inst.runOnMainSync { activity.finish() }
        }
    }

    @Test fun correctionStatusTracksTheSameBubbleUntilTheAgentReplies() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val activity = runner.startActivitySync(
            Intent(runner.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "test", "/root")), launcher = { _, _, _ -> null })
        val tab = requireNotNull(hub.activeTab)
        val message = QueuedPrompt("followup", "Объясни по шагам", queuedAtMs = 1)
        val scroll = DeckScrollController()
        val automation = runner.uiAutomation
        fun count(node: AccessibilityNodeInfo?, text: String): Int {
            node ?: return 0
            return (if (node.text?.toString() == text) 1 else 0) +
                (0 until node.childCount).sumOf { count(node.getChild(it), text) }
        }
        try {
            runner.runOnMainSync {
                tab.queue.add(message)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.widthIn(max = 280.dp).fillMaxSize().padding(vertical = 48.dp)) {
                            AgentTabFeed(tab, hub, scroll, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false })
                        }
                    }
                }
            }
            for ((phase, label) in listOf(
                QueueState.Queued to R.string.deck_then,
                QueueState.Waiting to R.string.deck_waiting_to_send,
                QueueState.Sending to R.string.deck_sending,
                QueueState.Sent to R.string.deck_sent_waiting,
                QueueState.Unknown to R.string.deck_uncertain,
                QueueState.Refused to R.string.deck_rejected,
            )) {
                runner.runOnMainSync { tab.queue[0] = message.copy(delivery = phase) }
                val text = activity.getString(label)
                val until = SystemClock.uptimeMillis() + 4000
            while (count(automation.rootInActiveWindow, text) == 0 && SystemClock.uptimeMillis() < until) {
                SystemClock.sleep(60)
                if (Build.VERSION.SDK_INT >= 33) automation.clearCache()
            }
                val root = automation.rootInActiveWindow
                assertEquals(phase.name, 1, count(root, text))
                assertEquals(phase.name, 1, count(root, message.text))
                assertEquals(phase.name, 0, count(root, activity.getString(R.string.voice_send)))
            }
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }

    @Test fun deliveredReplyTypesInDeckAndBothPocketsWithoutReplayingHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val runtime = (context.applicationContext as App).runtime
        val hub = AgentHub(listOf(AgentTabSpec("type", "Type", "test", "/root")), launcher = { _, _, _ -> null })
        val tab = checkNotNull(hub.activeTab)
        val outfit = "нашёл чёрный пиджак, рубашку и туфли. " +
            "Весь комплект стоит две тысячи восемьсот рублей. На оставшиеся деньги можно купить носки."
        var reply = ""
        fun read(node: AccessibilityNodeInfo?): String? {
            node ?: return null
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty() && text.startsWith("Пётр ") && reply.startsWith(text)) return text
            for (i in 0 until node.childCount) read(node.getChild(i))?.let { return it }
            return null
        }
        fun checkReply(animated: Boolean, label: String) {
            val end = SystemClock.uptimeMillis() + 5000
            var previous = ""
            while (SystemClock.uptimeMillis() < end) {
                val text = read(automation.rootInActiveWindow)
                if (text != null) {
                    assertTrue("$label lost the prefix", text.startsWith(previous))
                    if (text == reply) {
                        assertEquals(label, animated, previous.isNotEmpty())
                        return
                    }
                    previous = text
                }
                SystemClock.sleep(24)
            }
            fail("$label stopped at $previous")
        }
        fun show(dock: DockEdge?, reduced: Boolean = false) {
            val controller = DeckScrollController()
            val history = AssistantHistory(tab)
            instrumentation.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        CompositionLocalProvider(LocalReduceMotion provides reduced) {
                            Box(Modifier.fillMaxSize().padding(vertical = 48.dp)) {
                                if (dock == null) {
                                    AgentTabFeed(tab, hub, controller, {}, true, null, { null }, { _, _ -> }, {}, {}, { _, _ -> false })
                                } else {
                                    val side = dock != DockEdge.Bottom
                                    AssistantHistoryList(history, runtime, {},
                                        Modifier.widthIn(max = if (side) 238.dp else 360.dp), pocket = side)
                                }
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            automation.waitForIdle(160, 3000)
        }
        try {
            for ((index, dock) in listOf(null, DockEdge.Bottom, DockEdge.Right).withIndex()) {
                reply = "Пётр за ${index + 1} мин. $outfit"
                instrumentation.runOnMainSync {
                    tab.chat.reset()
                    tab.chat.onUserPrompt("Сколько стоит комплект?")
                }
                show(dock)
                instrumentation.runOnMainSync {
                    tab.chat.onText(reply)
                    tab.chat.onDone(null, false)
                }
                checkReply(true, "$dock")
            }
            show(null)
            checkReply(false, "history")
            instrumentation.runOnMainSync {
                tab.chat.reset()
                tab.chat.onUserPrompt("Сколько стоит комплект?")
            }
            show(DockEdge.Left, reduced = true)
            instrumentation.runOnMainSync { tab.chat.onText(reply) }
            checkReply(false, "reduced motion")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
