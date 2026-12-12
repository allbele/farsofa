// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.farsofa.vr.R
import app.farsofa.vr.core.HelpContent
import app.farsofa.vr.core.HelpNotice
import app.farsofa.vr.core.HelpOpen
import app.farsofa.vr.core.HelpTopic

/**
 * The help sheet: a list of topics, and one topic at a time. The texts come from [HelpContent], so
 * they can be improved without a new version of the app. [startTopic] opens straight on one topic.
 * [onOpen] is told which native screen a topic's button leads to; the caller closes this sheet.
 */
@Composable
fun HelpSheet(content: HelpContent, startTopic: String?, onOpen: (HelpOpen) -> Unit, onDismiss: () -> Unit) {
    var current by remember { mutableStateOf(startTopic?.let { content.topic(it) }) }
    FsSheet(onDismiss = onDismiss, maxWidth = 760.dp) {
        val topic = current
        if (topic == null) HelpList(content, onPick = { current = it }, onOpen = onOpen, onDismiss = onDismiss)
        else HelpTopicView(topic, onBack = { current = null }, onOpen = onOpen, onDismiss = onDismiss)
    }
}

@Composable
private fun HelpList(content: HelpContent, onPick: (HelpTopic) -> Unit, onOpen: (HelpOpen) -> Unit, onDismiss: () -> Unit) {
    Heading(stringResource(R.string.help_title))
    Spacer(Modifier.height(20.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (topic in content.topics) HelpTopicCard(topic, onClick = { onPick(topic) })
    }
    // The three screens the old help menu led to stay reachable even if a downloaded file leaves out their topics.
    val missing = listOf(HelpOpen.ConsoleGuide, HelpOpen.ControllerGuide, HelpOpen.Report).filter { want -> content.topics.none { it.open == want } }
    for (screen in missing) {
        Spacer(Modifier.height(10.dp))
        FsLink(openLabel(screen), { onOpen(screen) })
    }
    Spacer(Modifier.height(18.dp))
    Mute(stringResource(R.string.help_contact), size = 15.sp)
    Spacer(Modifier.height(20.dp))
    SheetButtons { FsButton(stringResource(R.string.bar_close), onDismiss, kind = FsKind.Ghost) }
}

@Composable
private fun HelpTopicCard(topic: HelpTopic, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    // The headset's pointer hovers before it clicks, so the same ring as for the buttons tells which card it is on.
    val hovered by source.collectIsHoveredAsState()
    FsCard(
        Modifier.fillMaxWidth()
            .clip(shape)
            .let { if (focused || hovered) it.border(3.dp, Fs.screen, shape) else it }
            .clickable(source, LocalIndication.current, role = Role.Button, onClick = onClick),
        padding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
    ) {
        Column {
            Text(topic.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (topic.summary.isNotEmpty()) Mute(topic.summary, Modifier.padding(top = 4.dp), size = 16.sp)
        }
    }
}

@Composable
private fun HelpTopicView(topic: HelpTopic, onBack: () -> Unit, onOpen: (HelpOpen) -> Unit, onDismiss: () -> Unit) {
    FsLink(stringResource(R.string.help_back), onBack)
    Spacer(Modifier.height(6.dp))
    Heading(topic.title)
    Spacer(Modifier.height(14.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (paragraph in topic.body) Mute(paragraph, size = 18.sp)
    }
    if (topic.steps.isNotEmpty()) {
        Spacer(Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            topic.steps.forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    StepNumber(index + 1)
                    Text(step, fontSize = 18.sp, lineHeight = 26.sp, modifier = Modifier.weight(1f).padding(top = 6.dp))
                }
            }
        }
    }
    Spacer(Modifier.height(24.dp))
    SheetButtons {
        FsButton(stringResource(R.string.bar_close), onDismiss, kind = FsKind.Ghost)
        topic.open?.let { screen -> FsButton(openLabel(screen), { onOpen(screen) }, kind = FsKind.Primary) }
    }
}

/** The button's words for each native screen, taken from the strings the app already has for them. */
@Composable
private fun openLabel(screen: HelpOpen): String = stringResource(
    when (screen) {
        HelpOpen.ConsoleGuide -> R.string.guide_open
        HelpOpen.ControllerGuide -> R.string.padguide_menu
        HelpOpen.VideoSettings -> R.string.nav_video
        HelpOpen.ControllerSettings -> R.string.nav_controller
        HelpOpen.Report -> R.string.report_open
    },
)

/** A message from the help file, above the console list until closed. */
@Composable
fun HelpNoticeCard(notice: HelpNotice, onClose: () -> Unit) {
    FsCard(Modifier.fillMaxWidth(), outlined = true, padding = PaddingValues(horizontal = 24.dp, vertical = 18.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (notice.title.isNotEmpty()) Text(notice.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                if (notice.body.isNotEmpty()) Mute(notice.body, size = 16.sp)
            }
            FsButton(stringResource(R.string.bar_close), onClose, kind = FsKind.Ghost, small = true)
        }
    }
}

/** Why the microphone permission is about to be asked for; "Not now" leaves the option off. */
@Composable
fun MicRationaleSheet(onContinue: () -> Unit, onLater: () -> Unit) {
    FsSheet(onDismiss = onLater, maxWidth = 640.dp, closesOutside = false) {
        Heading(stringResource(R.string.mic_rationale_title), size = 26.sp)
        Spacer(Modifier.height(12.dp))
        Mute(stringResource(R.string.mic_rationale_body))
        Spacer(Modifier.height(24.dp))
        SheetButtons {
            FsButton(stringResource(R.string.mic_rationale_later), onLater, kind = FsKind.Ghost)
            FsButton(stringResource(R.string.mic_rationale_continue), onContinue, kind = FsKind.Primary)
        }
    }
}

/** Why the Bluetooth permission is about to be asked for. "Not now" leaves the asking for another time, which never comes by itself. */
@Composable
fun BluetoothRationaleSheet(onContinue: () -> Unit, onLater: () -> Unit) {
    FsSheet(onDismiss = onLater, maxWidth = 640.dp, closesOutside = false) {
        Heading(stringResource(R.string.help_bt_title), size = 26.sp)
        Spacer(Modifier.height(12.dp))
        Mute(stringResource(R.string.help_bt_body))
        Spacer(Modifier.height(24.dp))
        SheetButtons {
            FsButton(stringResource(R.string.help_bt_later), onLater, kind = FsKind.Ghost)
            FsButton(stringResource(R.string.help_bt_continue), onContinue, kind = FsKind.Primary)
        }
    }
}
