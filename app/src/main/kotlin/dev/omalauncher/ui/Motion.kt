package dev.omalauncher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch

object MotionSpecs {
    val DeckSheetSpring: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 420f)
    val TabPillSpring: SpringSpec<Float> = spring(dampingRatio = 0.72f, stiffness = 520f)
    val FolderMorphSpring: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 460f)
    val PressReboundSpring: SpringSpec<Float> = spring(dampingRatio = 0.56f, stiffness = 580f)
    val CascadeSpring: SpringSpec<Float> = spring(dampingRatio = 0.74f, stiffness = 540f)
}

fun Modifier.tactilePress(
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    hapticOnTap: Boolean = false,
): Modifier =
    composed {
        val scale = remember { Animatable(1f) }
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        this
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .pointerInput(onTap, onLongPress) {
                detectTapGestures(
                    onPress = {
                        scope.launch { scale.animateTo(0.91f, tween(80, easing = FastOutSlowInEasing)) }
                        tryAwaitRelease()
                        scope.launch { scale.animateTo(1f, MotionSpecs.PressReboundSpring) }
                    },
                    onTap = {
                        if (hapticOnTap) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTap()
                    },
                    onLongPress = onLongPress?.let { lp ->
                        {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            lp()
                        }
                    },
                )
            }
    }
