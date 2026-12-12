// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.ui

import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.farsofa.vr.R
import app.farsofa.vr.core.Diagnostics
import app.farsofa.vr.input.PadDetect

/**
 * The name of the gamepad connected to the headset, kept current: it changes when a controller is
 * paired or switched off while the screen is open. Null while there is none.
 */
@Composable
fun rememberPadName(): State<String?> {
    val context = LocalContext.current
    val name = remember { mutableStateOf(PadDetect.connectedName(context)) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) { name.value = PadDetect.connectedName(context) }
            override fun onInputDeviceRemoved(deviceId: Int) { name.value = PadDetect.connectedName(context) }
            override fun onInputDeviceChanged(deviceId: Int) { name.value = PadDetect.connectedName(context) }
        }
        manager.registerInputDeviceListener(listener, null)
        onDispose { manager.unregisterInputDeviceListener(listener) }
    }
    return name
}

/** Why the controller has to be paired with the headset, and how, in three steps. Shown once after the first sign-in, and on request. */
@Composable
fun ControllerGuideDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pad by rememberPadName()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Fs.night, contentColor = Fs.cream) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 36.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Wordmark(30.sp)
                    FsButton(stringResource(R.string.guide_done), onDismiss, kind = FsKind.Primary, small = true)
                }
                Spacer(Modifier.height(24.dp))
                Heading(stringResource(R.string.padguide_title))
                pad?.let { name ->
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.padguide_badge, name),
                        color = Fs.night, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Fs.grass).padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.height(22.dp))
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    GuideCard(1, stringResource(R.string.padguide_step1_title), Modifier.fillMaxWidth(), body = stringResource(R.string.padguide_step1_body)) {
                        PairingAnimation(Modifier.padding(top = 14.dp).size(width = 260.dp, height = 150.dp))
                    }
                    GuideCard(2, stringResource(R.string.padguide_step2_title), Modifier.fillMaxWidth(), body = stringResource(R.string.padguide_step2_body)) {
                        FsButton(stringResource(R.string.padguide_open_bluetooth), { openBluetoothSettings(context) }, Modifier.padding(top = 14.dp), small = true)
                    }
                    GuideCard(3, stringResource(R.string.padguide_step3_title), Modifier.fillMaxWidth(), body = stringResource(R.string.padguide_step3_body))
                }
                Spacer(Modifier.height(16.dp))
                FsCard(Modifier.fillMaxWidth(), outlined = true, padding = PaddingValues(horizontal = 24.dp, vertical = 18.dp)) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = Fs.cream, fontWeight = FontWeight.Medium)) { append(stringResource(R.string.padguide_note_title)) }
                            append(" ")
                            withStyle(SpanStyle(color = Fs.mute, fontWeight = FontWeight.Light)) { append(stringResource(R.string.padguide_note_body)) }
                        },
                        fontSize = 17.sp, lineHeight = 25.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Mute(stringResource(R.string.padguide_other), size = 15.sp)
            }
        }
    }
}

/** Takes the player to the headset's Bluetooth page; where that fails there is nothing more to do than note it. */
private fun openBluetoothSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Diagnostics.event("could not open the Bluetooth settings: ${e.message}")
    }
}

/**
 * Shown before a game starts when no gamepad is connected to the headset. Closes by itself, and the
 * game starts, if one connects while it is open.
 */
@Composable
fun NoControllerSheet(onGuide: () -> Unit, onTouch: () -> Unit, onDismiss: () -> Unit) {
    val pad by rememberPadName()
    if (pad != null) {
        // Keyed on the name so the start runs once, when the controller shows up.
        androidx.compose.runtime.LaunchedEffect(pad) { onTouch() }
        return
    }
    FsSheet(onDismiss = onDismiss, maxWidth = 640.dp) {
        Heading(stringResource(R.string.padguide_warn_title))
        Spacer(Modifier.height(10.dp))
        Mute(stringResource(R.string.padguide_warn_body))
        Spacer(Modifier.height(24.dp))
        SheetButtons {
            FsButton(stringResource(R.string.bar_close), onDismiss, kind = FsKind.Ghost)
            FsButton(stringResource(R.string.padguide_warn_touch), onTouch)
            FsButton(stringResource(R.string.padguide_warn_how), onGuide, kind = FsKind.Primary)
        }
    }
}

/**
 * A controller seen from the front, with the two buttons to hold lit and pulsing, and the light bar
 * around the touchpad flashing fast in the second half of each cycle. A generic outline on purpose:
 * no logo and no symbols of the console's maker.
 */
@Composable
private fun PairingAnimation(modifier: Modifier = Modifier) {
    val cycle = rememberInfiniteTransition(label = "pairing").animateFloat(
        initialValue = 0f, targetValue = 1f, label = "cycle",
        animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing), RepeatMode.Restart),
    )
    Canvas(modifier) {
        val t = cycle.value
        val w = size.width
        val h = size.height
        val body = Fs.cushion2
        val part = Color(0xFF151A3A)
        // Grips first, so the body covers where they join it.
        val gripR = CornerRadius(h * 0.3f, h * 0.3f)
        drawRoundRect(body, Offset(w * 0.08f, h * 0.38f), Size(w * 0.2f, h * 0.6f), gripR)
        drawRoundRect(body, Offset(w * 0.72f, h * 0.38f), Size(w * 0.2f, h * 0.6f), gripR)
        drawRoundRect(body, Offset(w * 0.1f, h * 0.1f), Size(w * 0.8f, h * 0.62f), CornerRadius(h * 0.3f, h * 0.3f))
        // Touchpad, with the light bar as its frame.
        val padTopLeft = Offset(w * 0.38f, h * 0.18f)
        val padSize = Size(w * 0.24f, h * 0.28f)
        val fast = t >= 0.5f
        val on = if (fast) ((t - 0.5f) * 2f * 5f).toInt() % 2 == 0 else false
        drawRoundRect(part, padTopLeft, padSize, CornerRadius(h * 0.05f))
        drawRoundRect(
            if (on) Fs.screen else Fs.line, padTopLeft - Offset(5f, 5f), Size(padSize.width + 10f, padSize.height + 10f),
            CornerRadius(h * 0.07f), style = Stroke(width = 4f),
        )
        // Two sticks.
        drawCircle(part, h * 0.1f, Offset(w * 0.34f, h * 0.62f))
        drawCircle(part, h * 0.1f, Offset(w * 0.66f, h * 0.62f))
        // The two buttons to hold: a short bar left of the touchpad (Create) and a plain disc below it (PS).
        val pulse = 0.55f + 0.45f * (0.5f + 0.5f * kotlin.math.sin(t * 2f * Math.PI.toFloat() * 3f))
        val lit = Fs.sand.copy(alpha = pulse)
        drawLine(lit, Offset(w * 0.30f, h * 0.24f), Offset(w * 0.30f, h * 0.36f), strokeWidth = 7f, cap = StrokeCap.Round)
        drawCircle(lit, h * 0.045f, Offset(w * 0.5f, h * 0.58f))
        // Faint halos so the pulse reads at a distance.
        drawCircle(Fs.sand.copy(alpha = pulse * 0.25f), h * 0.09f, Offset(w * 0.5f, h * 0.58f))
    }
}
