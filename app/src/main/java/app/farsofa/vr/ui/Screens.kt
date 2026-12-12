// SPDX-License-Identifier: AGPL-3.0-only

@file:OptIn(ExperimentalLayoutApi::class)

package app.farsofa.vr.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import app.farsofa.vr.R
import app.farsofa.vr.console.DiscoveredConsole
import app.farsofa.vr.core.Headset
import app.farsofa.vr.core.Help
import app.farsofa.vr.core.HelpOpen
import app.farsofa.vr.core.Report
import app.farsofa.vr.input.PadMapping
import app.farsofa.vr.input.PadPrefs
import app.farsofa.vr.psn.PsnAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// --- Welcome and sign-in ---

@Composable
fun WelcomeScreen(error: String?, onSignIn: () -> Unit, onBrowserSignIn: () -> Unit, onSample: () -> Unit) {
    // The picture only fits when there is room for it beside the words; on a narrow panel it is left out.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(start = if (wide) 72.dp else 40.dp, end = 40.dp, top = 56.dp, bottom = 32.dp),
            ) {
                Wordmark(if (wide) 76.sp else 56.sp)
                Spacer(Modifier.height(30.dp))
                Heading(stringResource(R.string.welcome_headline), Modifier.widthIn(max = 520.dp), size = 40.sp)
                Spacer(Modifier.height(16.dp))
                Mute(stringResource(R.string.welcome_lead), Modifier.widthIn(max = 500.dp))
                Spacer(Modifier.height(32.dp))
                Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    FsButton(
                        stringResource(R.string.welcome_sign_in), onSignIn, Modifier.fillMaxWidth(),
                        kind = FsKind.Primary, minHeight = 68.dp, fontSize = 22.sp,
                    )
                    FsButton(stringResource(R.string.welcome_sample_short), onSample, Modifier.fillMaxWidth(), kind = FsKind.Ghost)
                }
                Spacer(Modifier.height(12.dp))
                FsLink(stringResource(R.string.welcome_browser_sign_in), onBrowserSignIn, Modifier.widthIn(max = 520.dp))
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, color = Fs.runner, fontSize = 17.sp, modifier = Modifier.widthIn(max = 520.dp))
                }
                Spacer(Modifier.height(22.dp))
                NeedsStrip(Modifier.widthIn(max = 520.dp))
                Spacer(Modifier.height(26.dp))
                // The store asks streaming apps to say so, and that a good connection is needed, when they open.
                Mute(stringResource(R.string.streaming_notice), Modifier.widthIn(max = 520.dp), size = 15.sp)
            }
            if (wide) {
                Box(
                    Modifier.width(600.dp).fillMaxHeight().background(Brush.verticalGradient(listOf(Fs.night, Color(0xFF171A38)))),
                    contentAlignment = Alignment.BottomCenter,
                ) { WelcomeIllustration(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) }
            }
        }
    }
}

/** What to have ready, before the player signs in. Below the buttons so they stay on screen. */
@Composable
private fun NeedsStrip(modifier: Modifier = Modifier) {
    FsCard(modifier.fillMaxWidth(), outlined = true, padding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.help_need_title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Fs.cream)
            for (item in listOf(R.string.help_need_1, R.string.help_need_2, R.string.help_need_3)) {
                Mute("•  " + stringResource(item), size = 15.sp)
            }
        }
    }
}

/** A box to type or paste into, in the design's dark style. */
@Composable
private fun FsTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    isError: Boolean,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Uri,
) {
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(color = Fs.cream, fontSize = 17.sp, fontFamily = FarsofaFont),
        cursorBrush = SolidColor(Fs.screen),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).background(Fs.deep)
                    .border(2.dp, if (isError) Fs.runner else Fs.line, shape).padding(horizontal = 18.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, color = Fs.mute, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        },
    )
}

/**
 * Sign-in through the headset's own browser, for when the embedded page refuses to load. The player
 * signs in there, lands on a blank page, and pastes that page's address here.
 */
@Composable
fun BrowserLoginScreen(busy: Boolean, onOpenBrowser: () -> Unit, onAddress: (String) -> Boolean, onCancel: () -> Unit) {
    var address by remember { mutableStateOf("") }
    var rejected by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 36.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Wordmark(30.sp)
            FsButton(stringResource(R.string.cancel), onCancel, kind = FsKind.Ghost, small = true, enabled = !busy)
        }
        Spacer(Modifier.height(30.dp))
        Heading(stringResource(R.string.browser_login_title))
        Spacer(Modifier.height(26.dp))

        // It is a sequence, so the steps are numbered cards; they sit side by side only when there is room.
        @Composable
        fun stepOne(modifier: Modifier) {
            FsCard(modifier, padding = PaddingValues(28.dp)) {
                Column {
                    StepNumber(1)
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.browser_login_card1_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Mute(stringResource(R.string.browser_login_card1_body))
                    Spacer(Modifier.height(22.dp))
                    FsButton(stringResource(R.string.browser_login_open), onOpenBrowser, enabled = !busy)
                }
            }
        }

        @Composable
        fun stepTwo(modifier: Modifier) {
            FsCard(modifier, padding = PaddingValues(28.dp)) {
                Column {
                    StepNumber(2)
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.browser_login_card2_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Mute(stringResource(R.string.browser_login_card2_body))
                    Spacer(Modifier.height(22.dp))
                    FsTextField(
                        value = address,
                        onChange = { address = it.trim(); rejected = false },
                        placeholder = stringResource(R.string.browser_login_paste),
                        enabled = !busy,
                        isError = rejected,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (rejected) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.browser_login_rejected), color = Fs.runner, fontSize = 16.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    FsButton(
                        stringResource(R.string.browser_login_continue),
                        onClick = { rejected = !onAddress(address) },
                        kind = FsKind.Primary,
                        enabled = address.isNotEmpty() && !busy,
                        busy = busy,
                    )
                }
            }
        }

        BoxWithConstraints {
            if (maxWidth >= 760.dp) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    stepOne(Modifier.weight(1f).fillMaxHeight())
                    stepTwo(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    stepOne(Modifier.fillMaxWidth())
                    stepTwo(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(url: String, busy: Boolean, onCode: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        // Only this strip is ours: the page below belongs to Sony, and the strip says so.
        Row(
            modifier = Modifier.fillMaxWidth().background(Fs.deep).padding(horizontal = 28.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Wordmark(24.sp)
            Mute(stringResource(R.string.login_notice), Modifier.weight(1f), size = 17.sp, weight = FontWeight.Normal, maxLines = 2)
            FsButton(stringResource(R.string.cancel), onCancel, kind = FsKind.Ghost, small = true)
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        // Without this the view is given its content's height, and the sign-in page,
                        // which sizes itself to the window, drew in the top quarter with white below.
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Present as a regular browser; the sign-in page turns embedded web views away.
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            private var delivered = false

                            private fun intercept(target: String?): Boolean {
                                val code = target?.let(PsnAuth::codeFromRedirect) ?: return false
                                if (!delivered) {
                                    delivered = true
                                    onCode(code)
                                }
                                return true
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                intercept(request.url.toString())

                            override fun onPageStarted(view: WebView, target: String?, favicon: Bitmap?) {
                                if (intercept(target)) view.stopLoading()
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
            if (busy) {
                Box(Modifier.fillMaxSize().background(Fs.night), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Fs.cream)
                }
            }
        }
    }
}

// --- Sheets ---

/**
 * A rounded panel over a dimmed screen, for the questions and settings that sit on top of the console
 * list. A tap outside closes it, as the pointer in the headset has nothing like a back button.
 */
@Composable
internal fun FsSheet(
    onDismiss: () -> Unit,
    maxWidth: Dp = 860.dp,
    /** False where a stray click of the pointer beside the sheet would throw away what the player has typed or done so far. */
    closesOutside: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0.72f) }
        Box(
            Modifier.fillMaxSize().pointerInput(closesOutside) { detectTapGestures { if (closesOutside) onDismiss() } }.padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = maxWidth).fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp)).background(Fs.cushion)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 40.dp, vertical = 34.dp),
                content = content,
            )
        }
    }
}

/** A row of buttons pushed to the right edge, wrapping when a language needs more room. */
@Composable
internal fun SheetButtons(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

// --- Console list ---

@Composable
fun ConsoleListScreen(
    rows: List<ConsoleRow>,
    wakingId: String?,
    notice: String?,
    onPlay: (ConsoleRow) -> Unit,
    onPair: (ConsoleRow) -> Unit,
    onForget: (ConsoleRow) -> Unit,
    onRename: (ConsoleRow, String) -> Unit,
    remote: RemoteConsoles,
    onPlayRemote: (RemoteConsole) -> Unit,
    onRefreshRemote: () -> Unit,
    onSample: () -> Unit,
    onLearnPad: () -> Unit,
    onSignOut: () -> Unit,
    /** True right after the first sign-in: the controller guide opens by itself, once the console guide (if shown) is closed. */
    showPadGuideNext: Boolean = false,
    onPadGuideShown: () -> Unit = {},
    /** Plays the console the player tried last, when it is still there to play; null hides the button. */
    onRetry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var controllerOpen by remember { mutableStateOf(false) }
    var videoOpen by remember { mutableStateOf(false) }
    var helpOpen by remember { mutableStateOf(false) }
    // The topic the sheet opens on; null for the list. Read from files, so loaded once per visit to this screen.
    var helpTopic by remember { mutableStateOf<String?>(null) }
    val helpContent = remember { Help.load(context) }
    var closedNotice by remember { mutableStateOf(helpContent.notice?.let { Help.noticeClosed(context, it.id) } ?: true) }
    var accountOpen by remember { mutableStateOf(false) }
    // Shown by itself the first time, while there is no console to play on yet; after that, on request.
    val guidePrefs = remember { context.getSharedPreferences("guide", android.content.Context.MODE_PRIVATE) }
    var guideOpen by remember { mutableStateOf(rows.none { it.registered != null } && !guidePrefs.getBoolean("seen", false)) }
    var padGuideOpen by remember { mutableStateOf(false) }
    // Never on top of another sheet: it waits for the console guide to be closed.
    LaunchedEffect(showPadGuideNext, guideOpen) {
        if (showPadGuideNext && !guideOpen) { padGuideOpen = true; onPadGuideShown() }
    }
    var reportOpen by remember { mutableStateOf(false) }
    if (padGuideOpen) ControllerGuideDialog(onDismiss = { padGuideOpen = false })
    if (reportOpen) ReportDialog(onDismiss = { reportOpen = false })
    if (guideOpen) SetupGuideDialog(
        onDismiss = { guideOpen = false; guidePrefs.edit().putBoolean("seen", true).apply() },
        onNext = { guideOpen = false; guidePrefs.edit().putBoolean("seen", true).apply(); padGuideOpen = true },
    )
    if (videoOpen) VideoDialog(onDismiss = { videoOpen = false })
    if (controllerOpen) ControllerDialog(
        onDismiss = { controllerOpen = false }, onLearnPad = { controllerOpen = false; onLearnPad() },
        onGuide = { controllerOpen = false; padGuideOpen = true },
    )
    if (helpOpen) {
        HelpSheet(
            content = helpContent, startTopic = helpTopic,
            onDismiss = { helpOpen = false },
            onOpen = { screen ->
                helpOpen = false
                when (screen) {
                    HelpOpen.ConsoleGuide -> guideOpen = true
                    HelpOpen.ControllerGuide -> padGuideOpen = true
                    HelpOpen.VideoSettings -> videoOpen = true
                    HelpOpen.ControllerSettings -> controllerOpen = true
                    HelpOpen.Report -> reportOpen = true
                }
            },
        )
    }
    if (accountOpen) {
        FsSheet(onDismiss = { accountOpen = false }, maxWidth = 640.dp) {
            Heading(stringResource(R.string.account_title))
            Spacer(Modifier.height(10.dp))
            Mute(stringResource(R.string.account_body))
            Spacer(Modifier.height(22.dp))
            FsButton(stringResource(R.string.sign_out), { accountOpen = false; onSignOut() }, Modifier.fillMaxWidth(), kind = FsKind.Danger)
            Spacer(Modifier.height(24.dp))
            SheetButtons { FsButton(stringResource(R.string.bar_close), { accountOpen = false }, kind = FsKind.Ghost) }
        }
    }

    val hero = rows.firstOrNull { it.registered != null }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Wordmark(30.sp, Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FsButton(stringResource(R.string.nav_video), { videoOpen = true }, small = true, icon = { NavIconView(NavIcon.Video, it) })
                FsButton(stringResource(R.string.nav_controller), { controllerOpen = true }, small = true, icon = { NavIconView(NavIcon.Controller, it) })
                FsButton(stringResource(R.string.nav_help), { helpTopic = null; helpOpen = true }, small = true, icon = { NavIconView(NavIcon.Help, it) })
                FsButton(stringResource(R.string.nav_account), { accountOpen = true }, small = true, icon = { NavIconView(NavIcon.Account, it) })
            }
        }
        if (notice != null) {
            // Why the last try ended. It has to be impossible to miss: a failure with no reason reads as a broken app.
            Spacer(Modifier.height(22.dp))
            FailureBanner(notice, onRetry, onOther = { guideOpen = true }, onHelp = { helpTopic = "connection"; helpOpen = true })
        }
        val helpNotice = helpContent.notice
        if (helpNotice != null && !closedNotice) {
            Spacer(Modifier.height(22.dp))
            HelpNoticeCard(helpNotice, onClose = { Help.closeNotice(context, helpNotice.id); closedNotice = true })
        }
        Spacer(Modifier.height(if (notice != null) 22.dp else 30.dp))

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Heading(stringResource(R.string.consoles_title), Modifier.weight(1f))
                    FsLink(stringResource(R.string.guide_open), { guideOpen = true }, Modifier.widthIn(max = 380.dp))
                }
            }
            if (rows.isEmpty()) {
                item { SearchingState(onGuide = { guideOpen = true }, onSample = onSample) }
            } else {
                items(rows, key = { it.id }) { row ->
                    ConsoleCard(
                        row, hero = row === hero, compact = notice != null, waking = wakingId == row.id, busy = wakingId != null,
                        onPlay, onPair, onForget, onRename,
                    )
                }
            }

            // The account's consoles are a different list on purpose: here they are known by another
            // identifier than the network's, so they are never merged with the ones above.
            item {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.consoles_remote), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Fs.mute)
                    Mute(stringResource(R.string.consoles_remote_hint), size = 14.sp)
                }
            }
            when (remote) {
                RemoteConsoles.Loading -> item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = Fs.cream, strokeWidth = 3.dp)
                        Spacer(Modifier.width(16.dp))
                        Mute(stringResource(R.string.consoles_remote_loading), Modifier.weight(1f), size = 16.sp)
                    }
                }
                is RemoteConsoles.Failed -> item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.consoles_remote_error, remote.reason), color = Fs.runner, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        FsButton(stringResource(R.string.consoles_remote_retry), onRefreshRemote, kind = FsKind.Ghost, small = true)
                    }
                }
                is RemoteConsoles.Found -> if (remote.consoles.isEmpty()) {
                    item { Mute(stringResource(R.string.consoles_remote_empty), size = 16.sp) }
                } else {
                    items(remote.consoles, key = { "remote-" + it.duid }) { console ->
                        RemoteCard(console, busy = wakingId != null, onPlay = onPlayRemote)
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Mute(stringResource(R.string.streaming_notice), size = 14.sp)
            }
        }
    }
}

/** The red banner after a failed try: what happened, one line of advice, and what to do next. */
@Composable
private fun FailureBanner(notice: String, onRetry: (() -> Unit)?, onOther: () -> Unit, onHelp: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Fs.alarm).border(2.dp, Fs.alarmLine, shape).padding(horizontal = 26.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.notice_title), fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = Fs.alarmTitle)
            Text(notice, fontSize = 17.sp, color = Fs.alarmBody, lineHeight = 24.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onRetry != null) FsButton(stringResource(R.string.consoles_remote_retry), onRetry, kind = FsKind.Primary, small = true)
            FsButton(stringResource(R.string.help_connection), onHelp, kind = FsKind.Secondary, small = true)
            FsButton(stringResource(R.string.notice_other), onOther, kind = FsKind.Ghost, small = true)
        }
    }
}

/** Nothing found on the network yet: a thumbnail with a light sweeping over it, and what to do while waiting. */
@Composable
private fun SearchingState(onGuide: () -> Unit, onSample: () -> Unit) {
    val sweep = rememberInfiniteTransition(label = "sweep").animateFloat(
        initialValue = -0.4f, targetValue = 1f, label = "band",
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
    )
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        val sideBySide = maxWidth >= 820.dp
        @Composable
        fun picture(modifier: Modifier) {
            Box(modifier.aspectRatio(16f / 9f).clip(shape).background(Fs.deep).border(2.dp, Fs.line, shape), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width * 0.38f
                    val x = size.width * sweep.value
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Fs.screen.copy(alpha = 0.28f), Color.Transparent), x, x + w),
                        Offset(x, 0f), Size(w, size.height),
                    )
                }
                Text(stringResource(R.string.consoles_searching_short), color = Fs.mute, fontSize = 18.sp)
            }
        }

        @Composable
        fun words(modifier: Modifier) {
            Column(modifier) {
                Heading(stringResource(R.string.consoles_searching_title))
                Spacer(Modifier.height(12.dp))
                Mute(stringResource(R.string.consoles_searching_body), Modifier.widthIn(max = 520.dp))
                Spacer(Modifier.height(24.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FsButton(stringResource(R.string.guide_open), onGuide, kind = FsKind.Primary)
                    FsButton(stringResource(R.string.welcome_sample_short), onSample, kind = FsKind.Ghost)
                }
            }
        }
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                picture(Modifier.width(420.dp))
                words(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                picture(Modifier.fillMaxWidth(0.7f))
                words(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun StatusLine(dot: Color, text: String, size: Int) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = (size / 2 - 1).dp).size(12.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Fs.mute, fontSize = size.sp, fontWeight = FontWeight.Light, lineHeight = (size * 1.35f).sp, modifier = Modifier.weight(1f, fill = false))
    }
}

/** A console of the account, as PlayStation Network lists it. */
class RemoteConsole(val duid: String, val name: String, val enabled: Boolean)

/** What is known about the account's consoles for playing away from home. */
sealed interface RemoteConsoles {
    data object Loading : RemoteConsoles
    class Failed(val reason: String) : RemoteConsoles
    class Found(val consoles: List<RemoteConsole>) : RemoteConsoles

    companion object {
        /** Reads the library's answer: "ok" and one line per console, or "error" and why. */
        fun parse(lines: Array<String>?): RemoteConsoles {
            if (lines == null || lines.isEmpty()) return Failed("no answer")
            if (lines[0] != "ok") return Failed(lines.getOrElse(1) { "unknown" })
            return Found(lines.drop(1).mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 3 || parts[0].length != 64) null else RemoteConsole(parts[0], parts[1].ifBlank { "PS5" }, parts[2] == "1")
            })
        }
    }
}

@Composable
private fun RemoteCard(console: RemoteConsole, busy: Boolean, onPlay: (RemoteConsole) -> Unit) {
    FsCard(Modifier.fillMaxWidth(), outlined = true, padding = PaddingValues(horizontal = 22.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            ConsoleThumb(SceneState.Absent, Modifier.width(150.dp))
            Column(Modifier.weight(1f)) {
                Text(console.name, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                StatusLine(
                    if (console.enabled) Fs.screen else Fs.mute,
                    stringResource(if (console.enabled) R.string.console_remote_status else R.string.consoles_remote_off), 17,
                )
            }
            FsButton(
                stringResource(R.string.console_play_remote), { onPlay(console) }, Modifier.widthIn(min = 200.dp, max = 280.dp),
                enabled = console.enabled && !busy,
            )
        }
    }
}

@Composable
private fun ConsoleCard(
    row: ConsoleRow,
    hero: Boolean,
    compact: Boolean,
    waking: Boolean,
    busy: Boolean,
    onPlay: (ConsoleRow) -> Unit,
    onPair: (ConsoleRow) -> Unit,
    onForget: (ConsoleRow) -> Unit,
    onRename: (ConsoleRow, String) -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    val state = row.discovered?.state
    val ready = state == DiscoveredConsole.State.READY
    val (dot, statusText) = when {
        waking -> Fs.sand to stringResource(R.string.console_waking)
        ready -> Fs.grass to (row.discovered?.runningApp ?: stringResource(R.string.console_ready))
        state == DiscoveredConsole.State.STANDBY -> Fs.sand to stringResource(R.string.console_standby)
        else -> Fs.mute to stringResource(R.string.console_offline)
    }
    val status = if (row.registered == null) stringResource(R.string.console_status_unlinked, statusText) else statusText
    val big = hero && !compact
    val thumbWidth = when { big -> 300.dp; hero -> 220.dp; else -> 150.dp }

    if (renaming) {
        RenameSheet(
            current = row.name,
            onDismiss = { renaming = false },
            onSave = { name -> renaming = false; onRename(row, name) },
        )
    }

    FsCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 22.dp, vertical = if (hero) 22.dp else 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (hero) 26.dp else 22.dp)) {
            ConsoleThumb(
                when {
                    waking || ready -> SceneState.Ready
                    state == DiscoveredConsole.State.STANDBY -> SceneState.Standby
                    else -> SceneState.Absent
                },
                Modifier.width(thumbWidth),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    row.name, fontSize = if (big) 34.sp else if (hero) 28.sp else 24.sp,
                    fontWeight = if (hero) FontWeight.Bold else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                StatusLine(dot, status, if (hero) 18 else 17)
                if (row.registered != null && !waking) {
                    FlowRow(
                        Modifier.padding(top = if (big) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FsLink(stringResource(R.string.console_rename), { renaming = true }, enabled = !busy)
                        FsLink(stringResource(R.string.console_forget), { onForget(row) }, enabled = !busy)
                    }
                }
            }
            val action = Modifier.widthIn(min = 200.dp, max = 280.dp)
            when {
                row.registered == null ->
                    FsButton(stringResource(R.string.console_pair), { onPair(row) }, action, enabled = !busy)

                waking -> CircularProgressIndicator(Modifier.size(32.dp), color = Fs.cream)

                else ->
                    // An offline console may still be reachable at its last address, so playing stays available.
                    FsButton(
                        stringResource(if (ready) R.string.console_play else R.string.console_wake_and_play),
                        { onPlay(row) },
                        action,
                        kind = if (hero) FsKind.Primary else FsKind.Secondary,
                        minHeight = if (big) 72.dp else null,
                        fontSize = if (big) 24.sp else null,
                        enabled = !busy && (row.discovered != null || row.registered.lastHost != null),
                    )
            }
        }
    }
}

/** Asks for a new label for a paired console. The label lives in this app only. */
@Composable
private fun RenameSheet(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val trimmed = text.trim()
    val valid = trimmed.isNotEmpty() && trimmed.length <= MAX_CONSOLE_NAME

    FsSheet(onDismiss = onDismiss, maxWidth = 640.dp, closesOutside = false) {
        Heading(stringResource(R.string.rename_title))
        Spacer(Modifier.height(10.dp))
        Mute(stringResource(R.string.rename_hint))
        Spacer(Modifier.height(20.dp))
        FsTextField(
            value = text, onChange = { text = it }, placeholder = current, enabled = true,
            // Over the limit is flagged on the box itself; Save stays off until it fits.
            isError = trimmed.length > MAX_CONSOLE_NAME,
            modifier = Modifier.fillMaxWidth(), keyboardType = KeyboardType.Text,
        )
        Spacer(Modifier.height(24.dp))
        SheetButtons {
            FsButton(stringResource(R.string.cancel), onDismiss, kind = FsKind.Ghost)
            FsButton(
                stringResource(R.string.rename_save),
                // A name left as it was changes nothing, so there is nothing to store.
                { if (trimmed == current) onDismiss() else onSave(trimmed) },
                kind = FsKind.Primary, enabled = valid,
            )
        }
    }
}

private const val MAX_CONSOLE_NAME = 40

// --- Report and guide ---

/**
 * Sends the app's diary of its last sessions to the developer, when the player asks. Says what goes
 * and what does not, and afterwards shows the code to quote when asking for help.
 */
@Composable
fun ReportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    FsSheet(onDismiss = { if (!sending) onDismiss() }, maxWidth = 820.dp, closesOutside = false) {
        Heading(stringResource(R.string.report_headline))
        Spacer(Modifier.height(10.dp))
        Mute(stringResource(R.string.report_body))
        Spacer(Modifier.height(20.dp))
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ReportBox(stringResource(R.string.report_included_title), stringResource(R.string.report_included), Fs.grass, Modifier.weight(1f).fillMaxHeight())
            ReportBox(stringResource(R.string.report_excluded_title), stringResource(R.string.report_excluded), Fs.sand, Modifier.weight(1f).fillMaxHeight())
        }
        val sent = code
        if (sent != null) {
            Spacer(Modifier.height(22.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Fs.cushion2).padding(horizontal = 22.dp, vertical = 18.dp)) {
                Text(stringResource(R.string.report_sent), fontSize = 16.sp)
                Text(sent, fontSize = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.14.em)
                Mute(stringResource(R.string.report_sent_hint), size = 15.sp)
            }
        } else if (failed) {
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.report_failed), color = Fs.runner, fontSize = 16.sp)
        }
        Spacer(Modifier.height(24.dp))
        SheetButtons {
            if (sent != null) {
                FsButton(stringResource(R.string.controller_done), onDismiss, kind = FsKind.Primary)
            } else {
                FsButton(stringResource(R.string.cancel), onDismiss, kind = FsKind.Ghost, enabled = !sending)
                FsButton(
                    stringResource(R.string.report_send),
                    onClick = {
                        sending = true
                        failed = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { Report.send(context) } }
                            sending = false
                            result.onSuccess { code = it.ifEmpty { "OK" } }.onFailure { failed = true }
                        }
                    },
                    kind = FsKind.Primary,
                    enabled = !sending,
                    busy = sending,
                )
            }
        }
    }
}

@Composable
private fun ReportBox(title: String, body: String, tint: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Fs.deep).padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text(title, color = tint, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Mute(body, size = 16.sp)
    }
}

/** What has to be switched on at the console before any of this works, in the order it is done. */
@Composable
fun SetupGuideDialog(onDismiss: () -> Unit, onNext: () -> Unit = {}) {
    val steps = stringArrayResource(R.array.guide_steps)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Fs.night, contentColor = Fs.cream) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 36.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Wordmark(30.sp)
                    FsButton(stringResource(R.string.guide_done), onDismiss, kind = FsKind.Primary, small = true)
                }
                Spacer(Modifier.height(24.dp))
                Heading(stringResource(R.string.guide_title))
                Spacer(Modifier.height(6.dp))
                Mute(stringResource(R.string.guide_intro), size = 17.sp)
                Spacer(Modifier.height(22.dp))

                val cards: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> GuideCard(1, stringResource(R.string.guide_card1_title), m, body = steps.getOrElse(0) { "" }) },
                    {
                        m -> GuideCard(
                            2, stringResource(R.string.guide_card2_title), m,
                            path = listOf(R.string.path_settings, R.string.path_system, R.string.path_remote_play, R.string.path_enable_remote).map { stringResource(it) },
                        )
                    },
                    {
                        m -> GuideCard(
                            3, stringResource(R.string.guide_card3_title), m, body = stringResource(R.string.guide_card3_body),
                            path = listOf(R.string.path_settings, R.string.path_system, R.string.path_power_saving, R.string.path_rest_features).map { stringResource(it) },
                        )
                    },
                    {
                        m -> GuideCard(
                            4, stringResource(R.string.guide_card4_title), m, body = stringResource(R.string.guide_card4_body),
                            path = listOf(R.string.path_settings, R.string.path_system, R.string.path_remote_play, R.string.path_link_device).map { stringResource(it) },
                        )
                    },
                )
                BoxWithConstraints {
                    if (maxWidth >= 760.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            for (pair in cards.chunked(2)) {
                                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    for (card in pair) card(Modifier.weight(1f).fillMaxHeight())
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { for (card in cards) card(Modifier.fillMaxWidth()) }
                    }
                }
                Spacer(Modifier.height(16.dp))
                FsCard(Modifier.fillMaxWidth(), outlined = true, padding = PaddingValues(horizontal = 24.dp, vertical = 18.dp)) {
                    val title = stringResource(R.string.guide_note_title)
                    val body = stringResource(R.string.guide_note_body)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = Fs.cream, fontWeight = FontWeight.Medium)) { append(title) }
                            append(" ")
                            withStyle(SpanStyle(color = Fs.mute, fontWeight = FontWeight.Light)) { append(body) }
                        },
                        fontSize = 17.sp, lineHeight = 25.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                FsLink(stringResource(R.string.padguide_next), onNext)
            }
        }
    }
}

@Composable
internal fun GuideCard(
    number: Int, title: String, modifier: Modifier, body: String? = null, path: List<String>? = null,
    /** Anything more the card shows under its text, such as a picture or a button. */
    extra: @Composable () -> Unit = {},
) {
    FsCard(modifier, padding = PaddingValues(horizontal = 24.dp, vertical = 22.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            StepNumber(number)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                if (body != null) Mute(body, Modifier.padding(top = 6.dp), size = 16.sp)
                if (path != null) FsPath(path, Modifier.padding(top = 10.dp), small = true)
                extra()
            }
        }
    }
}

// --- Controller ---

/** One line of the settings sheet: a title, one sentence under it, and the control on the right. */
@Composable
private fun SettingRow(title: String, detail: String, chip: String? = null, control: @Composable () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
                    if (chip != null) FsChip(chip, small = true, background = Fs.chipTestingBg, ink = Fs.sand)
                }
                Mute(detail, size = 15.sp)
            }
            control()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Fs.divider))
    }
}

/** A minus, the value and a plus: for a setting that moves in small steps. */
@Composable
private fun Stepper(value: String, onLess: () -> Unit, onMore: () -> Unit, canLess: Boolean, canMore: Boolean) {
    Row(
        Modifier.height(58.dp).clip(RoundedCornerShape(16.dp)).background(Fs.deep).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StepButton("−", onLess, canLess)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.widthIn(min = 52.dp), textAlign = TextAlign.Center)
        StepButton("+", onMore, canMore)
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit, enabled: Boolean) {
    Box(
        Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Fs.cushion2.copy(alpha = if (enabled) 1f else 0.45f))
            .focusRing(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = if (enabled) Fs.cream else Fs.mute) }
}

/**
 * Everything about the picture, apart from the controller's settings: a player who never pairs a PS5
 * controller with the headset still has all of this to choose from.
 */
@Composable
fun VideoDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { PadPrefs(context) }
    var smooth by remember { mutableStateOf(prefs.smoothMotion) }
    var bitrate by remember { mutableIntStateOf(prefs.bitrateMbps) }
    var sharpen by remember { mutableIntStateOf(prefs.sharpen) }
    var hdr by remember { mutableStateOf(prefs.hdr) }
    var ambient by remember { mutableStateOf(prefs.ambientLight) }
    val sharpenNames = listOf(R.string.option_sharpen_off, R.string.option_sharpen_low, R.string.option_sharpen_mid, R.string.option_sharpen_high)

    FsSheet(onDismiss = onDismiss, maxWidth = 900.dp) {
        Heading(stringResource(R.string.nav_video))
        Spacer(Modifier.height(8.dp))
        Mute(stringResource(R.string.video_subtitle), size = 16.sp)
        Spacer(Modifier.height(8.dp))
        SettingRow(stringResource(R.string.option_bitrate), stringResource(R.string.option_bitrate_detail)) {
            val place = PadPrefs.BITRATES.indexOf(bitrate).coerceAtLeast(0)
            Stepper(
                if (bitrate == 0) stringResource(R.string.option_bitrate_auto) else stringResource(R.string.option_bitrate_value, bitrate),
                onLess = { bitrate = PadPrefs.BITRATES[(place - 1).coerceAtLeast(0)]; prefs.bitrateMbps = bitrate },
                onMore = { bitrate = PadPrefs.BITRATES[(place + 1).coerceAtMost(PadPrefs.BITRATES.size - 1)]; prefs.bitrateMbps = bitrate },
                canLess = place > 0,
                canMore = place < PadPrefs.BITRATES.size - 1,
            )
        }
        // The rest needs the app to draw the video itself, which the older headsets are not asked to do.
        if (!Headset.older) {
            SettingRow(stringResource(R.string.option_ambient), stringResource(R.string.option_ambient_detail)) {
                FsSwitch(ambient, { ambient = it; prefs.ambientLight = it })
            }
            SettingRow(stringResource(R.string.option_smooth), stringResource(R.string.option_smooth_detail)) {
                FsSwitch(smooth, { smooth = it; prefs.smoothMotion = it })
            }
            SettingRow(stringResource(R.string.option_sharpen), stringResource(R.string.option_sharpen_detail)) {
                Stepper(
                    stringResource(sharpenNames[sharpen]),
                    onLess = { sharpen = (sharpen - 1).coerceAtLeast(0); prefs.sharpen = sharpen },
                    onMore = { sharpen = (sharpen + 1).coerceAtMost(3); prefs.sharpen = sharpen },
                    canLess = sharpen > 0,
                    canMore = sharpen < 3,
                )
            }
            SettingRow(stringResource(R.string.option_hdr), stringResource(R.string.option_hdr_detail)) {
                FsSwitch(hdr, { hdr = it; prefs.hdr = it })
            }
        }
        Spacer(Modifier.height(18.dp))
        SheetButtons { FsButton(stringResource(R.string.controller_done), onDismiss, kind = FsKind.Primary) }
    }
}

/** What a DualSense does beyond buttons and sticks, and how the sticks are read. Changes apply to the next game started. */
@Composable
fun ControllerDialog(onDismiss: () -> Unit, onLearnPad: () -> Unit, onGuide: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { PadPrefs(context) }
    var triggers by remember { mutableStateOf(prefs.triggers) }
    var lights by remember { mutableStateOf(prefs.lights) }
    var motion by remember { mutableStateOf(prefs.motion) }
    var fineHaptics by remember { mutableStateOf(prefs.fineHaptics) }
    var deadzone by remember { mutableIntStateOf(prefs.stickDeadzone) }
    // The microphone is only on while the system has allowed it; the sheet explains before the system asks.
    var microphone by remember {
        mutableStateOf(prefs.microphone && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    var micRationale by remember { mutableStateOf(false) }
    val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        microphone = granted
        prefs.microphone = granted
    }
    if (micRationale) MicRationaleSheet(
        onContinue = { micRationale = false; micPermission.launch(android.Manifest.permission.RECORD_AUDIO) },
        onLater = { micRationale = false; microphone = false; prefs.microphone = false },
    )

    @Composable
    fun option(title: Int, detail: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
        SettingRow(stringResource(title), stringResource(detail)) { FsSwitch(checked, onChange) }
    }

    FsSheet(onDismiss = onDismiss, maxWidth = 900.dp) {
        Heading(stringResource(R.string.nav_controller))
        Spacer(Modifier.height(8.dp))
        Mute(stringResource(R.string.controller_subtitle), size = 16.sp)
        FsLink(stringResource(R.string.padguide_menu), onGuide)
        Spacer(Modifier.height(8.dp))
        option(R.string.controller_triggers, R.string.controller_triggers_detail, triggers) { triggers = it; prefs.triggers = it }
        option(R.string.controller_lights, R.string.controller_lights_detail, lights) { lights = it; prefs.lights = it }
        option(R.string.controller_motion, R.string.controller_motion_detail, motion) { motion = it; prefs.motion = it }
        // The title says "detailed vibration"; the chip carries the "in testing" that used to sit in the title.
        SettingRow(stringResource(R.string.controller_haptics_title), stringResource(R.string.controller_haptics_detail), stringResource(R.string.chip_testing)) {
            FsSwitch(fineHaptics, { fineHaptics = it; prefs.fineHaptics = it })
        }
        SettingRow(stringResource(R.string.mic_title), stringResource(R.string.mic_detail), stringResource(R.string.chip_testing)) {
            FsSwitch(microphone, { wanted ->
                if (!wanted) {
                    microphone = false
                    prefs.microphone = false
                } else if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    microphone = true
                    prefs.microphone = true
                } else {
                    // Turned on only once the system has said yes.
                    micRationale = true
                }
            })
        }
        SettingRow(stringResource(R.string.controller_deadzone), stringResource(R.string.controller_deadzone_detail)) {
            Stepper(
                "$deadzone%",
                onLess = { deadzone = (deadzone - PadPrefs.DEADZONE_STEP).coerceAtLeast(0); prefs.stickDeadzone = deadzone },
                onMore = { deadzone = (deadzone + PadPrefs.DEADZONE_STEP).coerceAtMost(PadPrefs.DEADZONE_MOST); prefs.stickDeadzone = deadzone },
                canLess = deadzone > 0,
                canMore = deadzone < PadPrefs.DEADZONE_MOST,
            )
        }
        Spacer(Modifier.height(18.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FsButton(stringResource(R.string.pad_learn_open), onLearnPad, kind = FsKind.Ghost)
            FsButton(stringResource(R.string.controller_done), onDismiss, kind = FsKind.Primary)
        }
    }
}

/**
 * A gamepad seen from above, with the control being asked for lit up. [target] is a button's bit
 * number, a trigger or a stick direction, as in [PadMapping].
 */
@Composable
fun PadPicture(target: Int, modifier: Modifier = Modifier) {
    val body = Fs.cushion2
    val part = Color(0xFF151A3A)
    val lit = Fs.cream
    val ring = Fs.screen
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun colour(vararg targets: Int) = if (target in targets) lit else part
        fun pill(x: Float, y: Float, pw: Float, ph: Float, vararg targets: Int) =
            drawRoundRect(colour(*targets), Offset(x * w, y * h), Size(pw * w, ph * h), CornerRadius(ph * h / 2))

        // Triggers and shoulder buttons, peeking out above the body.
        pill(0.12f, 0.02f, 0.16f, 0.10f, PadMapping.L2)
        pill(0.72f, 0.02f, 0.16f, 0.10f, PadMapping.R2)
        pill(0.10f, 0.14f, 0.20f, 0.08f, 8)
        pill(0.70f, 0.14f, 0.20f, 0.08f, 9)
        drawRoundRect(body, Offset(0.04f * w, 0.20f * h), Size(0.92f * w, 0.72f * h), CornerRadius(0.22f * h))

        // D-pad on the left: left, right, up, down.
        val pad = 0.045f * w
        val dx = 0.20f * w
        val dy = 0.44f * h
        drawRect(colour(4), Offset(dx - 1.5f * pad, dy - pad / 2), Size(pad, pad))
        drawRect(colour(5), Offset(dx + 0.5f * pad, dy - pad / 2), Size(pad, pad))
        drawRect(colour(6), Offset(dx - pad / 2, dy - 1.5f * pad), Size(pad, pad))
        drawRect(colour(7), Offset(dx - pad / 2, dy + 0.5f * pad), Size(pad, pad))

        // Face buttons on the right: cross below, circle right, square left, triangle above.
        val fx = 0.80f * w
        val r = 0.028f * w
        drawCircle(colour(0), r, Offset(fx, dy + 2.2f * r))
        drawCircle(colour(1), r, Offset(fx + 2.2f * r, dy))
        drawCircle(colour(2), r, Offset(fx - 2.2f * r, dy))
        drawCircle(colour(3), r, Offset(fx, dy - 2.2f * r))

        // Create, touchpad, options, PS in the middle.
        pill(0.31f, 0.30f, 0.035f, 0.10f, 13)
        drawRoundRect(if (target == 14) lit else Fs.line, Offset(0.36f * w, 0.27f * h), Size(0.28f * w, 0.24f * h), CornerRadius(0.03f * h))
        pill(0.655f, 0.30f, 0.035f, 0.10f, 12)
        drawCircle(colour(15), 0.022f * w, Offset(0.5f * w, 0.62f * h))

        // Sticks; pressing one is L3 or R3, and a push is shown as a dot in that direction.
        val stick = 0.062f * w
        val sy = 0.72f * h
        for ((cx, press, pushX, pushY) in listOf(
            listOf(0.36f * w, 10f, PadMapping.LEFT_X.toFloat(), PadMapping.LEFT_Y.toFloat()),
            listOf(0.64f * w, 11f, PadMapping.RIGHT_X.toFloat(), PadMapping.RIGHT_Y.toFloat()),
        )) {
            val pushed = target == pushX.toInt() || target == pushY.toInt()
            drawCircle(if (target == press.toInt()) lit else part, stick, Offset(cx, sy))
            if (pushed) {
                drawCircle(ring, stick, Offset(cx, sy), style = Stroke(width = 0.012f * w))
                val offset = if (target == pushX.toInt()) Offset(stick * 0.55f, 0f) else Offset(0f, stick * 0.55f)
                drawCircle(lit, stick * 0.38f, Offset(cx, sy) + offset)
            }
        }
        // Whatever is asked for gets a blue outline too, so it stands out from the cream of its neighbours' lit state.
        if (target == 14) drawRoundRect(ring, Offset(0.36f * w, 0.27f * h), Size(0.28f * w, 0.24f * h), CornerRadius(0.03f * h), style = Stroke(0.008f * w))
    }
}

/**
 * Asks for the gamepad's controls one by one. The gamepad's own events are taken by the activity
 * while this is open, so the buttons here are for the headset's pointer.
 */
@Composable
fun PadLearnDialog(
    tick: Int, target: Int, step: Int, deviceName: String?, finished: Boolean,
    onSkip: () -> Unit, onReset: () -> Unit, onClose: () -> Unit,
) {
    val names = stringArrayResource(R.array.pad_controls)
    FsSheet(onDismiss = onClose, maxWidth = 900.dp, closesOutside = false) {
        // [tick] changes with every event, which is what brings this sheet up to date.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Heading(stringResource(R.string.pad_learn_title), Modifier.weight(1f))
            if (deviceName != null && tick >= 0) FsChip(deviceName, Modifier.widthIn(max = 300.dp))
        }
        if (deviceName == null) {
            Spacer(Modifier.height(10.dp))
            Mute(stringResource(R.string.pad_learn_waiting), size = 16.sp)
        }
        Spacer(Modifier.height(20.dp))
        if (finished) {
            Text(stringResource(R.string.pad_learn_done), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        } else {
            BoxWithConstraints {
                val side = maxWidth >= 640.dp
                @Composable
                fun picture(modifier: Modifier) {
                    Box(modifier.clip(RoundedCornerShape(24.dp)).background(Fs.deep).padding(20.dp)) {
                        PadPicture(target, Modifier.fillMaxWidth().aspectRatio(520f / 280f))
                    }
                }

                @Composable
                fun words(modifier: Modifier) {
                    Column(modifier) {
                        Mute(stringResource(R.string.pad_learn_prompt))
                        Text(names.getOrElse(target) { "" }, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, lineHeight = 50.sp)
                        Spacer(Modifier.height(22.dp))
                        FsProgress((step + 1f) / PadMapping.LEARN_ORDER.size, Modifier.fillMaxWidth().widthIn(max = 260.dp))
                        Mute(stringResource(R.string.pad_learn_step, step + 1, PadMapping.LEARN_ORDER.size), Modifier.padding(top = 8.dp), size = 16.sp)
                    }
                }
                if (side) {
                    Row(horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.CenterVertically) {
                        picture(Modifier.weight(1f))
                        words(Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        picture(Modifier.fillMaxWidth())
                        words(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        Spacer(Modifier.height(26.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FsButton(stringResource(R.string.pad_learn_reset), onReset, kind = FsKind.Ghost)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (finished) {
                    FsButton(stringResource(R.string.controller_done), onClose, kind = FsKind.Primary)
                } else {
                    FsButton(stringResource(R.string.cancel), onClose, kind = FsKind.Ghost)
                    FsButton(stringResource(R.string.pad_learn_skip), onSkip)
                }
            }
        }
    }
}

// --- Pairing ---

/** Eight boxes showing the digits typed so far, over one hidden text field that does the real typing. */
@Composable
private fun PinBoxes(pin: String, onChange: (String) -> Unit, enabled: Boolean, failed: Boolean) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(18.dp)
    BasicTextField(
        value = pin,
        onValueChange = onChange,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        cursorBrush = SolidColor(Color.Transparent),
        textStyle = TextStyle(color = Color.Transparent),
        modifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled = enabled, indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
                    runCatching { focus.requestFocus() }
                    keyboard?.show()
                },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val active = pin.length.coerceAtMost(7)
                for (i in 0 until 8) {
                    if (i == 4) Spacer(Modifier.width(4.dp))
                    val outline = when {
                        failed -> Fs.runner
                        focused && i == active -> Fs.screen
                        else -> Fs.line
                    }
                    Box(
                        Modifier.weight(1f).aspectRatio(0.85f).clip(shape).background(Fs.deep).border(2.dp, outline, shape),
                        contentAlignment = Alignment.Center,
                    ) { Text(pin.getOrNull(i)?.toString() ?: "", fontSize = 40.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
            }
            // The real field is kept (so the keyboard and focus work) but draws nothing.
            Box(Modifier.size(1.dp)) { inner() }
        },
    )
}

@Composable
fun PairDialog(
    console: DiscoveredConsole,
    pair: (pin: Int, onResult: (Boolean) -> Unit) -> Unit,
    onPaired: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    FsSheet(onDismiss = { if (!working) onDismiss() }, maxWidth = 860.dp, closesOutside = false) {
        Heading(stringResource(R.string.pair_title, console.name))
        Spacer(Modifier.height(10.dp))
        Mute(stringResource(R.string.pair_intro))
        Spacer(Modifier.height(18.dp))
        FsPath(listOf(R.string.path_settings, R.string.path_system, R.string.path_remote_play, R.string.path_link_device).map { stringResource(it) })
        Spacer(Modifier.height(28.dp))
        PinBoxes(pin, { value -> pin = value.filter(Char::isDigit).take(8); failed = false }, enabled = !working, failed = failed)
        if (failed) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.pair_failed), color = Fs.runner, fontSize = 16.sp)
        }
        Spacer(Modifier.height(28.dp))
        SheetButtons {
            FsButton(stringResource(R.string.cancel), onDismiss, kind = FsKind.Ghost, enabled = !working)
            FsButton(
                stringResource(R.string.console_pair),
                onClick = {
                    working = true
                    pair(pin.toInt()) { paired ->
                        working = false
                        if (paired) onPaired() else failed = true
                    }
                },
                kind = FsKind.Primary,
                enabled = pin.length == 8 && !working,
                busy = working,
            )
        }
    }
}
