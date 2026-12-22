package app.ivan.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** A swipe turns the page from this distance, or shorter when flung this fast (per second) in the same direction. */
private val SWIPE_DISTANCE = 72.dp
private val FLING_DISTANCE = 24.dp
private val FLING_SPEED = 500.dp

/** True if a drag of [dx] ending with [velocity] turns the page (all in the same unit, velocity per second). */
internal fun swipeTurns(dx: Float, velocity: Float, distance: Float, flingDistance: Float, flingSpeed: Float): Boolean =
    if (velocity * dx < 0 && abs(velocity) >= flingSpeed) false // flung back: changed their mind
    else abs(dx) >= distance || (abs(dx) >= flingDistance && abs(velocity) >= flingSpeed)

/**
 * Sideways swipe through the menu pages ([swipeTarget]): [touch] on the whole menu, so a swipe may also start in its
 * margin; [follow] on the page, which follows the finger at half its way, hardly where there is no page. Vertical
 * scrolling and controls that are dragged themselves keep their touches.
 */
internal class MenuSwipe(val touch: Modifier, val follow: Modifier)

@Composable
internal fun menuSwipe(page: MenuPage, onPage: (MenuPage) -> Unit): MenuSwipe {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dx by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val touch = Modifier.draggable(
        rememberDraggableState { dx += it },
        Orientation.Horizontal,
        onDragStarted = { settle?.cancel(); dx = 0f },
        onDragStopped = { velocity ->
            val turns = with(density) { swipeTurns(dx, velocity, SWIPE_DISTANCE.toPx(), FLING_DISTANCE.toPx(), FLING_SPEED.toPx()) }
            if (turns) swipeTarget(page, forward = dx < 0)?.let(onPage)
            settle = scope.launch { animate(dx, 0f) { v, _ -> dx = v } }
        },
    )
    val follow = Modifier.graphicsLayer {
        translationX = if (dx == 0f) 0f else if (swipeTarget(page, forward = dx < 0) != null) dx * 0.5f else sign(dx) * minOf(abs(dx) * 0.1f, 24.dp.toPx())
    }
    return MenuSwipe(touch, follow)
}
