package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ViewerScaleMode
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Describes the viewport and remote framebuffer geometry used by [RemoteInputController]
 * for forward and inverse coordinate projection.
 *
 * In [ViewerScaleMode.NATIVE_1_TO_1], [panX] and [panY] represent the positive scroll offset (in
 * framebuffer pixels) of the viewport's top-left corner inside the framebuffer.
 */
data class ViewportGeometry(
    val viewWidth: Float,
    val viewHeight: Float,
    val framebufferWidth: Int,
    val framebufferHeight: Int,
    val scaleMode: ViewerScaleMode,
    val panX: Float = 0f,
    val panY: Float = 0f
)

data class ProjectedPoint(
    val x: Int,
    val y: Int,
    val normalizedX: Float,
    val normalizedY: Float
)

data class ViewPoint(
    val x: Float,
    val y: Float
)

data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class MouseEventStep(
    val buttonMask: Int,
    val delayAfterMs: Long = 0L
)

data class XtKeyStroke(
    val scancode: Int,
    val requiresShift: Boolean = false
)

data class TranslatedKeyEvent(
    val keyCode: RemoteKeyCode? = null,
    val x11KeySym: Int,
    val xtScancode: Int,
    val pressed: Boolean
)

/**
 * Translates Android touch/trackpad gestures, mouse actions, IME text, modifier ribbons, and
 * atomic combos into exact framebuffer coordinates, X11 KeySyms (VNC), and PC/XT Set 1 Scancodes
 * (SPICE).
 */
@Singleton
class RemoteInputController @Inject constructor() {

    /**
     * Inverse scaling matrix: projects viewport touch coordinates `(viewX, viewY)` into exact
     * framebuffer coordinates `(0..fbWidth-1, 0..fbHeight-1)` and normalized `[0f..1f]`.
     *
     * - [ViewerScaleMode.FIT]: aspect-ratio preserving fit with centered letterboxing; touches
     *   inside letterbox bars clamp cleanly to the nearest framebuffer edge.
     * - [ViewerScaleMode.NATIVE_1_TO_1]: 1:1 pixel mapping with viewport pan offset `(panX, panY)`.
     */
    fun viewToFramebuffer(
        viewX: Float,
        viewY: Float,
        geometry: ViewportGeometry
    ): ProjectedPoint {
        val fbW = geometry.framebufferWidth.coerceAtLeast(1)
        val fbH = geometry.framebufferHeight.coerceAtLeast(1)
        if (geometry.viewWidth <= 0f || geometry.viewHeight <= 0f) {
            return ProjectedPoint(0, 0, 0f, 0f)
        }

        val rawFbX: Float
        val rawFbY: Float

        when (geometry.scaleMode) {
            ViewerScaleMode.FIT -> {
                val scale = minOf(
                    geometry.viewWidth / fbW.toFloat(),
                    geometry.viewHeight / fbH.toFloat()
                )
                val renderedWidth = fbW * scale
                val renderedHeight = fbH * scale
                val letterboxX = (geometry.viewWidth - renderedWidth) / 2f
                val letterboxY = (geometry.viewHeight - renderedHeight) / 2f
                rawFbX = (viewX - letterboxX) / scale
                rawFbY = (viewY - letterboxY) / scale
            }

            ViewerScaleMode.NATIVE_1_TO_1 -> {
                val maxPanX = (fbW.toFloat() - geometry.viewWidth).coerceAtLeast(0f)
                val maxPanY = (fbH.toFloat() - geometry.viewHeight).coerceAtLeast(0f)
                val effectivePanX = geometry.panX.coerceIn(0f, maxPanX)
                val effectivePanY = geometry.panY.coerceIn(0f, maxPanY)
                // If viewport is larger than framebuffer in 1:1 mode, center the framebuffer
                val centerOffsetX = ((geometry.viewWidth - fbW.toFloat()) / 2f).coerceAtLeast(0f)
                val centerOffsetY = ((geometry.viewHeight - fbH.toFloat()) / 2f).coerceAtLeast(0f)
                rawFbX = (viewX - centerOffsetX) + effectivePanX
                rawFbY = (viewY - centerOffsetY) + effectivePanY
            }
        }

        val maxX = (fbW - 1).coerceAtLeast(0)
        val maxY = (fbH - 1).coerceAtLeast(0)
        val clampedFbX = rawFbX.coerceIn(0f, maxX.toFloat())
        val clampedFbY = rawFbY.coerceIn(0f, maxY.toFloat())
        val pixelX = clampedFbX.roundToInt().coerceIn(0, maxX)
        val pixelY = clampedFbY.roundToInt().coerceIn(0, maxY)
        val normX = if (maxX > 0) clampedFbX / maxX.toFloat() else 0f
        val normY = if (maxY > 0) clampedFbY / maxY.toFloat() else 0f

        return ProjectedPoint(
            x = pixelX,
            y = pixelY,
            normalizedX = normX.coerceIn(0f, 1f),
            normalizedY = normY.coerceIn(0f, 1f)
        )
    }

    /**
     * Forward scaling matrix: projects framebuffer coordinates `(fbX, fbY)` into viewport space
     * (used to render the virtual cursor at the exact inverse of [viewToFramebuffer]).
     */
    fun framebufferToView(
        fbX: Float,
        fbY: Float,
        geometry: ViewportGeometry
    ): ViewPoint {
        val fbW = geometry.framebufferWidth.coerceAtLeast(1)
        val fbH = geometry.framebufferHeight.coerceAtLeast(1)
        if (geometry.viewWidth <= 0f || geometry.viewHeight <= 0f) {
            return ViewPoint(0f, 0f)
        }

        return when (geometry.scaleMode) {
            ViewerScaleMode.FIT -> {
                val scale = minOf(
                    geometry.viewWidth / fbW.toFloat(),
                    geometry.viewHeight / fbH.toFloat()
                )
                val renderedWidth = fbW * scale
                val renderedHeight = fbH * scale
                val letterboxX = (geometry.viewWidth - renderedWidth) / 2f
                val letterboxY = (geometry.viewHeight - renderedHeight) / 2f
                ViewPoint(
                    x = letterboxX + fbX * scale,
                    y = letterboxY + fbY * scale
                )
            }

            ViewerScaleMode.NATIVE_1_TO_1 -> {
                val maxPanX = (fbW.toFloat() - geometry.viewWidth).coerceAtLeast(0f)
                val maxPanY = (fbH.toFloat() - geometry.viewHeight).coerceAtLeast(0f)
                val effectivePanX = geometry.panX.coerceIn(0f, maxPanX)
                val effectivePanY = geometry.panY.coerceIn(0f, maxPanY)
                val centerOffsetX = ((geometry.viewWidth - fbW.toFloat()) / 2f).coerceAtLeast(0f)
                val centerOffsetY = ((geometry.viewHeight - fbH.toFloat()) / 2f).coerceAtLeast(0f)
                ViewPoint(
                    x = centerOffsetX + (fbX - effectivePanX),
                    y = centerOffsetY + (fbY - effectivePanY)
                )
            }
        }
    }

    /**
     * Converts normalized cursor coordinates `[0f..1f]` into integer framebuffer coordinates.
     */
    fun normalizedToFramebuffer(
        normalizedX: Float,
        normalizedY: Float,
        framebufferWidth: Int,
        framebufferHeight: Int
    ): Pair<Int, Int> {
        val maxX = (framebufferWidth - 1).coerceAtLeast(0)
        val maxY = (framebufferHeight - 1).coerceAtLeast(0)
        val px = (normalizedX.coerceIn(0f, 1f) * maxX).roundToInt().coerceIn(0, maxX)
        val py = (normalizedY.coerceIn(0f, 1f) * maxY).roundToInt().coerceIn(0, maxY)
        return px to py
    }

    /**
     * Applies relative [RemoteInputMode.TRACKPAD] motion scaled by [sensitivity]
     * (`AppSettings.trackpadSensitivity`) and clamped to `[0f..1f]`.
     */
    fun applyTrackpadDelta(
        currentX: Float,
        currentY: Float,
        dxNormalized: Float,
        dyNormalized: Float,
        sensitivity: Float
    ): NormalizedPoint {
        val safeSensitivity = sensitivity.coerceAtLeast(0.1f)
        val nextX = (currentX + dxNormalized * safeSensitivity).coerceIn(0f, 1f)
        val nextY = (currentY + dyNormalized * safeSensitivity).coerceIn(0f, 1f)
        return NormalizedPoint(nextX, nextY)
    }

    /**
     * Applies a pointer gesture according to [inputMode]:
     * - [RemoteInputMode.DIRECT]: projects absolute touch `(viewX, viewY)` via inverse matrix.
     * - [RemoteInputMode.TRACKPAD]: applies relative delta `(deltaViewX, deltaViewY)` scaled by [sensitivity].
     */
    fun handlePointerInput(
        inputMode: RemoteInputMode,
        currentCursorX: Float,
        currentCursorY: Float,
        viewX: Float,
        viewY: Float,
        deltaViewX: Float,
        deltaViewY: Float,
        geometry: ViewportGeometry,
        sensitivity: Float
    ): ProjectedPoint = when (inputMode) {
        RemoteInputMode.DIRECT -> viewToFramebuffer(viewX, viewY, geometry)
        RemoteInputMode.TRACKPAD -> {
            val denomW = geometry.viewWidth.coerceAtLeast(1f)
            val denomH = geometry.viewHeight.coerceAtLeast(1f)
            val next = applyTrackpadDelta(
                currentX = currentCursorX,
                currentY = currentCursorY,
                dxNormalized = deltaViewX / denomW,
                dyNormalized = deltaViewY / denomH,
                sensitivity = sensitivity
            )
            val (px, py) = normalizedToFramebuffer(
                next.x,
                next.y,
                geometry.framebufferWidth,
                geometry.framebufferHeight
            )
            ProjectedPoint(px, py, next.x, next.y)
        }
    }

    /**
     * Translates a [RemoteMouseAction] into the ordered sequence of RFB/SPICE pointer button masks.
     */
    fun mapMouseAction(action: RemoteMouseAction): List<MouseEventStep> = when (action) {
        RemoteMouseAction.LEFT_CLICK -> listOf(
            MouseEventStep(RfbConstants.BUTTON_LEFT, CLICK_HOLD_MS),
            MouseEventStep(0)
        )
        RemoteMouseAction.DOUBLE_CLICK -> listOf(
            MouseEventStep(RfbConstants.BUTTON_LEFT, CLICK_HOLD_MS),
            MouseEventStep(0, DOUBLE_CLICK_GAP_MS),
            MouseEventStep(RfbConstants.BUTTON_LEFT, CLICK_HOLD_MS),
            MouseEventStep(0)
        )
        RemoteMouseAction.RIGHT_CLICK -> listOf(
            MouseEventStep(RfbConstants.BUTTON_RIGHT, CLICK_HOLD_MS),
            MouseEventStep(0)
        )
        RemoteMouseAction.SCROLL_UP -> listOf(
            MouseEventStep(RfbConstants.BUTTON_SCROLL_UP, SCROLL_HOLD_MS),
            MouseEventStep(0)
        )
        RemoteMouseAction.SCROLL_DOWN -> listOf(
            MouseEventStep(RfbConstants.BUTTON_SCROLL_DOWN, SCROLL_HOLD_MS),
            MouseEventStep(0)
        )
    }

    /**
     * Translates a [RemoteKeyCode] to its standard X11 KeySym (used by VNC RFB 3.8).
     */
    fun keyCodeToX11KeySym(keyCode: RemoteKeyCode): Int = when (keyCode) {
        RemoteKeyCode.ESC -> 0xFF1B
        RemoteKeyCode.TAB -> 0xFF09
        RemoteKeyCode.CTRL -> 0xFFE3 // XK_Control_L
        RemoteKeyCode.SHIFT -> 0xFFE1 // XK_Shift_L
        RemoteKeyCode.ALT -> 0xFFE9 // XK_Alt_L
        RemoteKeyCode.WIN -> 0xFFEB // XK_Super_L
        RemoteKeyCode.ARROW_LEFT -> 0xFF51
        RemoteKeyCode.ARROW_UP -> 0xFF52
        RemoteKeyCode.ARROW_RIGHT -> 0xFF53
        RemoteKeyCode.ARROW_DOWN -> 0xFF54
        RemoteKeyCode.ENTER -> 0xFF0D
        RemoteKeyCode.BACKSPACE -> 0xFF08
        RemoteKeyCode.DELETE -> 0xFFFF
        RemoteKeyCode.HOME -> 0xFF50
        RemoteKeyCode.END -> 0xFF57
        RemoteKeyCode.PAGE_UP -> 0xFF55
        RemoteKeyCode.PAGE_DOWN -> 0xFF56
        RemoteKeyCode.F1 -> 0xFFBE
        RemoteKeyCode.F2 -> 0xFFBF
        RemoteKeyCode.F3 -> 0xFFC0
        RemoteKeyCode.F4 -> 0xFFC1
        RemoteKeyCode.F5 -> 0xFFC2
        RemoteKeyCode.F6 -> 0xFFC3
        RemoteKeyCode.F7 -> 0xFFC4
        RemoteKeyCode.F8 -> 0xFFC5
        RemoteKeyCode.F9 -> 0xFFC6
        RemoteKeyCode.F10 -> 0xFFC7
        RemoteKeyCode.F11 -> 0xFFC8
        RemoteKeyCode.F12 -> 0xFFC9
    }

    /**
     * Translates a [RemoteKeyCode] to its PC/XT Set 1 make scancode (used by SPICE Inputs channel).
     * Extended (`0xE0`-prefixed) keys are encoded as `0xE000 | make`.
     */
    fun keyCodeToXtScancode(keyCode: RemoteKeyCode): Int = when (keyCode) {
        RemoteKeyCode.ESC -> 0x01
        RemoteKeyCode.TAB -> 0x0F
        RemoteKeyCode.CTRL -> 0x1D // Left Ctrl
        RemoteKeyCode.SHIFT -> 0x2A // Left Shift
        RemoteKeyCode.ALT -> 0x38 // Left Alt
        RemoteKeyCode.WIN -> 0xE05B // Left Super / Win
        RemoteKeyCode.ARROW_LEFT -> 0xE04B
        RemoteKeyCode.ARROW_UP -> 0xE048
        RemoteKeyCode.ARROW_RIGHT -> 0xE04D
        RemoteKeyCode.ARROW_DOWN -> 0xE050
        RemoteKeyCode.ENTER -> 0x1C
        RemoteKeyCode.BACKSPACE -> 0x0E
        RemoteKeyCode.DELETE -> 0xE053
        RemoteKeyCode.HOME -> 0xE047
        RemoteKeyCode.END -> 0xE04F
        RemoteKeyCode.PAGE_UP -> 0xE049
        RemoteKeyCode.PAGE_DOWN -> 0xE051
        RemoteKeyCode.F1 -> 0x3B
        RemoteKeyCode.F2 -> 0x3C
        RemoteKeyCode.F3 -> 0x3D
        RemoteKeyCode.F4 -> 0x3E
        RemoteKeyCode.F5 -> 0x3F
        RemoteKeyCode.F6 -> 0x40
        RemoteKeyCode.F7 -> 0x41
        RemoteKeyCode.F8 -> 0x42
        RemoteKeyCode.F9 -> 0x43
        RemoteKeyCode.F10 -> 0x44
        RemoteKeyCode.F11 -> 0x57
        RemoteKeyCode.F12 -> 0x58
    }

    /**
     * Converts a single IME / Unicode character to its X11 KeySym.
     */
    fun charToX11KeySym(ch: Char): Int = when (ch) {
        '\n', '\r' -> 0xFF0D
        '\t' -> 0xFF09
        '\b' -> 0xFF08
        '\u001B' -> 0xFF1B
        else -> {
            val code = ch.code
            when {
                code in 0x0020..0x007E -> code
                code in 0x00A0..0x00FF -> code
                code > 0x00FF -> 0x01000000 or code
                else -> 0
            }
        }
    }

    /**
     * Converts an ASCII character to its US-QWERTY PC/XT Set 1 scancode and Shift requirement.
     */
    fun charToXtScancode(ch: Char): XtKeyStroke? = XT_CHAR_MAP[ch]

    /**
     * Builds the ordered press/release sequence for a single [RemoteKeyCode] tap with optional
     * active [modifiers].
     */
    fun mapKeyTap(
        keyCode: RemoteKeyCode,
        modifiers: Set<RemoteKeyCode> = emptySet()
    ): List<TranslatedKeyEvent> {
        val orderedModifiers = modifiers.toList()
        val events = ArrayList<TranslatedKeyEvent>(orderedModifiers.size * 2 + 2)
        for (mod in orderedModifiers) {
            events += toKeyEvent(mod, pressed = true)
        }
        events += toKeyEvent(keyCode, pressed = true)
        events += toKeyEvent(keyCode, pressed = false)
        for (mod in orderedModifiers.asReversed()) {
            events += toKeyEvent(mod, pressed = false)
        }
        return events
    }

    /**
     * Builds the ordered atomic press/release sequence for [RemoteKeyCombo] (`Ctrl+Alt+Del`,
     * `Alt+Tab`), carrying both X11 KeySyms and XT Scancodes.
     */
    fun mapKeyCombo(combo: RemoteKeyCombo): List<TranslatedKeyEvent> = when (combo) {
        RemoteKeyCombo.CTRL_ALT_DEL -> listOf(
            toKeyEvent(RemoteKeyCode.CTRL, pressed = true),
            toKeyEvent(RemoteKeyCode.ALT, pressed = true),
            toKeyEvent(RemoteKeyCode.DELETE, pressed = true),
            toKeyEvent(RemoteKeyCode.DELETE, pressed = false),
            toKeyEvent(RemoteKeyCode.ALT, pressed = false),
            toKeyEvent(RemoteKeyCode.CTRL, pressed = false)
        )
        RemoteKeyCombo.ALT_TAB -> listOf(
            toKeyEvent(RemoteKeyCode.ALT, pressed = true),
            toKeyEvent(RemoteKeyCode.TAB, pressed = true),
            toKeyEvent(RemoteKeyCode.TAB, pressed = false),
            toKeyEvent(RemoteKeyCode.ALT, pressed = false)
        )
    }

    /**
     * Translates IME text into an ordered stream of X11 KeySym press/release pairs for VNC.
     */
    fun mapTextToX11Events(text: String): List<Pair<Int, Boolean>> {
        val events = ArrayList<Pair<Int, Boolean>>(text.length * 2)
        for (ch in text) {
            val sym = charToX11KeySym(ch)
            if (sym != 0) {
                events += sym to true
                events += sym to false
            }
        }
        return events
    }

    /**
     * Translates IME text into an ordered stream of PC/XT scancode press/release pairs for SPICE,
     * wrapping uppercase and shifted symbols with Left Shift (`0x2A`).
     */
    fun mapTextToXtEvents(text: String): List<Pair<Int, Boolean>> {
        val shiftCode = keyCodeToXtScancode(RemoteKeyCode.SHIFT)
        val events = ArrayList<Pair<Int, Boolean>>(text.length * 4)
        for (ch in text) {
            val stroke = charToXtScancode(ch) ?: continue
            if (stroke.requiresShift) {
                events += shiftCode to true
            }
            events += stroke.scancode to true
            events += stroke.scancode to false
            if (stroke.requiresShift) {
                events += shiftCode to false
            }
        }
        return events
    }

    fun toKeyEvent(keyCode: RemoteKeyCode, pressed: Boolean): TranslatedKeyEvent =
        TranslatedKeyEvent(
            keyCode = keyCode,
            x11KeySym = keyCodeToX11KeySym(keyCode),
            xtScancode = keyCodeToXtScancode(keyCode),
            pressed = pressed
        )

    companion object {
        private const val CLICK_HOLD_MS = 20L
        private const val DOUBLE_CLICK_GAP_MS = 50L
        private const val SCROLL_HOLD_MS = 10L

        private val XT_CHAR_MAP: Map<Char, XtKeyStroke> = buildMap {
            // Digits row
            put('1', XtKeyStroke(0x02)); put('!', XtKeyStroke(0x02, true))
            put('2', XtKeyStroke(0x03)); put('@', XtKeyStroke(0x03, true))
            put('3', XtKeyStroke(0x04)); put('#', XtKeyStroke(0x04, true))
            put('4', XtKeyStroke(0x05)); put('$', XtKeyStroke(0x05, true))
            put('5', XtKeyStroke(0x06)); put('%', XtKeyStroke(0x06, true))
            put('6', XtKeyStroke(0x07)); put('^', XtKeyStroke(0x07, true))
            put('7', XtKeyStroke(0x08)); put('&', XtKeyStroke(0x08, true))
            put('8', XtKeyStroke(0x09)); put('*', XtKeyStroke(0x09, true))
            put('9', XtKeyStroke(0x0A)); put('(', XtKeyStroke(0x0A, true))
            put('0', XtKeyStroke(0x0B)); put(')', XtKeyStroke(0x0B, true))
            put('-', XtKeyStroke(0x0C)); put('_', XtKeyStroke(0x0C, true))
            put('=', XtKeyStroke(0x0D)); put('+', XtKeyStroke(0x0D, true))

            // Top letter row
            put('q', XtKeyStroke(0x10)); put('Q', XtKeyStroke(0x10, true))
            put('w', XtKeyStroke(0x11)); put('W', XtKeyStroke(0x11, true))
            put('e', XtKeyStroke(0x12)); put('E', XtKeyStroke(0x12, true))
            put('r', XtKeyStroke(0x13)); put('R', XtKeyStroke(0x13, true))
            put('t', XtKeyStroke(0x14)); put('T', XtKeyStroke(0x14, true))
            put('y', XtKeyStroke(0x15)); put('Y', XtKeyStroke(0x15, true))
            put('u', XtKeyStroke(0x16)); put('U', XtKeyStroke(0x16, true))
            put('i', XtKeyStroke(0x17)); put('I', XtKeyStroke(0x17, true))
            put('o', XtKeyStroke(0x18)); put('O', XtKeyStroke(0x18, true))
            put('p', XtKeyStroke(0x19)); put('P', XtKeyStroke(0x19, true))
            put('[', XtKeyStroke(0x1A)); put('{', XtKeyStroke(0x1A, true))
            put(']', XtKeyStroke(0x1B)); put('}', XtKeyStroke(0x1B, true))

            // Home letter row
            put('a', XtKeyStroke(0x1E)); put('A', XtKeyStroke(0x1E, true))
            put('s', XtKeyStroke(0x1F)); put('S', XtKeyStroke(0x1F, true))
            put('d', XtKeyStroke(0x20)); put('D', XtKeyStroke(0x20, true))
            put('f', XtKeyStroke(0x21)); put('F', XtKeyStroke(0x21, true))
            put('g', XtKeyStroke(0x22)); put('G', XtKeyStroke(0x22, true))
            put('h', XtKeyStroke(0x23)); put('H', XtKeyStroke(0x23, true))
            put('j', XtKeyStroke(0x24)); put('J', XtKeyStroke(0x24, true))
            put('k', XtKeyStroke(0x25)); put('K', XtKeyStroke(0x25, true))
            put('l', XtKeyStroke(0x26)); put('L', XtKeyStroke(0x26, true))
            put(';', XtKeyStroke(0x27)); put(':', XtKeyStroke(0x27, true))
            put('\'', XtKeyStroke(0x28)); put('"', XtKeyStroke(0x28, true))
            put('`', XtKeyStroke(0x29)); put('~', XtKeyStroke(0x29, true))
            put('\\', XtKeyStroke(0x2B)); put('|', XtKeyStroke(0x2B, true))

            // Bottom letter row
            put('z', XtKeyStroke(0x2C)); put('Z', XtKeyStroke(0x2C, true))
            put('x', XtKeyStroke(0x2D)); put('X', XtKeyStroke(0x2D, true))
            put('c', XtKeyStroke(0x2E)); put('C', XtKeyStroke(0x2E, true))
            put('v', XtKeyStroke(0x2F)); put('V', XtKeyStroke(0x2F, true))
            put('b', XtKeyStroke(0x30)); put('B', XtKeyStroke(0x30, true))
            put('n', XtKeyStroke(0x31)); put('N', XtKeyStroke(0x31, true))
            put('m', XtKeyStroke(0x32)); put('M', XtKeyStroke(0x32, true))
            put(',', XtKeyStroke(0x33)); put('<', XtKeyStroke(0x33, true))
            put('.', XtKeyStroke(0x34)); put('>', XtKeyStroke(0x34, true))
            put('/', XtKeyStroke(0x35)); put('?', XtKeyStroke(0x35, true))

            // Whitespace & control keys
            put(' ', XtKeyStroke(0x39))
            put('\n', XtKeyStroke(0x1C))
            put('\r', XtKeyStroke(0x1C))
            put('\t', XtKeyStroke(0x0F))
            put('\b', XtKeyStroke(0x0E))
            put('\u001B', XtKeyStroke(0x01))
        }
    }
}
