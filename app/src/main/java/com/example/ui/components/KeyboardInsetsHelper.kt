package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Returns true while the Android soft keyboard (IME) is open on screen.
 * Used to temporarily collapse bottom navigation bars so input areas have maximum vertical room.
 */
@Composable
fun rememberIsKeyboardVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.ime.getBottom(density) > 0
}

/**
 * Automatically scrolls the enclosing scrollable container so the focused field — plus
 * [extraBottomMargin] of breathing room underneath (e.g., for subtotals or submit buttons) —
 * stays clearly visible above the soft keyboard both when first tapped and after IME animation settles.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bringIntoViewOnFocus(extraBottomMargin: Dp = 76.dp): Modifier = composed {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    var isFocused by remember { mutableStateOf(false) }
    var componentSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isFocused, imeBottomPx) {
        if (isFocused) {
            delay(85)
            val extraPx = with(density) { extraBottomMargin.toPx() }
            val widthPx = componentSize.width.toFloat().coerceAtLeast(1f)
            val heightPx = componentSize.height.toFloat().coerceAtLeast(1f)
            bringIntoViewRequester.bringIntoView(
                Rect(
                    left = 0f,
                    top = 0f,
                    right = widthPx,
                    bottom = heightPx + extraPx
                )
            )
        }
    }

    this
        .onSizeChanged { componentSize = it }
        .bringIntoViewRequester(bringIntoViewRequester)
        .onFocusEvent { state ->
            isFocused = state.isFocused
        }
}
