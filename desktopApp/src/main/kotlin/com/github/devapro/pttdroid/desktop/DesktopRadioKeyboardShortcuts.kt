package com.github.devapro.pttdroid.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.github.devapro.pttdroid.features.main.RadioKeyboardShortcuts
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

/**
 * Window-local radio controls, dispatched before a focused Compose button or slider can
 * react to Space. No global hotkeys or OS keyboard grabs. AWT delivers physical key events
 * independently of Compose focus and supports both keyboard layouts and the numeric keypad.
 */
internal class DesktopRadioKeyboardShortcuts(private val window: Window) : RadioKeyboardShortcuts {
    @Composable
    override fun Bind(
        enabled: Boolean,
        onStep: (Int) -> Unit,
        onPress: () -> Boolean,
        onRelease: () -> Unit,
    ) {
        val step = rememberUpdatedState(onStep)
        val press = rememberUpdatedState(onPress)
        val release = rememberUpdatedState(onRelease)
        DisposableEffect(window, enabled) {
            if (!enabled) {
                onDispose { }
            } else {
                val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                // Key codes track a held physical key even when Shift is released first.
                val held = mutableSetOf<Int>()
                var ownsPtt = false

                fun endPtt() {
                    if (ownsPtt) {
                        ownsPtt = false
                        release.value()
                    }
                }

                fun reset() {
                    held.clear()
                    endPtt()
                }

                val dispatcher = KeyEventDispatcher { event ->
                    if (!window.isFocused || manager.focusedWindow !== window) {
                        reset()
                        false
                    } else when (event.id) {
                        KeyEvent.KEY_PRESSED -> {
                            if (event.keyCode in held) {
                                // OS auto-repeat is deliberately ignored.
                                true
                            } else if (event.isControlDown || event.isAltDown || event.isMetaDown) {
                                false
                            } else {
                                val direction = when {
                                    event.keyCode == KeyEvent.VK_ADD || event.keyCode == KeyEvent.VK_PLUS ||
                                        event.keyChar == '+' -> 1
                                    event.keyCode == KeyEvent.VK_SUBTRACT || event.keyCode == KeyEvent.VK_MINUS ||
                                        event.keyChar == '-' -> -1
                                    else -> 0
                                }
                                when {
                                    event.keyCode == KeyEvent.VK_SPACE -> {
                                        held.add(event.keyCode)
                                        ownsPtt = press.value()
                                        true
                                    }
                                    direction != 0 -> {
                                        held.add(event.keyCode)
                                        // Do not change channel while keyboard PTT is held.
                                        if (KeyEvent.VK_SPACE !in held) step.value(direction)
                                        true
                                    }
                                    else -> false
                                }
                            }
                        }
                        KeyEvent.KEY_RELEASED -> {
                            if (held.remove(event.keyCode)) {
                                if (event.keyCode == KeyEvent.VK_SPACE) endPtt()
                                true
                            } else false
                        }
                        KeyEvent.KEY_TYPED -> {
                            // Suppress only the typed event belonging to an intercepted key.
                            held.isNotEmpty() && event.keyChar in charArrayOf(' ', '+', '-') &&
                                !event.isControlDown && !event.isAltDown && !event.isMetaDown
                        }
                        else -> false
                    }
                }
                val focusListener = object : WindowAdapter() {
                    override fun windowLostFocus(e: WindowEvent) = reset()
                }
                manager.addKeyEventDispatcher(dispatcher)
                window.addWindowFocusListener(focusListener)
                onDispose {
                    manager.removeKeyEventDispatcher(dispatcher)
                    window.removeWindowFocusListener(focusListener)
                    reset()
                }
            }
        }
    }
}
