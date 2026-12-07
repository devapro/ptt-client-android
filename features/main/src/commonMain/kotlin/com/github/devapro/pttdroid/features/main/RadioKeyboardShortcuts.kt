package com.github.devapro.pttdroid.features.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Optional host keyboard integration. Android/iOS supply no implementation. */
interface RadioKeyboardShortcuts {
    @Composable
    fun Bind(
        enabled: Boolean,
        onStep: (Int) -> Unit,
        onPress: () -> Boolean,
        onRelease: () -> Unit,
    )
}

val LocalRadioKeyboardShortcuts = staticCompositionLocalOf<RadioKeyboardShortcuts?> { null }
