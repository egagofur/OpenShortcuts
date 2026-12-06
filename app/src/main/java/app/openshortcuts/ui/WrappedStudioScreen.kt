package app.openshortcuts.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.openshortcuts.engine.AdapterEngine
import app.openshortcuts.engine.GitLabWrapped
import app.openshortcuts.engine.WrappedSource
import app.openshortcuts.engine.WrappedStats
import app.openshortcuts.model.AdapterStore
import app.openshortcuts.model.WidgetType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Opens the Wrapped studio for (workspace id, widget id). Provided by the app's navigation. */
val LocalOpenWrapped = androidx.compose.runtime.staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

private const val WRAPPED_PREFS = "wrapped_cards"

/** Worked-out cards for this run of the app, so coming back doesn't read GitLab all over again. */
private object WrappedCache {
    private const val TTL_MS = 6 * 60 * 60 * 1000L
    private val cards = HashMap<String, Pair<Long, WrappedStats>>()
    fun get(key: String): WrappedStats? = synchronized(cards) {
        cards[key]?.takeIf { System.currentTimeMillis() - it.first < TTL_MS }?.second
    }
    fun put(key: String, s: WrappedStats) = synchronized(cards) { cards[key] = System.currentTimeMillis() to s }
}

/** A data:image/...;base64 logo from the template, or null. */
private fun decodeLogo(uri: String): android.graphics.Bitmap? = runCatching {
    if (!uri.startsWith("data:image/")) return null
    val bytes = android.util.Base64.decode(uri.substringAfter("base64,"), android.util.Base64.DEFAULT)
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

/**
 * Your year as a story card: pick one of three styles, then send it straight to an Instagram story,
 * save it or share it anywhere. Everything is worked out and drawn on the phone.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WrappedStudioScreen(adapterId: String, widgetId: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val adapter = remember(adapterId) { AdapterStore.get(adapterId) }
    val widget = remember(adapter, widgetId) { adapter?.tabs?.flatMap { it.widgets }?.firstOrNull { it.id == widgetId && it.type == WidgetType.WRAPPED_CARD } }
    val prefs = remember { ctx.getSharedPreferences(WRAPPED_PREFS, android.content.Context.MODE_PRIVATE) }
    val key = "$adapterId/$widgetId"
    remember { ShipFonts.init(ctx) }

    var style by rememberSaveable {
        mutableStateOf(runCatching { WrappedStyle.valueOf(prefs.getString(key, null) ?: "") }.getOrDefault(WrappedStyle.PixelForest))
    }
    var stats by remember { mutableStateOf<WrappedStats?>(null) }
    var progress by remember { mutableStateOf<AdapterEngine.PageProgress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    val logo = remember(widget) { widget?.logo?.let(::decodeLogo) }

    LaunchedEffect(widget, reload) {
        if (adapter == null || widget == null) { error = "This card's workspace is gone."; return@LaunchedEffect }
        error = null; progress = null
        if (reload > 0) stats = null
        if (reload == 0) WrappedCache.get(key)?.let { stats = it; return@LaunchedEffect }
        val zone = ZoneId.systemDefault()
        if (widget.source == "gitlab") {
            runCatching {
                withContext(Dispatchers.IO) {
                    GitLabWrapped.build(adapter, GitLabWrapped.Role.from(widget.role), zone, widget.brand, widget.headline) { p ->
                        progress = p
                    }
                }
            }.onSuccess { stats = it; WrappedCache.put(key, it) }
                .onFailure { error = it.message ?: "Couldn't read your year." }
            return@LaunchedEffect
        }
        WrappedSource.load(adapter, widget, AdapterStore.cachedInMemory(adapterId), refresh = reload > 0) { progress = it }
            .onSuccess { data -> stats = withContext(Dispatchers.Default) { WrappedSource.stats(widget, data, zone) }.also { WrappedCache.put(key, it) } }
            .onFailure { error = it.message ?: "Couldn't read your year." }
    }
    LaunchedEffect(stats, style) {
        val s = stats ?: return@LaunchedEffect
        prefs.edit().putString(key, style.name).apply()
        preview = withContext(Dispatchers.Default) { WrappedCardRenderer.render(style, s, 0.5f, logo).asImageBitmap() }
    }

    fun export(kind: String) {
        val s = stats ?: return
        if (busy != null) return
        busy = kind
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    // Twice Instagram's width, so the type stays sharp after its own compression.
                    val bmp = WrappedCardRenderer.render(style, s, 2f, logo)
                    withContext(Dispatchers.IO) {
                        when (kind) {
                            "story" -> instagramStory(ctx, bmp, sticker = false)
                            "share" -> { shareImage(ctx, bmp, sticker = false, title = "Share your Wrapped"); null }
                            else -> { saveImage(ctx, bmp, sticker = false); null }
                        }
                    }
                }
            }
            busy = null
            result.onSuccess { opened ->
                view.confirm()
                if (kind == "save") note = "Saved to Photos › Pictures/OpenShortcuts"
                if (kind == "story" && opened == false) note = "Saved to Photos. Pick it from the gallery in Instagram's story camera."
            }.onFailure { note = it.message ?: "Couldn't do that." }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassCircle("chevronLeft", "Back", onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Text(widget?.title?.ifBlank { null } ?: "Wrapped", style = Theme.t.label, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                if (stats != null) GlassCircle("refresh", "Read again") { view.tick(); reload++ }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                val ratio = WrappedCardRenderer.W.toFloat() / WrappedCardRenderer.H
                val w = minOf(maxWidth.value, maxHeight.value * ratio).dp
                val img = preview
                when {
                    error != null && stats == null -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorWidgetCard(title = "Wrapped", error = error.orEmpty(), onRetry = { reload++ }, onSettings = onBack)
                    }
                    img == null -> Box(Modifier.fillMaxWidth()) {
                        DiggingCard("Reading your year", Theme.c.positive, progress, 200)
                    }
                    else -> Image(img, "Your Wrapped card, ${style.label}", Modifier.size(w, (w.value / ratio).dp).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.FillBounds)
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                note?.let {
                    Text(it, style = Theme.t.small, color = Color.White)
                    LaunchedEffect(it) { kotlinx.coroutines.delay(4000); note = null }
                }
                Chips(WrappedStyle.entries.map { it.label }, style.ordinal) { view.tick(); style = WrappedStyle.entries[it] }
                val ready = stats != null
                StudioButton(if (busy == "story") "Opening Instagram…" else "Share to Story", filled = true, enabled = ready) { export("story") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StudioButton(if (busy == "save") "Saving…" else "Save", filled = false, enabled = ready, modifier = Modifier.weight(1f)) { export("save") }
                    StudioButton(if (busy == "share") "Preparing…" else "Share", filled = false, enabled = ready, modifier = Modifier.weight(1f)) { export("share") }
                }
            }
        }
    }
}

@Composable
private fun StudioButton(text: String, filled: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier.fillMaxWidth().heightIn(min = 52.dp)
            .pressable(scale = 0.97f, label = text) { if (enabled) onClick() }
            .clip(CircleShape)
            .background(if (filled) Color.White.copy(alpha = alpha) else Color.White.copy(alpha = 0.14f * alpha))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Theme.t.label, color = if (filled) Color.Black else Color.White.copy(alpha = alpha), maxLines = 1) }
}

/** The wrapped_card widget on a dashboard: a tap into the studio. */
@Composable
fun WrappedCardTile(widget: app.openshortcuts.model.DashboardWidget, adapterId: String) {
    val c = Theme.c
    val open = LocalOpenWrapped.current
    val view = LocalView.current
    Card(Modifier.fillMaxWidth().pressable(scale = 0.97f, label = "Open Wrapped") { view.tick(); open(adapterId, widget.id) }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(widget.glyph.takeIf { it != "layers" } ?: "sparkle", widget.tint.color(), 40.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(widget.title.ifBlank { "Wrapped" }, style = Theme.t.label, color = c.ink)
                Text("Your year as a story card, in three styles", style = Theme.t.small, color = c.ink2)
            }
            Glyph("chevronRight", c.ink3, 18.dp)
        }
    }
}
