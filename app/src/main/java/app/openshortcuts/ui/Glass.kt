/*
 * Adapted from Codync (https://github.com/leepokai/Codync), apps/android/design/.../Glass.kt
 * Copyright 2026 Po Kai Lee and the Codync contributors.
 * Licensed under the Apache License, Version 2.0; see third_party/codync/LICENSE and NOTICE.
 *
 * Changes: uses OpenShortcuts' palette and motion, drops the scroll-edge and frost helpers,
 * and lets the swell follow a held tab bar.
 */
package app.openshortcuts.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangularShape
import kotlin.math.min

/**
 * Whether content (cards, rows, fields, buttons, sheets of text) is glass too. Apple keeps Liquid
 * Glass off the content layer: it belongs to what floats (tab bar, popovers, toasts). On a light page
 * glass content turns into pale blobs, so light mode keeps content solid. Dark keeps full glass.
 */
val contentGlass: Boolean @Composable get() = Appearance.glass && Theme.c.dark

/** What Liquid Glass above refracts: the nearest [GlassStage]'s content. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

/**
 * Content with glass chrome floating over it. [content] is recorded so [chrome]'s glass can blur
 * and bend it; the chrome itself is never recorded.
 */
@Composable
fun GlassStage(
    modifier: Modifier = Modifier,
    chrome: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val ground = Theme.c.bg
    val onDraw: ContentDrawScope.() -> Unit = remember(ground) { { drawRect(ground); drawContent() } }
    val backdrop = rememberLayerBackdrop(onDraw = onDraw)
    Box(modifier, propagateMinConstraints = true) {
        Box(Modifier.layerBackdrop(backdrop), content = content)
        CompositionLocalProvider(LocalBackdrop provides backdrop) { Box(Modifier.matchParentSize(), content = chrome) }
    }
}

/**
 * Liquid Glass: what's behind is blurred, bent at the rim, lit along the edge and lifted by a soft
 * shadow. [pressed] swells it, like glass under a finger.
 */
@Composable
fun Modifier.glass(shape: RoundedRectangularShape = Capsule(), pressed: Boolean = false, blurAmount: androidx.compose.ui.unit.Dp = 14.dp): Modifier {
    val backdrop = LocalBackdrop.current
    val c = Theme.c
    // Light: Apple's regular glass over a light page. Mostly white, a thin rim, a dark hairline for the edge.
    val surface = if (c.dark) c.raised.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.5f)
    val edge = if (c.dark) Modifier else Modifier.border(0.75.dp, Color.Black.copy(alpha = 0.09f), shape)
    val swell by animateFloatAsState(if (pressed && !Theme.reduced) 1.04f else 1f, Motion.settle(), label = "glassPress")
    return graphicsLayer { scaleX = swell; scaleY = swell }.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurAmount.toPx())
            val rim = min(size.minDimension * (if (c.dark) 0.36f else 0.25f), (if (c.dark) 28.dp else 14.dp).toPx())
            lens(rim, rim * (if (c.dark) 3f else 2f))
        },
        highlight = { Highlight(width = if (c.dark) 1.dp else 0.75.dp, alpha = if (c.dark) 0.6f else 0.7f) },
        shadow = { Shadow(radius = 24.dp, offset = DpOffset(0.dp, 6.dp), color = Color.Black.copy(alpha = if (c.dark) 0.4f else 0.16f)) },
        onDrawSurface = { drawRect(surface) },
    ).then(edge)
}

/** A rounded content fill: [color] normally, tinted Liquid Glass when [contentGlass]. */
@Composable
fun Modifier.surfaceFill(color: androidx.compose.ui.graphics.Color, radius: androidx.compose.ui.unit.Dp): Modifier {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(radius)
    return if (contentGlass) clip(shape).glass(com.kyant.shapes.RoundedRectangle(radius))
        .background(color.copy(alpha = if (Theme.c.dark) 0.34f else 0.4f))
    else clip(shape).background(color)
}

/** Like [surfaceFill], but a [solid] surface (a selected chip) stays a plain fill. */
@Composable
fun Modifier.surfaceFillUnless(solid: Boolean, color: androidx.compose.ui.graphics.Color, radius: androidx.compose.ui.unit.Dp): Modifier =
    if (solid) clip(androidx.compose.foundation.shape.RoundedCornerShape(radius)).background(color)
    else surfaceFill(color, radius)
