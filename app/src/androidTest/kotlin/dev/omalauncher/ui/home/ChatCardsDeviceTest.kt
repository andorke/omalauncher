package dev.omalauncher.ui.home

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt
import dev.omalauncher.digitalassistant.state.AssistantChoice
import dev.omalauncher.digitalassistant.state.AssistantContent
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.AssistantHistory
import dev.omalauncher.digitalassistant.ui.BottomBlackSpaceContent
import dev.omalauncher.digitalassistant.ui.SidePocketContent
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Appearance
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.DeckAttachment
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
import dev.omalauncher.voice.VoiceSession
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class ChatCardsDeviceTest {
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
                                            history, {}, runtime, {}, { _, _ -> }, state, { 0f }, {}, {}, {},
                                            {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {},
                                        )
                                    } else {
                                        SidePocketContent(
                                            {}, 238.dp, history, runtime, {}, {}, state, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> },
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
                    assertNull(find(root, context.getString(dev.omalauncher.R.string.mascot_act_thinking)))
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
                    "hint visible=${find(window, context.getString(dev.omalauncher.R.string.device_control_reply_hint)) != null}, " +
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
            click(context.getString(dev.omalauncher.R.string.voice_send))
            assertEquals(1, tab.transcript.count { it.who == "you" && it.text == "XL" })

            val permission = VoiceSession.Approval("ask", Act(Act.Verb.Tool), "Разрешить действие?", "", "", "test", guarded = true)
            instrumentation.runOnMainSync {
                LauncherStyle.style = savedStyle
                tab.chat.onDone(null, false)
                tab.chat.onUserPrompt("Проверь доступ")
                tab.approvals.add(permission)
                tab.chat.onAsk(permission)
            }
            val deny = context.getString(dev.omalauncher.R.string.deck_deny)
            waitFor { find(automation.rootInActiveWindow, deny) != null }
            assertNull(find(automation.rootInActiveWindow, context.getString(dev.omalauncher.R.string.deck_always)))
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
            val unavailable = context.getString(dev.omalauncher.R.string.deck_file_unavailable)
            waitFor { find(automation.rootInActiveWindow, unavailable) != null }
            instrumentation.runOnMainSync {
                tab.chat.onText("Успел проверить размер.")
                tab.chat.onFailed("Нет связи")
            }
            val retry = context.getString(dev.omalauncher.R.string.deck_action_retry)
            waitFor { find(automation.rootInActiveWindow, retry) != null }
            click(context.getString(dev.omalauncher.R.string.deck_error_dismiss))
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
        val label = context.getString(dev.omalauncher.R.string.deck_tools_steps, 3)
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
}
