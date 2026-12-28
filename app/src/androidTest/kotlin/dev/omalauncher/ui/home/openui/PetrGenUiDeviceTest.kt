package dev.omalauncher.ui.home.openui

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.ui.home.LocalCompactChat
import dev.omalauncher.ui.home.extractOpenUiSources
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.OpenUiBlockKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PetrGenUiDeviceTest {
    @Test fun astraRepliesUseNativeViewsAndShareOneDraft() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val replies = instrumentation.context.assets.open("petr-genui.md").bufferedReader().use { it.readText() }.split("\n===\n")
        assertEquals(11, replies.size)
        assertTrue(replies.first().contains("1 ч 30 мин") && extractOpenUiSources(replies.first()).isEmpty())
        val sources = replies.drop(1).map { extractOpenUiSources(it).single() }
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val current = mutableStateOf(0)
        val compact = mutableStateOf(false)
        val interactions = sources.map { CardInteraction() }
        val actions = mutableListOf<String>()
        lateinit var root: RootForTest
        fun capture(name: String) {
            if (InstrumentationRegistry.getArguments().getString("captureGenUi") != "true") return
            SystemClock.sleep(1400)
            val image = instrumentation.uiAutomation.takeScreenshot()
            activity.cacheDir.resolve("$name.png").outputStream().use {
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            image.recycle()
        }
        fun nodes() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        fun expect(vararg expected: String) {
            val end = SystemClock.uptimeMillis() + 10000
            var texts = emptyList<String>()
            do {
                SystemClock.sleep(80)
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { texts = nodes().mapNotNull(::text) }
                if (texts.containsAll(expected.toList())) return
            } while (SystemClock.uptimeMillis() < end)
            error("Expected ${expected.toList()} in $texts")
        }
        fun tap(label: String) {
            expect(label)
            instrumentation.runOnMainSync {
                val control = nodes().firstNotNullOfOrNull { node ->
                    if (text(node) != label) null else generateSequence(node) { it.parent }
                        .firstOrNull { it.config.contains(SemanticsActions.OnClick) }
                }
                checkNotNull(control) { "No action for $label" }
                check(!control.config.contains(SemanticsProperties.Disabled))
                check(control.config[SemanticsActions.OnClick].action?.invoke() == true)
            }
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    val index = current.value
                    val small = compact.value
                    key(index, small) {
                        OmalauncherExpressiveTheme(assistant = small) {
                            root = LocalView.current as RootForTest
                            val scheme = MaterialTheme.colorScheme
                            val interaction = interactions[index]
                            CompositionLocalProvider(
                                LocalCompactChat provides small,
                                LocalDensity provides Density(LocalDensity.current.density, if (small) 1.65f else 1f),
                            ) {
                                Box(Modifier.fillMaxSize().background(scheme.background).systemBarsPadding()
                                    .verticalScroll(rememberScrollState()).padding(vertical = 32.dp), contentAlignment = Alignment.TopCenter) {
                                    DeckOpenUiBubble(
                                        blockKey = OpenUiBlockKey("astra-$index", 0), interaction = interaction,
                                        source = sources[index], isStreaming = false, savedStateJson = interaction.snapshot,
                                        collapsedSummary = null, approvalMode = ApprovalMode.Safe,
                                        bubbleShape = RoundedCornerShape(18.dp), bubbleFill = scheme.surfaceContainer,
                                        bubbleBorder = scheme.outlineVariant, onSaveState = interaction::save,
                                        onCollapse = {}, onExpand = {}, onContinueConversation = { actions.add(it.agentPrompt) },
                                        onRunPhone = { command, _ -> actions.add(command) },
                                        modifier = Modifier.width(if (small) 232.dp else 324.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            expect("Москва", "Казань", "08:20", "09:50", "4 900 ₽")
            capture("flight")
            current.value = 1
            expect("Уфа", "11:05", "14:10", "Пересадка в Казани · 1 ч 15 мин")
            current.value = 2
            expect("4 900 ₽", "5 600 ₽", "1 ч 35 мин")
            current.value = 3
            val compare = activity.getString(R.string.deck_price_compare)
            val accept = activity.getString(R.string.deck_price_accept)
            val saved = activity.getString(R.string.deck_price_saved)
            expect("19:25", "5 600 ₽", activity.getString(R.string.deck_price_left, "400 ₽"))
            tap("Багаж +900 ₽")
            expect("6 500 ₽", activity.getString(R.string.deck_price_over, "500 ₽"))
            tap(compare)
            expect("6 500 ₽ → 6 800 ₽")
            tap(activity.getString(R.string.assistant_tasks_action_cancel))
            expect(compare)
            tap("Багаж +900 ₽")
            tap("Утро")
            expect("08:20", "4 900 ₽", activity.getString(R.string.deck_price_left, "1 100 ₽"))
            tap("Вечер")
            tap(compare)
            expect("5 600 ₽ → 5 900 ₽")
            capture("quote")
            tap(accept)
            expect("5 900 ₽", saved)
            compact.value = true
            expect("5 900 ₽", saved, "19:25")
            tap("Багаж +900 ₽")
            expect("6 500 ₽", compare)
            compact.value = false
            expect("6 500 ₽", compare)
            current.value = 4
            expect("Говядина", "935 ₽")
            current.value = 5
            tap("17:30")
            expect("Конец рабочего дня")
            current.value = 6
            expect("1 300 ₽")
            tap("Доставка +250 ₽")
            expect("Адрес доставки", "1 550 ₽")
            current.value = 7
            expect("8 100 ₽")
            tap("Завтрак +450 ₽ за ночь")
            expect("7 200 ₽")
            current.value = 8
            val review = activity.getString(R.string.deck_transfer_review)
            val choose = activity.getString(R.string.deck_transfer_choose)
            expect("Анна К. •• 1234", "Север", review)
            capture("transfer")
            tap(review)
            expect(choose, "2 500 ₽")
            tap("Запасной •• 3344")
            expect(review)
            tap(review)
            expect(choose)
            capture("review")
            tap(activity.getString(R.string.deck_transfer_edit))
            expect(review)
            current.value = 9
            expect("1. Выбрать рейс")
            tap("Сделать")
            expect("2. Назначить встречу")
            capture("focus")
            tap("✓ 1")
            expect("✓ Сделать")
            tap("Перенести")
            expect("2. Назначить встречу")
            assertTrue(interactions.last().snapshot.orEmpty().contains("Выбрать рейс — Перенести"))
            assertTrue(actions.isEmpty())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
