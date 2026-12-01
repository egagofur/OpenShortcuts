package app.openshortcuts.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.pressable(
    enabled: Boolean = true,
    scale: Float = 0.97f,
    label: String? = null,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val reduced = Theme.reduced
    val s by animateFloatAsState(
        targetValue = if (pressed && !reduced) scale else 1f,
        animationSpec = if (pressed) tween(150, easing = Motion.easeOut) else Motion.settle(),
        label = "press",
    )
    graphicsLayer { scaleX = s; scaleY = s; alpha = if (enabled) 1f else 0.4f }
        .combinedClickable(
            interactionSource = src, indication = null, enabled = enabled, role = role,
            onClickLabel = label, onClick = onClick, onLongClick = onLongClick,
        )
}

fun View.confirm() = performHapticFeedback(
    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
)

fun View.tick() = performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

@Composable
fun GlassCircle(
    glyph: String,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.glass,
    tint: Color = Theme.c.ink,
    fill: Color = Theme.c.raised,
    onClick: () -> Unit,
) {
    val c = Theme.c
    val view = LocalView.current
    val reduced = Theme.reduced
    var showTip by remember { mutableStateOf(false) }
    LaunchedEffect(showTip) {
        if (showTip) {
            delay(1800)
            showTip = false
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pos = remember(density) {
        val gap = with(density) { 10.dp.roundToPx() }
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                val x = (anchorBounds.left - popupContentSize.width - gap).coerceAtLeast(gap)
                val y = anchorBounds.top + (anchorBounds.height - popupContentSize.height) / 2
                return androidx.compose.ui.unit.IntOffset(x, y)
            }
        }
    }
    Box(
        modifier
            .size(size)
            .pressable(
                scale = 0.94f,
                label = label,
                onLongClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    showTip = true
                },
                onClick = { showTip = false; onClick() },
            )
            .shadow(if (c.dark) 0.dp else 8.dp, CircleShape, ambientColor = c.shadow, spotColor = c.shadow)
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, c.hairline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(glyph, tint, size = size * 0.46f, label = label)
        if (showTip && label.isNotBlank()) {
            androidx.compose.ui.window.Popup(
                popupPositionProvider = pos,
                onDismissRequest = { showTip = false },
            ) {
                val scale = remember { Animatable(if (reduced) 1f else 0.94f) }
                val alpha = remember { Animatable(if (reduced) 1f else 0f) }
                LaunchedEffect(Unit) {
                    if (!reduced) {
                        launch { scale.animateTo(1f, tween(160, easing = Motion.easeOut)) }
                        alpha.animateTo(1f, tween(140, easing = Motion.easeOut))
                    }
                }
                Box(
                    Modifier
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                            this.alpha = alpha.value
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)
                        }
                        .shadow(if (c.dark) 0.dp else 8.dp, RoundedCornerShape(10.dp), ambientColor = c.shadow, spotColor = c.shadow)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.ink)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(label, style = Theme.t.small, color = c.card, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun IconTile(glyph: String, color: Color, size: Dp = Dimens.tile, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(color),
        contentAlignment = Alignment.Center,
    ) { Glyph(glyph, Color.White, size = size * 0.66f) }
}

@Composable
fun TokenPill(text: String, modifier: Modifier = Modifier, glyph: String? = null, glyphColor: Color? = null, empty: Boolean = false, onClick: () -> Unit) {
    val c = Theme.c
    Row(
        modifier
            .pressable(scale = 0.95f, label = "Edit $text", onClick = onClick)
            .clip(RoundedCornerShape(9.dp))
            .background(if (empty) c.accentWash.copy(alpha = 0.45f) else c.accentWash)
            .padding(horizontal = 8.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (glyph != null) IconTile(glyph, glyphColor ?: c.accent, size = 20.dp)
        Text(text, style = Theme.t.token, color = if (empty) c.accent.copy(alpha = 0.55f) else c.accent, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun Card(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Dimens.cardRadius),
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = if (contentGlass) Modifier.glass(com.kyant.shapes.RoundedRectangle(Dimens.cardRadius)) else Modifier.background(Theme.c.card)
    Column(modifier.clip(shape).then(surface), content = content)
}

@Composable
fun RemoveDot(label: String, onClick: () -> Unit) {
    val c = Theme.c
    Box(Modifier.size(44.dp).pressable(scale = 0.9f, label = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            Glyph("x", c.ink3, size = 15.dp)
        }
    }
}

@Composable
fun rememberClock(): String {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Calendar.getInstance()
            delay(60_000L - (System.currentTimeMillis() % 60_000L))
        }
    }
    val fmt = if (DateFormat.is24HourFormat(ctx)) "H:mm" else "h:mm"
    return DateFormat.format(fmt, now).toString()
}

data class BatteryState(val level: Int, val charging: Boolean, val plug: Int = 0, val tempTenths: Int = 0)

@Composable
fun rememberBattery(): BatteryState {
    val ctx = LocalContext.current
    var state by remember { mutableStateOf(BatteryState(100, false)) }
    DisposableEffect(ctx) {
        fun read(i: Intent?) {
            i ?: return
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            state = BatteryState(
                if (level >= 0) level * 100 / scale else 0,
                status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
                i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
            )
        }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = read(i) }
        read(ctx.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        onDispose { ctx.unregisterReceiver(r) }
    }
    return state
}

@Composable
fun BatteryRing(state: BatteryState, replay: Int = 0) {
    val c = Theme.c
    val view = LocalView.current
    val reduced = Theme.reduced
    val arc by androidx.compose.animation.animateColorAsState(
        when {
            state.charging -> c.positive
            state.level <= 20 -> c.danger
            else -> c.ink
        }, tween(300, easing = Motion.easeOut), label = "arcColor",
    )
    val level by animateFloatAsState(state.level / 100f, if (reduced) tween(0) else Motion.settle(), label = "level")
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(replay) {
        if (replay > 0 && !reduced) { sweep.snapTo(0f); sweep.animateTo(1f, tween(650, easing = Motion.easeOut)) }
    }
    val bolt by animateFloatAsState(
        if (state.charging) 1f else 0f,
        if (reduced) tween(0) else if (state.charging) spring(dampingRatio = 0.6f, stiffness = 500f) else tween(150, easing = Motion.easeOut),
        label = "bolt",
    )
    val ripple = remember { Animatable(1f) }
    var was by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(state.charging) {
        val before = was
        was = state.charging
        if (before == false && state.charging) {
            view.confirm()
            if (!reduced) { ripple.snapTo(0f); ripple.animateTo(1f, tween(700, easing = Motion.easeOut)) }
        }
    }
    val glow = if (state.charging && !reduced) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "charge")
        t.animateFloat(
            0.10f, 0.32f,
            androidx.compose.animation.core.infiniteRepeatable(tween(1400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                androidx.compose.animation.core.RepeatMode.Reverse),
            label = "glow",
        ).value
    } else 0f

    // A tap flashes the glass disc (it swells and brightens), then it settles.
    val flash = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(replay) {
        if (replay > 0 && !reduced) { flash.snapTo(1f); flash.animateTo(0f, tween(450, easing = Motion.easeOut)) }
    }
    // Full glass: the ring sits on a round piece of glass instead of bare background.
    Box(
        // The disc is wider than the ring, so a band of clear glass shows around it.
        if (Appearance.glass) Modifier.size(50.dp).glass(com.kyant.shapes.Capsule(), pressed = flash.value > 0.5f)
            .clip(CircleShape)
            // Light caught from above, fading out, with a faint bounce at the bottom.
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to Color.White.copy(alpha = (if (c.dark) 0.18f else 0.9f) + 0.1f * flash.value),
                0.5f to Color.White.copy(alpha = (if (c.dark) 0.04f else 0.25f) + 0.1f * flash.value),
                1f to Color.White.copy(alpha = (if (c.dark) 0.10f else 0.65f) + 0.1f * flash.value),
            ))
            .border(1.dp, androidx.compose.ui.graphics.Brush.linearGradient(
                0f to Color.White.copy(alpha = if (c.dark) 0.55f else 1f),
                0.5f to (if (c.dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)),
                1f to Color.White.copy(alpha = if (c.dark) 0.35f else 0.9f),
            ), CircleShape)
        else Modifier.size(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(38.dp)) {
            val w = 3.dp.toPx()
            // On glass the charge glow stays faint; a strong fill reads as a solid green button.
            val glowStrength = if (Appearance.glass) 0.4f else 1f
            val inset = w / 2
            val sz = Size(size.width - w, size.height - w)
            if (ripple.value < 1f) {
                val r = size.minDimension / 2 * (1f + 0.35f * ripple.value)
                drawCircle(c.positive.copy(alpha = 0.45f * (1f - ripple.value)), r, style = Stroke(2.dp.toPx()))
            }
            if (glow > 0f) drawCircle(c.positive.copy(alpha = glow * glowStrength), size.minDimension / 2 - w)
            drawArc(c.fill, 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(w))
            drawArc(arc, -90f, 360f * level * sweep.value, false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        if (bolt > 0.01f) {
            Glyph("boltFill", c.positive, size = 10.dp, modifier = Modifier.align(Alignment.TopCenter).padding(top = if (Appearance.glass) 12.dp else 7.dp)
                .graphicsLayer {
                    val k = 0.6f + 0.4f * bolt; scaleX = k; scaleY = k; alpha = bolt.coerceIn(0f, 1f)
                })
        }
        Text(
            "${(state.level * sweep.value).toInt()}",
            style = Theme.t.small.copy(fontSize = 11.sp, fontFeatureSettings = "tnum"),
            color = c.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { translationY = 6.dp.toPx() * bolt.coerceIn(0f, 1f) },
        )
    }
}

val isShort: Boolean
    @Composable get() = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480

private val TALL = 640.dp

@Composable
fun Rail(vararg controls: @Composable () -> Unit) {
    val c = Theme.c
    // The camera cutout and navigation bar sit on the rail's side when the phone is turned the other way.
    // Pad outside the rail's width so the rail grows by the inset instead of squeezing its buttons.
    BoxWithConstraints(
        Modifier
            .windowInsetsPadding(WindowInsets.topBar.only(WindowInsetsSides.End))
            .width(Dimens.rail)
            .fillMaxHeight(),
    ) {
        val tall = maxHeight >= TALL
        val short = maxHeight < 480.dp
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.topBar.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom))
                .padding(top = if (short) 8.dp else 14.dp, bottom = if (short) 10.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!short) RailHome()
            RailClock()
            Spacer(Modifier.height(4.dp))
            RailBattery()
            Spacer(if (tall || short) Modifier.weight(1f) else Modifier.height(24.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 14.dp)) {
                (if (tall || short) controls.reversed() else controls.toList()).forEach { it() }
            }
        }
    }
}

/**
 * Portrait phones give the rail's width back to content: its buttons move to a floating Liquid Glass
 * bar at the bottom. Put it in a [GlassStage]'s chrome so it has something to blur.
 */
val useBottomBar: Boolean
    @Composable get() {
        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        return cfg.screenWidthDp < 600 && cfg.screenHeightDp > cfg.screenWidthDp
    }

private val BAR_HEIGHT = 64.dp
private val BAR_GAP = 12.dp

/** Room to leave under scrolling content so its last row clears the bottom bar. */
@Composable
fun bottomBarSpace(): Dp =
    BAR_HEIGHT + BAR_GAP * 2 + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun BottomBar(controls: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = BAR_GAP),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            Modifier
                .height(BAR_HEIGHT)
                .glass()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            controls.forEach { it() }
        }
    }
}

@Composable
fun DuoDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val reduced = Theme.reduced
    val scale = remember { Animatable(if (reduced) 1f else 0.96f) }
    val alpha = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            launch { if (!reduced) scale.animateTo(0.98f, tween(140, easing = Motion.easeOut)) }
            alpha.animateTo(0f, tween(140, easing = Motion.easeOut))
            onDismiss()
        }
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(Unit) {
            launch { scale.animateTo(1f, tween(250, easing = Motion.easeOut)) }
            alpha.animateTo(1f, tween(200, easing = Motion.easeOut))
        }
        val frosted = rememberBlurBehind { alpha.value }
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.ime)
                .padding(horizontal = 24.dp, vertical = if (isShort) 10.dp else 24.dp)
                .widthIn(max = if (isShort) 460.dp else 380.dp)
                .fillMaxWidth()
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value }
                .clip(RoundedCornerShape(30.dp))
                .then(if (contentGlass) Modifier.glass(com.kyant.shapes.RoundedRectangle(30.dp))
                    else Modifier.background(if (frosted) Theme.c.card.copy(alpha = 0.82f) else Theme.c.card))
                .border(0.75.dp, Color.White.copy(alpha = if (Theme.c.dark) 0.12f else 0.5f), RoundedCornerShape(30.dp))
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            content = content,
        )
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, color: Color = Theme.c.accent, onClick: () -> Unit) {
    ButtonBox(text, modifier, fill = color, ink = Color.White, onClick = onClick)
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Theme.c.accent, onClick: () -> Unit) {
    ButtonBox(text, modifier, fill = Theme.c.fill, ink = color, onClick = onClick)
}

@Composable
private fun ButtonBox(text: String, modifier: Modifier, fill: Color, ink: Color, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = 50.dp)
            .pressable(label = text, onClick = onClick)
            .surfaceFill(fill, 25.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = Theme.t.label.copy(fontSize = 17.sp), color = ink, textAlign = TextAlign.Center,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun rememberHaptics(): View = LocalView.current

val WindowInsets.Companion.topBar: WindowInsets
    @Composable get() = WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.navigationBars)


@Composable
fun IosSliderThumb() {
    Box(
        Modifier.size(26.dp).shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(CircleShape).background(Color.White),
    )
}

/**
 * Liquid Glass for a dialog: the screen behind it is frosted by the system (cross-window blur,
 * Android 12+), fading in with [progress] so it doesn't pop. Returns false where the device or a
 * power saver turns blur off; the dialog then keeps its solid card and the usual dim.
 */
@Composable
fun rememberBlurBehind(progress: () -> Float): Boolean {
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    val radius = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.toPx() }
    val on = remember(window) {
        window != null && android.os.Build.VERSION.SDK_INT >= 31 && window.windowManager.isCrossWindowBlurEnabled
    }
    if (on && window != null && android.os.Build.VERSION.SDK_INT >= 31) {
        LaunchedEffect(window) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setDimAmount(0.25f)
            androidx.compose.runtime.snapshotFlow { progress() }.collect { p ->
                window.attributes = window.attributes.apply { blurBehindRadius = (radius * p).toInt() }
            }
        }
    }
    return on
}
