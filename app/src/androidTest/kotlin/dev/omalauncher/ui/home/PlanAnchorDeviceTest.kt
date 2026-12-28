package dev.omalauncher.ui.home

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.MainActivity
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.PlanStepStatus
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PlanAnchorDeviceTest {
    @Test fun titleStaysUnderTouchWhileStepsExpand() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val controller = DeckScrollController()
        val expanded = mutableStateOf(false)
        val reduced = mutableStateOf(false)
        val steps = mutableStateOf((1..3).map { PlanStep("$it", "Проверка $it", PlanStepStatus.Completed) })
        val frames = mutableListOf<Int>()
        var height = 0
        fun toggle() = instrumentation.runOnMainSync {
            controller.beginPlanResize("plan")
            expanded.value = !expanded.value
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        CompositionLocalProvider(LocalReduceMotion provides reduced.value) {
                            LazyColumn(Modifier.fillMaxSize(), state = controller.listState, reverseLayout = true) {
                                item { Spacer(Modifier.height(240.dp)) }
                                item(key = "plan") {
                                    DeckWorkflowStepperCard(
                                        steps.value, steps.value.last().status == PlanStepStatus.InProgress,
                                        expanded.value, ::toggle, RoundedCornerShape(14.dp),
                                        modifier = controller.planResizeModifier("plan").onGloballyPositioned {
                                            frames.add(it.positionInRoot().y.roundToInt())
                                            height = it.size.height
                                        },
                                    )
                                }
                                item { Spacer(Modifier.height(1200.dp)) }
                            }
                        }
                    }
                }
            }
            fun settle() {
                SystemClock.sleep(650)
                instrumentation.waitForIdleSync()
            }
            settle()
            val collapsed = height
            toggle()
            settle()
            assertTrue("steps must open", height > collapsed)
            toggle()
            SystemClock.sleep(70)
            toggle()
            settle()
            instrumentation.runOnMainSync {
                steps.value = steps.value.take(2) + PlanStep("3", "Проверяем сборку", PlanStepStatus.InProgress)
                reduced.value = true
            }
            settle()
            toggle()
            settle()
            assertTrue("preview", height > collapsed)
            instrumentation.runOnMainSync {
                steps.value = steps.value.take(2) + PlanStep("3", "Сбой", PlanStepStatus.Failed, "Подробности ".repeat(45))
            }
            toggle()
            settle()
            assertTrue("no layouts $frames", frames.size >= 4)
            assertTrue("positions $frames", frames.max() - frames.min() <= 1)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
