package com.exikun00.tessh.ui.viewer

import android.view.KeyEvent
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteMouseAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerHardwareInputTest {

    @Test
    fun `ViewerScrollAccumulator converts discrete and fractional deltas into scroll actions`() {
        val acc = ViewerScrollAccumulator(stepThreshold = 1f, maxStepsPerEvent = 5)

        // Negative deltaY => SCROLL_UP, positive => SCROLL_DOWN
        assertEquals(listOf(RemoteMouseAction.SCROLL_UP), acc.consume(-1f))
        assertEquals(listOf(RemoteMouseAction.SCROLL_DOWN, RemoteMouseAction.SCROLL_DOWN), acc.consume(2f))

        // Fractional touchpad accumulation
        assertTrue(acc.consume(-0.4f).isEmpty())
        assertTrue(acc.consume(-0.4f).isEmpty())
        assertEquals(listOf(RemoteMouseAction.SCROLL_UP), acc.consume(-0.4f))

        // Reversal resets leftover fractional drift cleanly
        assertTrue(acc.consume(0.5f).isEmpty())
        assertEquals(listOf(RemoteMouseAction.SCROLL_DOWN), acc.consume(0.6f))

        // Bounded burst cap
        assertEquals(5, acc.consume(20f).size)
    }

    @Test
    fun `ViewerHardwareKeyMapper maps special keys, modifier combos, Win tap, and direct text`() {
        val mapper = ViewerHardwareKeyMapper()

        // Plain printable character
        assertEquals(
            ViewerHardwareKeyAction.DirectText("a"),
            mapper.onKeyDown(
                keyCode = KeyEvent.KEYCODE_A,
                isCtrl = false,
                isAlt = false,
                isShift = false,
                isMeta = false,
                unicodeChar = 'a'.code,
                baseUnicodeChar = 'a'.code
            )
        )

        // Ctrl+C hardware shortcut
        assertEquals(
            ViewerHardwareKeyAction.TextWithModifiers("c", setOf(RemoteKeyCode.CTRL)),
            mapper.onKeyDown(
                keyCode = KeyEvent.KEYCODE_C,
                isCtrl = true,
                isAlt = false,
                isShift = false,
                isMeta = false,
                unicodeChar = 0,
                baseUnicodeChar = 'c'.code
            )
        )

        // Alt+Tab special key combo
        assertEquals(
            ViewerHardwareKeyAction.KeyTap(RemoteKeyCode.TAB, setOf(RemoteKeyCode.ALT)),
            mapper.onKeyDown(
                keyCode = KeyEvent.KEYCODE_TAB,
                isCtrl = false,
                isAlt = true,
                isShift = false,
                isMeta = false,
                unicodeChar = 0,
                baseUnicodeChar = 0
            )
        )

        // Standalone Meta/Win press + release emits WIN tap
        assertEquals(
            ViewerHardwareKeyAction.ConsumeOnly,
            mapper.onKeyDown(
                keyCode = KeyEvent.KEYCODE_META_LEFT,
                isCtrl = false,
                isAlt = false,
                isShift = false,
                isMeta = true,
                unicodeChar = 0,
                baseUnicodeChar = 0
            )
        )
        assertEquals(
            ViewerHardwareKeyAction.KeyTap(RemoteKeyCode.WIN, emptySet()),
            mapper.onKeyUp(KeyEvent.KEYCODE_META_LEFT)
        )

        // System keys pass through to Android
        assertEquals(
            ViewerHardwareKeyAction.PassThrough,
            mapper.onKeyDown(
                keyCode = KeyEvent.KEYCODE_BACK,
                isCtrl = false,
                isAlt = false,
                isShift = false,
                isMeta = false,
                unicodeChar = 0,
                baseUnicodeChar = 0
            )
        )
    }
}
