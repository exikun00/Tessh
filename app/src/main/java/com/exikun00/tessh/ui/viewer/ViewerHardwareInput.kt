package com.exikun00.tessh.ui.viewer

import android.view.KeyCharacterMap
import android.view.KeyEvent as AndroidKeyEvent
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteMouseAction
import kotlin.math.abs

/**
 * Accumulates discrete or high-resolution fractional scroll deltas (from mouse wheels,
 * hardware touchpads, or two-finger touch gestures) into bounded [RemoteMouseAction] ticks.
 *
 * Sign convention matches Compose `PointerInputChange.scrollDelta.y`:
 * - negative delta => [RemoteMouseAction.SCROLL_UP]
 * - positive delta => [RemoteMouseAction.SCROLL_DOWN]
 */
internal class ViewerScrollAccumulator(
    private val stepThreshold: Float = 1f,
    private val maxStepsPerEvent: Int = 5
) {
    private var remainder: Float = 0f

    fun consume(deltaY: Float): List<RemoteMouseAction> {
        if (!deltaY.isFinite() || deltaY == 0f) return emptyList()

        // Reset residual fractional drift when user reverses scroll direction
        if ((remainder > 0f && deltaY < 0f) || (remainder < 0f && deltaY > 0f)) {
            remainder = 0f
        }
        remainder += deltaY

        val steps = (abs(remainder) / stepThreshold).toInt()
        if (steps <= 0) return emptyList()

        val action = if (remainder < 0f) {
            RemoteMouseAction.SCROLL_UP
        } else {
            RemoteMouseAction.SCROLL_DOWN
        }

        val consumedAmount = steps * stepThreshold
        remainder = if (remainder < 0f) {
            remainder + consumedAmount
        } else {
            remainder - consumedAmount
        }

        val emittedCount = steps.coerceAtMost(maxStepsPerEvent)
        return List(emittedCount) { action }
    }

    fun reset() {
        remainder = 0f
    }
}

internal sealed interface ViewerHardwareKeyAction {
    data class KeyTap(
        val keyCode: RemoteKeyCode,
        val modifiers: Set<RemoteKeyCode>
    ) : ViewerHardwareKeyAction

    data class TextWithModifiers(
        val text: String,
        val modifiers: Set<RemoteKeyCode>
    ) : ViewerHardwareKeyAction

    data class DirectText(val text: String) : ViewerHardwareKeyAction

    data object ConsumeOnly : ViewerHardwareKeyAction

    data object PassThrough : ViewerHardwareKeyAction
}

/**
 * Stateless/lightweight hardware keyboard mapper for Remote Viewer so USB/Bluetooth keyboards
 * work immediately without summoning the soft IME.
 */
internal class ViewerHardwareKeyMapper {
    private var metaPressedAlone: Boolean = false

    fun onKeyDown(
        keyCode: Int,
        isCtrl: Boolean,
        isAlt: Boolean,
        isShift: Boolean,
        isMeta: Boolean,
        unicodeChar: Int,
        baseUnicodeChar: Int
    ): ViewerHardwareKeyAction {
        if (isSystemPassthroughKey(keyCode)) {
            return ViewerHardwareKeyAction.PassThrough
        }

        if (isModifierKeyCode(keyCode)) {
            if (keyCode == AndroidKeyEvent.KEYCODE_META_LEFT ||
                keyCode == AndroidKeyEvent.KEYCODE_META_RIGHT
            ) {
                metaPressedAlone = true
            } else {
                metaPressedAlone = false
            }
            return ViewerHardwareKeyAction.ConsumeOnly
        }

        metaPressedAlone = false

        val modifiers = buildSet {
            if (isCtrl) add(RemoteKeyCode.CTRL)
            if (isAlt) add(RemoteKeyCode.ALT)
            if (isShift) add(RemoteKeyCode.SHIFT)
            if (isMeta) add(RemoteKeyCode.WIN)
        }

        val specialKey = mapAndroidKeyCodeToRemoteKey(keyCode)
        if (specialKey != null) {
            return ViewerHardwareKeyAction.KeyTap(specialKey, modifiers)
        }

        val hasNonShiftModifier = isCtrl || isAlt || isMeta
        if (hasNonShiftModifier) {
            val cleanBase = sanitizeUnicode(baseUnicodeChar)
                ?: sanitizeUnicode(unicodeChar)
                ?: fallbackAsciiFromKeyCode(keyCode)
            if (cleanBase != null) {
                return ViewerHardwareKeyAction.TextWithModifiers(
                    text = cleanBase.lowercaseChar().toString(),
                    modifiers = modifiers
                )
            }
            return ViewerHardwareKeyAction.ConsumeOnly
        }

        val cleanChar = sanitizeUnicode(unicodeChar)
        if (cleanChar != null) {
            return ViewerHardwareKeyAction.DirectText(cleanChar.toString())
        }

        return ViewerHardwareKeyAction.PassThrough
    }

    fun onKeyUp(keyCode: Int): ViewerHardwareKeyAction {
        if (isSystemPassthroughKey(keyCode)) {
            return ViewerHardwareKeyAction.PassThrough
        }
        if (keyCode == AndroidKeyEvent.KEYCODE_META_LEFT ||
            keyCode == AndroidKeyEvent.KEYCODE_META_RIGHT
        ) {
            val shouldTapWin = metaPressedAlone
            metaPressedAlone = false
            return if (shouldTapWin) {
                ViewerHardwareKeyAction.KeyTap(RemoteKeyCode.WIN, emptySet())
            } else {
                ViewerHardwareKeyAction.ConsumeOnly
            }
        }
        if (isModifierKeyCode(keyCode)) {
            return ViewerHardwareKeyAction.ConsumeOnly
        }
        return ViewerHardwareKeyAction.ConsumeOnly
    }

    fun reset() {
        metaPressedAlone = false
    }

    private fun sanitizeUnicode(codePoint: Int): Char? {
        if (codePoint <= 0) return null
        if ((codePoint and KeyCharacterMap.COMBINING_ACCENT) != 0) return null
        return codePoint.toChar()
    }

    private fun isModifierKeyCode(keyCode: Int): Boolean = when (keyCode) {
        AndroidKeyEvent.KEYCODE_CTRL_LEFT,
        AndroidKeyEvent.KEYCODE_CTRL_RIGHT,
        AndroidKeyEvent.KEYCODE_ALT_LEFT,
        AndroidKeyEvent.KEYCODE_ALT_RIGHT,
        AndroidKeyEvent.KEYCODE_SHIFT_LEFT,
        AndroidKeyEvent.KEYCODE_SHIFT_RIGHT,
        AndroidKeyEvent.KEYCODE_META_LEFT,
        AndroidKeyEvent.KEYCODE_META_RIGHT,
        AndroidKeyEvent.KEYCODE_CAPS_LOCK,
        AndroidKeyEvent.KEYCODE_NUM_LOCK,
        AndroidKeyEvent.KEYCODE_SCROLL_LOCK -> true
        else -> false
    }

    private fun isSystemPassthroughKey(keyCode: Int): Boolean = when (keyCode) {
        AndroidKeyEvent.KEYCODE_BACK,
        AndroidKeyEvent.KEYCODE_HOME,
        AndroidKeyEvent.KEYCODE_APP_SWITCH,
        AndroidKeyEvent.KEYCODE_VOLUME_UP,
        AndroidKeyEvent.KEYCODE_VOLUME_DOWN,
        AndroidKeyEvent.KEYCODE_VOLUME_MUTE,
        AndroidKeyEvent.KEYCODE_POWER,
        AndroidKeyEvent.KEYCODE_CAMERA,
        AndroidKeyEvent.KEYCODE_HEADSETHOOK -> true
        else -> false
    }

    private fun mapAndroidKeyCodeToRemoteKey(keyCode: Int): RemoteKeyCode? = when (keyCode) {
        AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> RemoteKeyCode.ENTER
        AndroidKeyEvent.KEYCODE_DEL -> RemoteKeyCode.BACKSPACE
        AndroidKeyEvent.KEYCODE_FORWARD_DEL -> RemoteKeyCode.DELETE
        AndroidKeyEvent.KEYCODE_ESCAPE -> RemoteKeyCode.ESC
        AndroidKeyEvent.KEYCODE_TAB -> RemoteKeyCode.TAB
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> RemoteKeyCode.ARROW_LEFT
        AndroidKeyEvent.KEYCODE_DPAD_UP -> RemoteKeyCode.ARROW_UP
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> RemoteKeyCode.ARROW_DOWN
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> RemoteKeyCode.ARROW_RIGHT
        AndroidKeyEvent.KEYCODE_MOVE_HOME -> RemoteKeyCode.HOME
        AndroidKeyEvent.KEYCODE_MOVE_END -> RemoteKeyCode.END
        AndroidKeyEvent.KEYCODE_PAGE_UP -> RemoteKeyCode.PAGE_UP
        AndroidKeyEvent.KEYCODE_PAGE_DOWN -> RemoteKeyCode.PAGE_DOWN
        AndroidKeyEvent.KEYCODE_F1 -> RemoteKeyCode.F1
        AndroidKeyEvent.KEYCODE_F2 -> RemoteKeyCode.F2
        AndroidKeyEvent.KEYCODE_F3 -> RemoteKeyCode.F3
        AndroidKeyEvent.KEYCODE_F4 -> RemoteKeyCode.F4
        AndroidKeyEvent.KEYCODE_F5 -> RemoteKeyCode.F5
        AndroidKeyEvent.KEYCODE_F6 -> RemoteKeyCode.F6
        AndroidKeyEvent.KEYCODE_F7 -> RemoteKeyCode.F7
        AndroidKeyEvent.KEYCODE_F8 -> RemoteKeyCode.F8
        AndroidKeyEvent.KEYCODE_F9 -> RemoteKeyCode.F9
        AndroidKeyEvent.KEYCODE_F10 -> RemoteKeyCode.F10
        AndroidKeyEvent.KEYCODE_F11 -> RemoteKeyCode.F11
        AndroidKeyEvent.KEYCODE_F12 -> RemoteKeyCode.F12
        else -> null
    }

    private fun fallbackAsciiFromKeyCode(keyCode: Int): Char? = when (keyCode) {
        in AndroidKeyEvent.KEYCODE_A..AndroidKeyEvent.KEYCODE_Z ->
            ('a'.code + (keyCode - AndroidKeyEvent.KEYCODE_A)).toChar()
        in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 ->
            ('0'.code + (keyCode - AndroidKeyEvent.KEYCODE_0)).toChar()
        AndroidKeyEvent.KEYCODE_SPACE -> ' '
        else -> null
    }
}
