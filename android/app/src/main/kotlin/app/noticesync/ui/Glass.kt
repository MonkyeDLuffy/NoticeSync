package app.noticesync.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

private val type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        titleMedium = titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
        bodySmall = bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold)
    )
}

@Composable
fun NoticeTheme(content: @Composable () -> Unit) {
    val palette = lightColorScheme(
        background = Color.White, surface = Color.White, onBackground = Ink, onSurface = Ink,
        primary = CyanInk, onPrimary = Color.White, secondary = CyanInk,
        onSurfaceVariant = Color(0xff526974), outline = Color(0xff819ba6),
        primaryContainer = Color(0xffcaf6e7), onPrimaryContainer = Color(0xff005744),
        tertiaryContainer = Color(0xffffebbd), onTertiaryContainer = Color(0xff764000),
        surfaceContainer = Color(0xfff3fafc), surfaceContainerHigh = Color(0xfff6fcff)
    )
    MaterialTheme(colorScheme = palette, typography = type,
        shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(16.dp),
            medium = RoundedCornerShape(22.dp), large = RoundedCornerShape(26.dp))) {
        Box(Modifier.fillMaxSize().background(Color.White)) { content() }
    }
}

val Ink = Color(0xff082631)
val CyanInk = Color(0xff006578)

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    CompositionLocalProvider(LocalContentColor provides Ink) {
        Column(modifier.shadow(5.dp, shape, ambientColor = Color(0x35468b98),
            spotColor = Color(0x30468b98)).background(Color.White)
            .border(1.dp, Color(0xffdeedf1), shape), content = content)
    }
}

@Composable
fun DialogCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier, content)
}

@Composable
private fun Bubble(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, strong: Boolean,
                   padding: PaddingValues, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .94f else 1f, spring(.62f, 740f), label = "Press")
    val shape = androidx.compose.foundation.shape.CircleShape
    Box(modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
        alpha = if (enabled) 1f else .47f
    }.shadow(4.dp, shape, ambientColor = Color(0x44168eac), spotColor = Color(0x601598b3))
        .clickable(source, LocalIndication.current, enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        WaterLens(Modifier.matchParentSize(), strong, down)
        CompositionLocalProvider(LocalContentColor provides if (strong) Ink else CyanInk) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(Modifier.padding(padding), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, content = content)
            }
        }
    }
}

@Composable
fun GlassButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                content: @Composable RowScope.() -> Unit) =
    Bubble(onClick, modifier.heightIn(min = 52.dp), enabled, true, PaddingValues(14.dp, 9.dp), content)

@Composable
fun GlassTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                    content: @Composable RowScope.() -> Unit) =
    Bubble(onClick, modifier.padding(3.dp).heightIn(min = 42.dp), enabled, false, PaddingValues(11.dp, 6.dp), content)

@Composable
fun GlassOutline(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                 content: @Composable RowScope.() -> Unit) =
    Bubble(onClick, modifier.heightIn(min = 50.dp), enabled, false, PaddingValues(12.dp, 8.dp), content)

@Composable
fun GlassIcon(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
              content: @Composable () -> Unit) =
    Bubble(onClick, modifier.size(48.dp).padding(3.dp), enabled, false, PaddingValues(0.dp)) { content() }

@Composable
fun Modifier.enterPage(): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(185)) }
    return graphicsLayer { translationY = (1 - progress.value) * 14.dp.toPx() }
}

@Composable
fun DockAction(onClick: () -> Unit, modifier: Modifier, strong: Boolean, content: @Composable RowScope.() -> Unit) =
    Bubble(onClick, modifier.heightIn(min = 68.dp), true, strong, PaddingValues(6.dp), content)
