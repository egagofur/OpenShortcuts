package app.openshortcuts.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * A layer above the whole app, inside the root [GlassStage]. A Popup is its own window and has
 * nothing to blur; glass drawn here blurs and bends the real screen underneath.
 */
class GlassOverlay {
    var content by mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)
}

/** Null when full glass is off. */
val LocalGlassOverlay = staticCompositionLocalOf<GlassOverlay?> { null }
