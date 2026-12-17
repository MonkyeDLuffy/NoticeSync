package app.noticesync.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*

// Native takes on React Bits HoldButton, SquishSwitch and TimeWheel.
@Composable
fun HoldDelete(onDelete: () -> Unit) {
    val action by rememberUpdatedState(onDelete)
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (active) .97f else 1f, label = "Hold")
    Box(Modifier.padding(horizontal = 6.dp).height(46.dp).scale(scale).clip(CircleShape)
        .semantics {
            role = Role.Button
            onClick("Confirm deletion") { confirm = true; true }
        }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                active = true
                val fill = scope.launch { progress.animateTo(1f, tween(2000, easing = LinearEasing)) }
                // Real elapsed time also protects users with system animations disabled.
                val released = withTimeoutOrNull(2000L) { waitForUpOrCancellation(); true }
                active = false
                fill.cancel()
                if (released == null) action()
                else scope.launch { progress.animateTo(0f, tween(200)) }
            }
        }, contentAlignment = Alignment.Center) {
        WaterLens(Modifier.matchParentSize(), false, active)
        Box(Modifier.matchParentSize().drawBehind {
            val f = progress.value
            if (f > 0f) {
                val wave = Path().apply {
                    moveTo(0f, 0f)
                    for (i in 0..32) {
                        val t = i / 32f
                        lineTo(size.width * f + 5.dp.toPx() * sin((t * 2 - f * 4) * PI).toFloat(), size.height * t)
                    }
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(wave, Color(0xffff9598))
            }
        })
        Text("Hold to delete", Modifier.padding(horizontal = 14.dp), color = Color(0xff79232b),
            style = MaterialTheme.typography.labelLarge)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete notice?") },
        confirmButton = { GlassButton(onClick = { confirm = false; action() }) { Text("Delete") } },
        dismissButton = { GlassTextButton(onClick = { confirm = false }) { Text("Cancel") } })
}

@Composable
fun SquishSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true,
                 modifier: Modifier = Modifier) {
    val travel = with(LocalDensity.current) { 28.dp.toPx() }
    var drag by remember { mutableStateOf<Float?>(null) }
    val motion = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(drag, checked) {
        motion.animateTo(drag ?: if (checked) 1f else 0f, spring(.58f, 565f))
    }
    val track by animateColorAsState(if (checked) Color(0xff00bdd9) else Color(0xffb7c8ce), label = "Track")
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier.size(64.dp, 48.dp).alpha(if (enabled) 1f else .45f)
        .semantics { contentDescription = label }
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .draggable(rememberDraggableState { delta ->
            drag = ((drag ?: motion.value) + delta / travel).coerceIn(0f, 1f)
        }, Orientation.Horizontal, enabled = enabled, reverseDirection = rtl,
            onDragStarted = { drag = motion.value },
            onDragStopped = { velocity ->
                val next = (drag ?: motion.value) + velocity / travel * .08f > .5f
                drag = null
                if (next != checked) onCheckedChange(next)
            }), contentAlignment = Alignment.Center) {
        Box(Modifier.size(62.dp, 34.dp).clip(CircleShape).background(track).padding(3.dp)) {
            Box(Modifier.size(28.dp).graphicsLayer {
                val x = motion.value.coerceIn(0f, 1f)
                val speed = (abs(motion.velocity) / 10f).coerceAtMost(1f)
                val stretch = (.09f + speed * .31f) * sin(PI * x).toFloat() -
                    (abs(motion.value - x) * 2f).coerceAtMost(.23f)
                translationX = travel * x * if (rtl) -1 else 1
                scaleX = 1 + stretch
                scaleY = 1 - stretch * .4f
            }.shadow(3.dp, CircleShape).background(Color.White))
        }
    }
}

@Composable
fun TimeWheel(hour: Int, minute: Int, use24: Boolean, onChange: (Int, Int) -> Unit) {
    val hours = if (use24) 24 else 12
    val hourList = rememberLazyListState(100 * hours + hour % hours)
    val minuteList = rememberLazyListState(6000 + minute)
    val period = rememberLazyListState(hour / 12)
    val update by rememberUpdatedState(onChange)
    val step = with(LocalDensity.current) { 40.dp.roundToPx() }
    fun index(state: LazyListState) = state.firstVisibleItemIndex +
        if (state.firstVisibleItemScrollOffset * 2 >= step) 1 else 0
    LaunchedEffect(use24) {
        snapshotFlow {
            val h = index(hourList) % hours + if (use24) 0 else index(period) * 12
            h to index(minuteList) % 60
        }.collect { (h, m) -> update(h, m) }
    }
    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(40.dp).background(Color(0xffd6faff), RoundedCornerShape(14.dp)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Drum(hourList, hours * 201, "Hours") {
                val value = it % hours
                (if (!use24 && value == 0) 12 else value).toString().padStart(2, '0')
            }
            Text(":", fontSize = 22.sp)
            Drum(minuteList, 12060, "Minutes") { (it % 60).toString().padStart(2, '0') }
            if (!use24) Drum(period, 2, "Period") { if (it == 0) "AM" else "PM" }
        }
    }
}

@Composable
private fun RowScope.Drum(state: LazyListState, count: Int, label: String, value: (Int) -> String) {
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = label },
        state = state, contentPadding = PaddingValues(vertical = 80.dp),
        flingBehavior = rememberSnapFlingBehavior(state)) {
        items(count) { i ->
            Box(Modifier.fillMaxWidth().height(40.dp).clickable { scope.launch { state.animateScrollToItem(i) } },
                contentAlignment = Alignment.Center) {
                Text(value(i), fontSize = 21.sp, modifier = Modifier.graphicsLayer {
                    val delta = i - state.firstVisibleItemIndex - state.firstVisibleItemScrollOffset / 40.dp.toPx()
                    alpha = (1f - abs(delta) * .4f).coerceIn(.08f, 1f)
                    rotationX = -delta * 22f
                })
            }
        }
    }
}
