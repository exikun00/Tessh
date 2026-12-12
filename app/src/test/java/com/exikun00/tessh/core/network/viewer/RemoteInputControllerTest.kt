package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteKeyCombo
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ViewerScaleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteInputControllerTest {

    private lateinit var controller: RemoteInputController

    @Before
    fun setUp() {
        controller = RemoteInputController()
    }

    @Test
    fun fitMode_landscapeFramebufferInPortraitViewport_inverseProjectsWithVerticalLetterboxing() {
        // 1920x1080 framebuffer fitted inside a 960x1000 viewport -> scale = 0.5
        // Rendered size = 960x540, vertical letterbox = (1000 - 540) / 2 = 230px top & bottom
        val geometry = ViewportGeometry(
            viewWidth = 960f,
            viewHeight = 1000f,
            framebufferWidth = 1920,
            framebufferHeight = 1080,
            scaleMode = ViewerScaleMode.FIT
        )

        // Top-left of rendered content (0, 230) -> (0, 0)
        val topLeft = controller.viewToFramebuffer(0f, 230f, geometry)
        assertEquals(0, topLeft.x)
        assertEquals(0, topLeft.y)
        assertEquals(0f, topLeft.normalizedX, 0.001f)
        assertEquals(0f, topLeft.normalizedY, 0.001f)

        // Center of viewport (480, 500) -> (960, 540)
        val center = controller.viewToFramebuffer(480f, 500f, geometry)
        assertEquals(960, center.x)
        assertEquals(540, center.y)

        // Touch inside top letterbox bar (480, 50) clamps Y cleanly to 0
        val topBar = controller.viewToFramebuffer(480f, 50f, geometry)
        assertEquals(960, topBar.x)
        assertEquals(0, topBar.y)

        // Touch inside bottom letterbox bar (960, 990) clamps to bottom-right (1919, 1079)
        val bottomBar = controller.viewToFramebuffer(960f, 990f, geometry)
        assertEquals(1919, bottomBar.x)
        assertEquals(1079, bottomBar.y)
    }

    @Test
    fun fitMode_squareFramebufferInWideViewport_inverseProjectsWithHorizontalLetterboxing() {
        // 500x500 framebuffer fitted inside a 1000x500 viewport -> scale = 1.0
        // Horizontal letterbox = 250px left & right
        val geometry = ViewportGeometry(
            viewWidth = 1000f,
            viewHeight = 500f,
            framebufferWidth = 500,
            framebufferHeight = 500,
            scaleMode = ViewerScaleMode.FIT
        )

        val insideLeftBar = controller.viewToFramebuffer(100f, 250f, geometry)
        assertEquals(0, insideLeftBar.x)
        assertEquals(250, insideLeftBar.y)

        val midContent = controller.viewToFramebuffer(500f, 250f, geometry)
        assertEquals(250, midContent.x)
        assertEquals(250, midContent.y)

        // Forward + inverse round-trip check
        val viewPt = controller.framebufferToView(320f, 140f, geometry)
        val roundTrip = controller.viewToFramebuffer(viewPt.x, viewPt.y, geometry)
        assertEquals(320, roundTrip.x)
        assertEquals(140, roundTrip.y)
    }

    @Test
    fun native1To1Mode_panningProjectionMapsExactPixelsAndClamps() {
        val geometry = ViewportGeometry(
            viewWidth = 800f,
            viewHeight = 600f,
            framebufferWidth = 1920,
            framebufferHeight = 1080,
            scaleMode = ViewerScaleMode.NATIVE_1_TO_1,
            panX = 300f,
            panY = 200f
        )

        val hit = controller.viewToFramebuffer(120f, 80f, geometry)
        assertEquals(420, hit.x)
        assertEquals(280, hit.y)

        // Round-trip forward projection
        val viewPt = controller.framebufferToView(420f, 280f, geometry)
        assertEquals(120f, viewPt.x, 0.01f)
        assertEquals(80f, viewPt.y, 0.01f)

        // Excess pan clamps to (fb - view) = (1120, 480)
        val overPanned = geometry.copy(panX = 5000f, panY = 5000f)
        val corner = controller.viewToFramebuffer(799f, 599f, overPanned)
        assertEquals(1919, corner.x)
        assertEquals(1079, corner.y)
    }

    @Test
    fun trackpadMode_scalesDeltaBySensitivityAndClampsToUnitBounds() {
        val moved = controller.applyTrackpadDelta(
            currentX = 0.5f,
            currentY = 0.5f,
            dxNormalized = 0.1f,
            dyNormalized = -0.2f,
            sensitivity = 1.25f
        )
        assertEquals(0.625f, moved.x, 0.0001f)
        assertEquals(0.25f, moved.y, 0.0001f)

        val highSensitivity = controller.applyTrackpadDelta(
            currentX = 0.8f,
            currentY = 0.1f,
            dxNormalized = 0.2f,
            dyNormalized = -0.2f,
            sensitivity = 2.0f
        )
        assertEquals(1.0f, highSensitivity.x, 0.0001f)
        assertEquals(0.0f, highSensitivity.y, 0.0001f)
    }

    @Test
    fun handlePointerInput_supportsBothDirectAndTrackpadModes() {
        val geometry = ViewportGeometry(
            viewWidth = 1000f,
            viewHeight = 500f,
            framebufferWidth = 1000,
            framebufferHeight = 500,
            scaleMode = ViewerScaleMode.FIT
        )

        val direct = controller.handlePointerInput(
            inputMode = RemoteInputMode.DIRECT,
            currentCursorX = 0.5f,
            currentCursorY = 0.5f,
            viewX = 250f,
            viewY = 125f,
            deltaViewX = 0f,
            deltaViewY = 0f,
            geometry = geometry,
            sensitivity = 1.25f
        )
        assertEquals(250, direct.x)
        assertEquals(125, direct.y)

        val trackpad = controller.handlePointerInput(
            inputMode = RemoteInputMode.TRACKPAD,
            currentCursorX = 0.5f,
            currentCursorY = 0.5f,
            viewX = 0f,
            viewY = 0f,
            deltaViewX = 100f, // +0.1 normalized * 1.5 = +0.15 -> 0.65
            deltaViewY = 50f,  // +0.1 normalized * 1.5 = +0.15 -> 0.65
            geometry = geometry,
            sensitivity = 1.5f
        )
        assertEquals(0.65f, trackpad.normalizedX, 0.001f)
        assertEquals(0.65f, trackpad.normalizedY, 0.001f)
    }

    @Test
    fun mouseActions_translateToExpectedRfbButtonMasks() {
        assertEquals(
            listOf(RfbConstants.BUTTON_LEFT, 0),
            controller.mapMouseAction(RemoteMouseAction.LEFT_CLICK).map { it.buttonMask }
        )
        assertEquals(
            listOf(RfbConstants.BUTTON_LEFT, 0, RfbConstants.BUTTON_LEFT, 0),
            controller.mapMouseAction(RemoteMouseAction.DOUBLE_CLICK).map { it.buttonMask }
        )
        assertEquals(
            listOf(RfbConstants.BUTTON_RIGHT, 0),
            controller.mapMouseAction(RemoteMouseAction.RIGHT_CLICK).map { it.buttonMask }
        )
        assertEquals(
            listOf(RfbConstants.BUTTON_SCROLL_UP, 0),
            controller.mapMouseAction(RemoteMouseAction.SCROLL_UP).map { it.buttonMask }
        )
        assertEquals(
            listOf(RfbConstants.BUTTON_SCROLL_DOWN, 0),
            controller.mapMouseAction(RemoteMouseAction.SCROLL_DOWN).map { it.buttonMask }
        )
    }

    @Test
    fun x11KeySymsAndXtScancodes_coverAllRemoteKeyCodesAndCharacters() {
        // Every RemoteKeyCode must map to non-zero X11 KeySym and XT Scancode
        for (key in RemoteKeyCode.entries) {
            assertTrue("X11 KeySym missing for $key", controller.keyCodeToX11KeySym(key) != 0)
            assertTrue("XT Scancode missing for $key", controller.keyCodeToXtScancode(key) != 0)
        }

        // Spot-check critical modifier ribbon and navigation keys
        assertEquals(0xFF1B, controller.keyCodeToX11KeySym(RemoteKeyCode.ESC))
        assertEquals(0xFF09, controller.keyCodeToX11KeySym(RemoteKeyCode.TAB))
        assertEquals(0xFFE3, controller.keyCodeToX11KeySym(RemoteKeyCode.CTRL))
        assertEquals(0xFFE1, controller.keyCodeToX11KeySym(RemoteKeyCode.SHIFT))
        assertEquals(0xFFE9, controller.keyCodeToX11KeySym(RemoteKeyCode.ALT))
        assertEquals(0xFFEB, controller.keyCodeToX11KeySym(RemoteKeyCode.WIN))
        assertEquals(0xFFFF, controller.keyCodeToX11KeySym(RemoteKeyCode.DELETE))
        assertEquals(0xFF52, controller.keyCodeToX11KeySym(RemoteKeyCode.ARROW_UP))

        assertEquals(0x01, controller.keyCodeToXtScancode(RemoteKeyCode.ESC))
        assertEquals(0x0F, controller.keyCodeToXtScancode(RemoteKeyCode.TAB))
        assertEquals(0x1D, controller.keyCodeToXtScancode(RemoteKeyCode.CTRL))
        assertEquals(0x2A, controller.keyCodeToXtScancode(RemoteKeyCode.SHIFT))
        assertEquals(0x38, controller.keyCodeToXtScancode(RemoteKeyCode.ALT))
        assertEquals(0xE05B, controller.keyCodeToXtScancode(RemoteKeyCode.WIN))
        assertEquals(0xE053, controller.keyCodeToXtScancode(RemoteKeyCode.DELETE))
        assertEquals(0xE048, controller.keyCodeToXtScancode(RemoteKeyCode.ARROW_UP))

        // IME character mapping: ASCII, Latin-1, and Unicode BMP
        assertEquals('A'.code, controller.charToX11KeySym('A'))
        assertEquals(0x00F1, controller.charToX11KeySym('ñ'))
        assertEquals(0x010020AC, controller.charToX11KeySym('€'))
        assertEquals(0xFF0D, controller.charToX11KeySym('\n'))

        // XT character mapping with Shift detection
        val upperA = controller.charToXtScancode('A')
        assertNotNull(upperA)
        assertEquals(0x1E, upperA!!.scancode)
        assertTrue(upperA.requiresShift)

        val xtText = controller.mapTextToXtEvents("Ab")
        assertEquals(
            listOf(
                0x2A to true,  // Shift down
                0x1E to true,  // 'a' down
                0x1E to false, // 'a' up
                0x2A to false, // Shift up
                0x30 to true,  // 'b' down
                0x30 to false  // 'b' up
            ),
            xtText
        )
    }

    @Test
    fun atomicCombosAndKeyTapWithModifiers_preserveExactPressReleaseOrder() {
        val cad = controller.mapKeyCombo(RemoteKeyCombo.CTRL_ALT_DEL)
        assertEquals(
            listOf(
                RemoteKeyCode.CTRL to true,
                RemoteKeyCode.ALT to true,
                RemoteKeyCode.DELETE to true,
                RemoteKeyCode.DELETE to false,
                RemoteKeyCode.ALT to false,
                RemoteKeyCode.CTRL to false
            ),
            cad.map { it.keyCode to it.pressed }
        )
        assertEquals(0xFFE3, cad[0].x11KeySym)
        assertEquals(0x1D, cad[0].xtScancode)
        assertEquals(0xFFFF, cad[2].x11KeySym)
        assertEquals(0xE053, cad[2].xtScancode)

        val altTab = controller.mapKeyCombo(RemoteKeyCombo.ALT_TAB)
        assertEquals(
            listOf(
                RemoteKeyCode.ALT to true,
                RemoteKeyCode.TAB to true,
                RemoteKeyCode.TAB to false,
                RemoteKeyCode.ALT to false
            ),
            altTab.map { it.keyCode to it.pressed }
        )

        val ctrlShiftEsc = controller.mapKeyTap(
            RemoteKeyCode.ESC,
            linkedSetOf(RemoteKeyCode.CTRL, RemoteKeyCode.SHIFT)
        )
        assertEquals(
            listOf(
                RemoteKeyCode.CTRL to true,
                RemoteKeyCode.SHIFT to true,
                RemoteKeyCode.ESC to true,
                RemoteKeyCode.ESC to false,
                RemoteKeyCode.SHIFT to false,
                RemoteKeyCode.CTRL to false
            ),
            ctrlShiftEsc.map { it.keyCode to it.pressed }
        )
    }
}
