// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.ui

import app.farsofa.vr.R
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The one place that names the app's typeface: Lexend, wide and open enough to read at a glance on
 * a panel floating in a headset. It ships inside the app (see third-party/lexend for its licence),
 * as the headset has no font service to fetch one from.
 */
val FarsofaFont: FontFamily = FontFamily(
    Font(R.font.lexend_light, FontWeight.Light),
    Font(R.font.lexend_regular, FontWeight.Normal),
    Font(R.font.lexend_medium, FontWeight.Medium),
    Font(R.font.lexend_semibold, FontWeight.SemiBold),
    Font(R.font.lexend_bold, FontWeight.Bold),
)

/** The palette of the redesign. The names follow the design file so the two can be compared by eye. */
object Fs {
    val deep = Color(0xFF0B0D1F)
    val night = Color(0xFF12142B)
    val cushion = Color(0xFF1E2448)
    val cushion2 = Color(0xFF2A3162)
    val line = Color(0xFF3A4380)
    val cream = Color(0xFFF3EEE4)
    val mute = Color(0xFFA9AFD0)
    val screen = Color(0xFF7AA2FF)
    val sand = Color(0xFFF4B26A)
    val grass = Color(0xFF5FCB9C)
    val runner = Color(0xFFEB6B43)

    /** The failure banner is its own warm family: a dark red-brown with a lighter outline and text. */
    val alarm = Color(0xFF3A211F)
    val alarmLine = Color(0xFF7A3A2C)
    val alarmTitle = Color(0xFFFFD9CC)
    val alarmBody = Color(0xFFE3B9AD)
    val divider = Color(0xFF2C3364)
    val chipTestingBg = Color(0xFF4A3A1E)
}

private val FarsofaColors = darkColorScheme(
    primary = Fs.cream,
    onPrimary = Fs.night,
    secondary = Fs.cushion2,
    onSecondary = Fs.cream,
    background = Fs.night,
    onBackground = Fs.cream,
    surface = Fs.cushion,
    onSurface = Fs.cream,
    surfaceVariant = Fs.cushion2,
    onSurfaceVariant = Fs.mute,
    outline = Fs.line,
    error = Fs.runner,
    onError = Fs.night,
    errorContainer = Fs.alarm,
    onErrorContainer = Fs.alarmTitle,
)

@Composable
fun FarsofaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FarsofaColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = Fs.night, contentColor = Fs.cream) {
            ProvideTextStyle(TextStyle(fontFamily = FarsofaFont)) { content() }
        }
    }
}

// --- Text ---

/** Secondary text: the light grey-blue used for explanations. */
@Composable
fun Mute(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 18.sp,
    color: Color = Fs.mute,
    weight: FontWeight = FontWeight.Light,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text, modifier = modifier, color = color, fontSize = size, fontWeight = weight, textAlign = align,
        lineHeight = size * 1.45f, maxLines = maxLines, overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, size: TextUnit = 30.sp) {
    Text(text, modifier = modifier, fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em, lineHeight = size * 1.15f)
}

// --- Wordmark ---

/**
 * "Fars", a screen, "fa": the app's name with the "o" drawn as a small screen. Everything scales
 * with [size], so the same drawing serves the welcome page and the top bars.
 */
@Composable
fun Wordmark(size: TextUnit, modifier: Modifier = Modifier) {
    val em: Dp = with(LocalDensity.current) { size.toDp() }
    val style = TextStyle(fontFamily = FarsofaFont, fontWeight = FontWeight.ExtraBold, fontSize = size, color = Fs.cream, letterSpacing = (-0.02).em)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("Fars", style = style, maxLines = 1)
        Box(
            Modifier.padding(horizontal = em * 0.03f).offset(y = em * 0.06f).size(em * 0.72f, em * 0.6f)
                .clip(RoundedCornerShape(em * 0.2f)).background(Fs.cream),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(em * 0.72f * 0.56f, em * 0.6f * 0.48f).clip(RoundedCornerShape(em * 0.05f)).background(Fs.screen))
        }
        Text("fa", style = style, maxLines = 1)
    }
}

// --- Buttons ---

enum class FsKind { Primary, Secondary, Ghost, Danger }

/**
 * The app's button. It grows in height when its label wraps instead of cutting it, because some
 * languages need far more room than others, and it always keeps a target the laser pointer can hit.
 */
@Composable
fun FsButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: FsKind = FsKind.Secondary,
    small: Boolean = false,
    minHeight: Dp? = null,
    fontSize: TextUnit? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    val shape = RoundedCornerShape(if (small) 14.dp else 18.dp)
    val (fill, ink) = when (kind) {
        FsKind.Primary -> Fs.cream to Fs.night
        FsKind.Secondary -> Fs.cushion2 to Fs.cream
        FsKind.Ghost -> Color.Transparent to Fs.cream
        FsKind.Danger -> Color.Transparent to Fs.runner
    }
    val outline = when (kind) {
        FsKind.Ghost -> Fs.line
        FsKind.Danger -> Fs.alarmLine
        else -> null
    }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    // The headset's pointer hovers before it clicks: the same ring tells the player which button it is on.
    val hovered by source.collectIsHoveredAsState()
    val ring = if ((focused || hovered) && enabled) BorderStroke(3.dp, Fs.screen) else outline?.let { BorderStroke(2.dp, it) }
    Box(
        modifier
            .heightIn(min = minHeight ?: if (small) 46.dp else 60.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(fill)
            .let { if (ring != null) it.border(ring, shape) else it }
            .clickable(source, LocalIndication.current, enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (small) 20.dp else 30.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            icon?.invoke(ink)
            if (busy) {
                CircularProgressIndicator(Modifier.size(22.dp), color = ink, strokeWidth = 2.5.dp)
            } else {
                Text(
                    text, color = ink, fontSize = fontSize ?: if (small) 16.sp else 20.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The blue ring around whatever a gamepad or the pointer is on. A player holding a console's
 * controller should not need the headset's own to find their way around these screens.
 */
fun Modifier.focusRing(shape: androidx.compose.ui.graphics.Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.hasFocus }.then(if (focused) Modifier.border(3.dp, Fs.screen, shape) else Modifier)
}

/** A text link: blue, no box, but still a full-height target. */
@Composable
fun FsLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 46.dp).focusRing(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, color = Fs.screen, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

// --- Surfaces ---

@Composable
fun FsCard(
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    padding: PaddingValues = PaddingValues(22.dp),
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.clip(shape)
            .let { if (outlined) it.border(2.dp, Fs.cushion2, shape) else it.background(Fs.cushion) }
            .padding(padding),
    ) { content() }
}

@Composable
fun FsChip(text: String, modifier: Modifier = Modifier, small: Boolean = false, background: Color = Fs.cushion2, ink: Color = Fs.cream, dot: Color? = null) {
    Row(
        modifier.height(if (small) 30.dp else 34.dp).clip(RoundedCornerShape(10.dp)).background(background)
            .padding(horizontal = if (small) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (dot != null) Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Text(text, color = ink, fontSize = if (small) 14.sp else 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A menu path as chips with an arrow between them, wrapping onto the next line when the sheet is narrow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FsPath(steps: List<String>, modifier: Modifier = Modifier, small: Boolean = false) {
    val rowHeight = if (small) 30.dp else 34.dp
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { index, step ->
            if (index > 0) Box(Modifier.height(rowHeight), contentAlignment = Alignment.Center) { Text("›", color = Fs.mute, fontSize = 18.sp) }
            FsChip(step, small = small)
        }
    }
}

/** The numbered disc that starts each step of a sequence. */
@Composable
fun StepNumber(number: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(40.dp).clip(CircleShape).background(Fs.cream), contentAlignment = Alignment.Center) {
        Text(number.toString(), color = Fs.night, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

/** On/off switch drawn as in the design. The touch area is taller than the drawing so a pointer can hit it. */
@Composable
fun FsSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val knob by animateDpAsState(if (checked) 33.dp else 5.dp, label = "knob")
    Box(
        modifier.size(72.dp, 46.dp).focusRing(RoundedCornerShape(23.dp)).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(64.dp, 36.dp).clip(RoundedCornerShape(18.dp)).background(if (checked) Fs.screen else Fs.cushion2)) {
            Box(Modifier.offset(x = knob, y = 5.dp).size(26.dp).clip(CircleShape).background(if (checked) Fs.cream else Fs.mute))
        }
    }
}

/** A thin bar showing how far along something is, 0 to 1. */
@Composable
fun FsProgress(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(10.dp).clip(RoundedCornerShape(5.dp)).background(Fs.cushion2)) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                Fs.screen,
                size = Size(size.width * fraction.coerceIn(0f, 1f), size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
            )
        }
    }
}

// --- Icons for the top bar, drawn so no icon library is needed ---

enum class NavIcon { Video, Controller, Help, Account }

@Composable
fun NavIconView(icon: NavIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(20.dp)) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 2f * unit, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        when (icon) {
            NavIcon.Video -> {
                // A screen on its foot.
                drawRoundRect(tint, Offset(3 * unit, 5 * unit), Size(18 * unit, 12 * unit), androidx.compose.ui.geometry.CornerRadius(2.5f * unit), style = stroke)
                drawLine(tint, Offset(8 * unit, 20.5f * unit), Offset(16 * unit, 20.5f * unit), 2f * unit, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            NavIcon.Controller -> {
                drawRoundRect(tint, Offset(2 * unit, 7 * unit), Size(20 * unit, 11 * unit), androidx.compose.ui.geometry.CornerRadius(5 * unit), style = stroke)
                drawLine(tint, Offset(7 * unit, 11 * unit), Offset(7 * unit, 14 * unit), 2f * unit, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(tint, Offset(5.5f * unit, 12.5f * unit), Offset(8.5f * unit, 12.5f * unit), 2f * unit, androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(tint, 1.2f * unit, Offset(16.5f * unit, 12.5f * unit))
            }
            NavIcon.Help -> {
                drawCircle(tint, 9 * unit, Offset(12 * unit, 12 * unit), style = stroke)
                val hook = Path().apply {
                    moveTo(9.6f * unit, 9.6f * unit)
                    cubicTo(9.8f * unit, 7.2f * unit, 14.2f * unit, 7.2f * unit, 14.2f * unit, 9.8f * unit)
                    cubicTo(14.2f * unit, 11.4f * unit, 12 * unit, 11.4f * unit, 12 * unit, 13.6f * unit)
                }
                drawPath(hook, tint, style = stroke)
                drawCircle(tint, 1.1f * unit, Offset(12 * unit, 17 * unit))
            }
            NavIcon.Account -> {
                drawCircle(tint, 4 * unit, Offset(12 * unit, 8 * unit), style = stroke)
                val body = Path().apply {
                    moveTo(4 * unit, 21 * unit)
                    cubicTo(5 * unit, 17 * unit, 8 * unit, 15 * unit, 12 * unit, 15 * unit)
                    cubicTo(16 * unit, 15 * unit, 19 * unit, 17 * unit, 20 * unit, 21 * unit)
                }
                drawPath(body, tint, style = stroke)
            }
        }
    }
}
