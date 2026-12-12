package com.exikun00.tessh.ui.viewer

import android.graphics.Bitmap
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exikun00.tessh.domain.model.HostTelemetry
import com.exikun00.tessh.domain.model.RemoteInputMode
import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.RemoteMouseAction
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerScaleMode
import com.exikun00.tessh.domain.model.ViewerSessionState
import com.exikun00.tessh.domain.model.ViewerSessionStatus
import com.exikun00.tessh.domain.model.toUserMessage
import com.exikun00.tessh.ui.components.RawImeInputView
import com.exikun00.tessh.ui.components.TesshNeutralButton
import com.exikun00.tessh.ui.components.rememberRawImeController
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandMuted
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val CanvasGradientTop = Color(0xFF181617)
private val CanvasGradientBottom = Color(0xFF0B0A0A)
private val TelemetryBarHeight = 30.dp

private class FrameBitmapCache {
    var bitmap: Bitmap? = null
    var imageBitmap: ImageBitmap? = null
    var width: Int = 0
    var height: Int = 0
    var sequence: Long = -1L

    fun resolve(frame: ViewerFrameBuffer?): ImageBitmap? {
        if (frame == null || frame.width <= 0 || frame.height <= 0) return null
        val requiredPixels = frame.width * frame.height
        if (frame.pixels.size < requiredPixels) return null

        val resized = bitmap == null || width != frame.width || height != frame.height
        if (resized) {
            bitmap?.recycle()
            val fresh = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
            bitmap = fresh
            imageBitmap = fresh.asImageBitmap()
            width = frame.width
            height = frame.height
            sequence = -1L
        }

        if (sequence != frame.sequence) {
            val useDirtyRect = !resized &&
                sequence >= 0L &&
                frame.sequence == sequence + 1L &&
                frame.hasValidDirtyRect
            if (useDirtyRect) {
                val dirtyW = frame.dirtyRight - frame.dirtyLeft
                val dirtyH = frame.dirtyBottom - frame.dirtyTop
                bitmap?.setPixels(
                    frame.pixels,
                    frame.dirtyTop * frame.width + frame.dirtyLeft,
                    frame.width,
                    frame.dirtyLeft,
                    frame.dirtyTop,
                    dirtyW,
                    dirtyH
                )
            } else {
                bitmap?.setPixels(
                    frame.pixels,
                    0,
                    frame.width,
                    0,
                    0,
                    frame.width,
                    frame.height
                )
            }
            sequence = frame.sequence
        }
        return imageBitmap
    }

    fun release() {
        bitmap?.recycle()
        bitmap = null
        imageBitmap = null
        width = 0
        height = 0
        sequence = -1L
    }
}

/**
 * Graphical desktop surface for Remote Viewer:
 * - Minimal centered top telemetry bar (`CPU X% | RAM X / Y GB` or `CPU -- | RAM --`) in `JetBrains Mono` ONLY.
 * - Cached `Bitmap`/`ImageBitmap` framebuffer rendering in `FIT` (aspect-preserved) or `NATIVE_1_TO_1` (pannable).
 * - Native hardware mouse wheel scroll (`PointerEventType.Scroll`), mouse hover, right-click, and two-finger touch scroll.
 * - Always-ready physical keyboard capture via a non-IME focusable container so connected keyboards work
 *   immediately without toggling the soft keyboard button; the keyboard button strictly toggles the system IME.
 * - Native [RawImeInputView] for soft keyboard capture without prediction flickering or `?123` layout resets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewerCanvas(
    session: ViewerSessionState,
    frameBufferFlow: StateFlow<ViewerFrameBuffer?>,
    isKeyboardVisible: Boolean,
    externalClickPulse: Long,
    onMoveCursorRelative: (dxNormalized: Float, dyNormalized: Float) -> Unit,
    onMoveCursorAbsolute: (xNormalized: Float, yNormalized: Float) -> Unit,
    onSendMouseAction: (RemoteMouseAction) -> Unit,
    onSendMouseActionAt: (RemoteMouseAction, Float, Float) -> Unit,
    onSendDirectText: (String) -> Unit,
    onSendRibbonKey: (RemoteKeyCode) -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
    onSendHardwareKeyTap: (RemoteKeyCode, Set<RemoteKeyCode>) -> Unit = { key, _ -> onSendRibbonKey(key) },
    onSendHardwareTextWithModifiers: (String, Set<RemoteKeyCode>) -> Unit = { text, _ -> onSendDirectText(text) },
    onDismissKeyboard: () -> Unit = {}
) {
    val frameBuffer by frameBufferFlow.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val hardwareFocusRequester = remember { FocusRequester() }
    val imeController = rememberRawImeController()
    val hardwareKeyMapper = remember(session.sessionId) { ViewerHardwareKeyMapper() }
    val mouseScrollAccumulator = remember(session.sessionId) { ViewerScrollAccumulator(stepThreshold = 1f) }
    val twoFingerScrollStepPx = with(density) { 28.dp.toPx() }

    // Sync soft keyboard visibility with ViewModel state, keeping hardware keyboard always focused when IME is closed
    LaunchedEffect(session.sessionId, isKeyboardVisible) {
        if (isKeyboardVisible) {
            imeController.showKeyboard()
        } else {
            imeController.hideKeyboard(clearFocus = true)
            runCatching { hardwareFocusRequester.requestFocus() }
        }
    }

    // Detect if the user dismisses the Android soft keyboard manually using the system keyboard-hide key
    val isImeVisible = WindowInsets.isImeVisible
    var imeObservedOpen by remember(isKeyboardVisible) { mutableStateOf(false) }
    LaunchedEffect(isKeyboardVisible, isImeVisible) {
        if (isKeyboardVisible) {
            if (isImeVisible) {
                imeObservedOpen = true
            } else if (imeObservedOpen) {
                imeObservedOpen = false
                onDismissKeyboard()
            }
        }
    }

    val bitmapCache = remember(session.sessionId) { FrameBitmapCache() }
    DisposableEffect(bitmapCache) {
        onDispose { bitmapCache.release() }
    }
    val renderedBitmap = remember(
        frameBuffer?.sequence,
        frameBuffer?.width,
        frameBuffer?.height,
        session.sessionId
    ) {
        bitmapCache.resolve(frameBuffer)
    }

    var surfaceSize by remember { mutableStateOf(IntSize.Zero) }
    var panOffsetX by remember(session.sessionId, session.scaleMode) { mutableFloatStateOf(0f) }
    var panOffsetY by remember(session.sessionId, session.scaleMode) { mutableFloatStateOf(0f) }

    // Click ripple animation state
    var rippleOrigin by remember { mutableStateOf<Offset?>(null) }
    var rippleTrigger by remember { mutableLongStateOf(0L) }
    val rippleProgress = remember { Animatable(1f) }

    val contentRect = remember(
        surfaceSize,
        frameBuffer?.width,
        frameBuffer?.height,
        session.scaleMode,
        panOffsetX,
        panOffsetY
    ) {
        computeFramebufferRect(
            canvasWidth = surfaceSize.width.toFloat(),
            canvasHeight = surfaceSize.height.toFloat(),
            frameWidth = frameBuffer?.width ?: session.framebufferWidth,
            frameHeight = frameBuffer?.height ?: session.framebufferHeight,
            scaleMode = session.scaleMode,
            panOffsetX = panOffsetX,
            panOffsetY = panOffsetY
        )
    }

    // Trigger click ripple from external bottom mouse bar presses
    LaunchedEffect(externalClickPulse) {
        if (externalClickPulse > 0L && contentRect.width > 0f && contentRect.height > 0f) {
            rippleOrigin = Offset(
                x = contentRect.left + session.cursorX.coerceIn(0f, 1f) * contentRect.width,
                y = contentRect.top + session.cursorY.coerceIn(0f, 1f) * contentRect.height
            )
            rippleTrigger = externalClickPulse
        }
    }

    LaunchedEffect(rippleTrigger) {
        if (rippleTrigger > 0L) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, animationSpec = tween(durationMillis = 320))
        }
    }

    // Keep latest callbacks & geometry accessible inside pointerInput blocks
    val currentInputMode by rememberUpdatedState(session.inputMode)
    val currentScaleMode by rememberUpdatedState(session.scaleMode)
    val currentRect by rememberUpdatedState(contentRect)
    val currentCursorX by rememberUpdatedState(session.cursorX)
    val currentCursorY by rememberUpdatedState(session.cursorY)
    val currentFrameW by rememberUpdatedState(frameBuffer?.width ?: session.framebufferWidth)
    val currentFrameH by rememberUpdatedState(frameBuffer?.height ?: session.framebufferHeight)
    val currentSurfaceSize by rememberUpdatedState(surfaceSize)
    val currentKeyboardVisible by rememberUpdatedState(isKeyboardVisible)
    val currentMoveRelative by rememberUpdatedState(onMoveCursorRelative)
    val currentMoveAbsolute by rememberUpdatedState(onMoveCursorAbsolute)
    val currentSendMouse by rememberUpdatedState(onSendMouseAction)
    val currentSendMouseAt by rememberUpdatedState(onSendMouseActionAt)
    val currentSendDirectText by rememberUpdatedState(onSendDirectText)
    val currentSendHardwareKeyTap by rememberUpdatedState(onSendHardwareKeyTap)
    val currentSendHardwareTextWithMods by rememberUpdatedState(onSendHardwareTextWithModifiers)

    val dispatchAndroidKeyEvent: (AndroidKeyEvent) -> Boolean = { androidEvent ->
        val action = when (androidEvent.action) {
            AndroidKeyEvent.ACTION_DOWN -> hardwareKeyMapper.onKeyDown(
                keyCode = androidEvent.keyCode,
                isCtrl = androidEvent.isCtrlPressed,
                isAlt = androidEvent.isAltPressed,
                isShift = androidEvent.isShiftPressed,
                isMeta = androidEvent.isMetaPressed,
                unicodeChar = androidEvent.unicodeChar,
                baseUnicodeChar = androidEvent.getUnicodeChar(0)
            )
            AndroidKeyEvent.ACTION_UP -> hardwareKeyMapper.onKeyUp(androidEvent.keyCode)
            else -> ViewerHardwareKeyAction.PassThrough
        }

        when (action) {
            is ViewerHardwareKeyAction.KeyTap -> {
                currentSendHardwareKeyTap(action.keyCode, action.modifiers)
                true
            }
            is ViewerHardwareKeyAction.TextWithModifiers -> {
                currentSendHardwareTextWithMods(action.text, action.modifiers)
                true
            }
            is ViewerHardwareKeyAction.DirectText -> {
                currentSendDirectText(action.text)
                true
            }
            ViewerHardwareKeyAction.ConsumeOnly -> true
            ViewerHardwareKeyAction.PassThrough -> false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(CanvasGradientTop, CanvasGradientBottom)
                )
            )
    ) {
        // Minimal top telemetry bar — JetBrains Mono ONLY, nothing else in this overlay
        ViewerTelemetryOverlayBar(telemetry = session.telemetry)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusRequester(hardwareFocusRequester)
                .focusable()
                .onPreviewKeyEvent { keyEvent ->
                    // When soft IME is visible, RawImeInputView receives key events directly to prevent double dispatch
                    if (currentKeyboardVisible) return@onPreviewKeyEvent false
                    dispatchAndroidKeyEvent(keyEvent.nativeKeyEvent)
                }
                .onSizeChanged { surfaceSize = it }
                // Native mouse wheel scroll, physical mouse hover, and physical mouse secondary (right) click
                .pointerInput(session.sessionId) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val primaryChange = event.changes.firstOrNull() ?: continue
                            val rect = currentRect

                            when (event.type) {
                                PointerEventType.Scroll -> {
                                    val actions = mouseScrollAccumulator.consume(primaryChange.scrollDelta.y)
                                    if (actions.isNotEmpty()) {
                                        val useAbsolutePoint = rect.width > 0f && rect.height > 0f &&
                                            (primaryChange.type == PointerType.Mouse ||
                                                currentInputMode == RemoteInputMode.DIRECT)
                                        if (useAbsolutePoint) {
                                            val nx = ((primaryChange.position.x - rect.left) / rect.width)
                                                .coerceIn(0f, 1f)
                                            val ny = ((primaryChange.position.y - rect.top) / rect.height)
                                                .coerceIn(0f, 1f)
                                            actions.forEach { scrollAction ->
                                                currentSendMouseAt(scrollAction, nx, ny)
                                            }
                                        } else {
                                            actions.forEach { scrollAction ->
                                                currentSendMouse(scrollAction)
                                            }
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                }

                                PointerEventType.Move -> {
                                    if (primaryChange.type == PointerType.Mouse &&
                                        !primaryChange.pressed &&
                                        rect.width > 0f &&
                                        rect.height > 0f
                                    ) {
                                        val nx = ((primaryChange.position.x - rect.left) / rect.width)
                                            .coerceIn(0f, 1f)
                                        val ny = ((primaryChange.position.y - rect.top) / rect.height)
                                            .coerceIn(0f, 1f)
                                        currentMoveAbsolute(nx, ny)
                                    }
                                }

                                PointerEventType.Press -> {
                                    if (primaryChange.type == PointerType.Mouse &&
                                        event.buttons.isSecondaryPressed &&
                                        rect.width > 0f &&
                                        rect.height > 0f
                                    ) {
                                        val nx = ((primaryChange.position.x - rect.left) / rect.width)
                                            .coerceIn(0f, 1f)
                                        val ny = ((primaryChange.position.y - rect.top) / rect.height)
                                            .coerceIn(0f, 1f)
                                        rippleOrigin = Offset(
                                            rect.left + nx * rect.width,
                                            rect.top + ny * rect.height
                                        )
                                        rippleTrigger = System.nanoTime()
                                        currentSendMouseAt(RemoteMouseAction.RIGHT_CLICK, nx, ny)
                                        event.changes.forEach { it.consume() }
                                    }
                                }

                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(session.sessionId) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            if (!currentKeyboardVisible) {
                                runCatching { hardwareFocusRequester.requestFocus() }
                            }
                            val rect = currentRect
                            if (rect.width <= 0f || rect.height <= 0f) return@detectTapGestures
                            if (currentInputMode == RemoteInputMode.DIRECT) {
                                val nx = ((tapOffset.x - rect.left) / rect.width).coerceIn(0f, 1f)
                                val ny = ((tapOffset.y - rect.top) / rect.height).coerceIn(0f, 1f)
                                rippleOrigin = Offset(
                                    rect.left + nx * rect.width,
                                    rect.top + ny * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouseAt(RemoteMouseAction.LEFT_CLICK, nx, ny)
                            } else {
                                rippleOrigin = Offset(
                                    rect.left + currentCursorX.coerceIn(0f, 1f) * rect.width,
                                    rect.top + currentCursorY.coerceIn(0f, 1f) * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouse(RemoteMouseAction.LEFT_CLICK)
                            }
                        },
                        onDoubleTap = { tapOffset ->
                            val rect = currentRect
                            if (rect.width <= 0f || rect.height <= 0f) return@detectTapGestures
                            if (currentInputMode == RemoteInputMode.DIRECT) {
                                val nx = ((tapOffset.x - rect.left) / rect.width).coerceIn(0f, 1f)
                                val ny = ((tapOffset.y - rect.top) / rect.height).coerceIn(0f, 1f)
                                rippleOrigin = Offset(
                                    rect.left + nx * rect.width,
                                    rect.top + ny * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouseAt(RemoteMouseAction.DOUBLE_CLICK, nx, ny)
                            } else {
                                rippleOrigin = Offset(
                                    rect.left + currentCursorX.coerceIn(0f, 1f) * rect.width,
                                    rect.top + currentCursorY.coerceIn(0f, 1f) * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouse(RemoteMouseAction.DOUBLE_CLICK)
                            }
                        },
                        onLongPress = { pressOffset ->
                            val rect = currentRect
                            if (rect.width <= 0f || rect.height <= 0f) return@detectTapGestures
                            if (currentInputMode == RemoteInputMode.DIRECT) {
                                val nx = ((pressOffset.x - rect.left) / rect.width).coerceIn(0f, 1f)
                                val ny = ((pressOffset.y - rect.top) / rect.height).coerceIn(0f, 1f)
                                rippleOrigin = Offset(
                                    rect.left + nx * rect.width,
                                    rect.top + ny * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouseAt(RemoteMouseAction.RIGHT_CLICK, nx, ny)
                            } else {
                                rippleOrigin = Offset(
                                    rect.left + currentCursorX.coerceIn(0f, 1f) * rect.width,
                                    rect.top + currentCursorY.coerceIn(0f, 1f) * rect.height
                                )
                                rippleTrigger = System.nanoTime()
                                currentSendMouse(RemoteMouseAction.RIGHT_CLICK)
                            }
                        }
                    )
                }
                .pointerInput(session.sessionId) {
                    val touchSlop = viewConfiguration.touchSlop
                    val twoFingerScrollAccumulator = ViewerScrollAccumulator(stepThreshold = 1f)
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        twoFingerScrollAccumulator.reset()
                        var dragStarted = false
                        var totalDx = 0f
                        var totalDy = 0f

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.isEmpty()) break

                            // Two-finger gesture: pan in NATIVE_1_TO_1 mode, or natural vertical scroll in FIT mode
                            if (activeChanges.size >= 2) {
                                val pan = event.calculatePan()
                                if (pan != Offset.Zero) {
                                    if (currentScaleMode == ViewerScaleMode.NATIVE_1_TO_1) {
                                        val maxPanX = ((currentFrameW - currentSurfaceSize.width) / 2f)
                                            .coerceAtLeast(0f)
                                        val maxPanY = ((currentFrameH - currentSurfaceSize.height) / 2f)
                                            .coerceAtLeast(0f)
                                        panOffsetX = (panOffsetX + pan.x).coerceIn(-maxPanX, maxPanX)
                                        panOffsetY = (panOffsetY + pan.y).coerceIn(-maxPanY, maxPanY)
                                    } else {
                                        val scrollActions = twoFingerScrollAccumulator.consume(
                                            -pan.y / twoFingerScrollStepPx
                                        )
                                        scrollActions.forEach { currentSendMouse(it) }
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                                dragStarted = true
                                continue
                            }

                            val change = event.changes.firstOrNull { it.id == firstDown.id }
                                ?: activeChanges.first()
                            if (change.isConsumed) continue
                            val delta = change.positionChange()
                            if (delta == Offset.Zero) continue

                            if (!dragStarted) {
                                totalDx += delta.x
                                totalDy += delta.y
                                if (hypot(totalDx, totalDy) > touchSlop) {
                                    dragStarted = true
                                } else {
                                    continue
                                }
                            }

                            val rect = currentRect
                            if (rect.width > 0f && rect.height > 0f) {
                                if (currentInputMode == RemoteInputMode.TRACKPAD &&
                                    change.type != PointerType.Mouse
                                ) {
                                    currentMoveRelative(
                                        delta.x / rect.width,
                                        delta.y / rect.height
                                    )
                                } else {
                                    val nx = ((change.position.x - rect.left) / rect.width)
                                        .coerceIn(0f, 1f)
                                    val ny = ((change.position.y - rect.top) / rect.height)
                                        .coerceIn(0f, 1f)
                                    currentMoveAbsolute(nx, ny)
                                }
                                change.consume()
                            }
                        }
                    }
                }
        ) {
            // Native zero-chrome IME capture mounted ONLY when the user explicitly toggles the soft keyboard
            if (isKeyboardVisible) {
                RawImeInputView(
                    controller = imeController,
                    enabled = true,
                    onTextInput = { inserted ->
                        dispatchViewerRawInput(
                            text = inserted,
                            onSendDirectText = onSendDirectText,
                            onSendRibbonKey = onSendRibbonKey
                        )
                    },
                    onBackspace = { onSendRibbonKey(RemoteKeyCode.BACKSPACE) },
                    onEnter = { onSendRibbonKey(RemoteKeyCode.ENTER) },
                    onHardwareKeyEvent = dispatchAndroidKeyEvent
                )
            }

            // Graphical framebuffer + virtual pointer + click ripple canvas
            val renderedSeq = frameBuffer?.sequence ?: 0L
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Read renderedSeq inside draw phase so in-place Bitmap.setPixels updates always redraw
                if (renderedSeq < 0L) return@Canvas
                val rect = contentRect

                if (renderedBitmap != null && rect.width > 0f && rect.height > 0f) {
                    drawImage(
                        image = renderedBitmap,
                        dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                        dstSize = IntSize(
                            rect.width.roundToInt().coerceAtLeast(1),
                            rect.height.roundToInt().coerceAtLeast(1)
                        )
                    )
                }

                // Draw animated click ripple
                val rippleCenter = rippleOrigin
                val p = rippleProgress.value
                if (rippleCenter != null && p < 1f) {
                    val radius = (8.dp.toPx() + 22.dp.toPx() * p)
                    val alpha = (1f - p).coerceIn(0f, 1f)
                    drawCircle(
                        color = BrandPrimary.copy(alpha = alpha * 0.85f),
                        radius = radius,
                        center = rippleCenter,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = BrandPrimary.copy(alpha = alpha * 0.22f),
                        radius = radius * 0.55f,
                        center = rippleCenter
                    )
                }

                // Draw crisp virtual pointer cursor
                if (rect.width > 0f && rect.height > 0f) {
                    val cx = rect.left + session.cursorX.coerceIn(0f, 1f) * rect.width
                    val cy = rect.top + session.cursorY.coerceIn(0f, 1f) * rect.height
                    val scale = 1.dp.toPx()
                    val cursorPath = Path().apply {
                        moveTo(cx, cy)
                        lineTo(cx, cy + 16f * scale)
                        lineTo(cx + 4.5f * scale, cy + 12f * scale)
                        lineTo(cx + 11.5f * scale, cy + 11.5f * scale)
                        close()
                    }
                    drawPath(
                        path = cursorPath,
                        color = BrandBg.copy(alpha = 0.85f),
                        style = Stroke(width = 2.4f * scale)
                    )
                    drawPath(
                        path = cursorPath,
                        color = BrandCream
                    )
                }
            }

            // Connection / disconnected overlay when framebuffer isn't available yet
            if (renderedBitmap == null) {
                ViewerStatusPlaceholder(
                    session = session,
                    onReconnect = onReconnect,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

@Composable
private fun ViewerTelemetryOverlayBar(
    telemetry: HostTelemetry,
    modifier: Modifier = Modifier
) {
    val text = remember(telemetry) { formatMinimalTelemetry(telemetry) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.65f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TelemetryBarHeight)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = BrandCream,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }
        HorizontalDivider(thickness = 1.dp, color = BrandBorder.copy(alpha = 0.6f))
    }
}

@Composable
private fun ViewerStatusPlaceholder(
    session: ViewerSessionState,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when (session.status) {
            ViewerSessionStatus.CONNECTING,
            ViewerSessionStatus.RECONNECTING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = BrandPrimary
                )
                Text(
                    text = if (session.status == ViewerSessionStatus.CONNECTING) {
                        "Conectando escritorio remoto..."
                    } else {
                        "Reconectando escritorio remoto..."
                    },
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = session.effectiveUri,
                    color = BrandMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
            }

            ViewerSessionStatus.CONNECTED -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = BrandPrimary
                )
                Text(
                    text = "Esperando primer fotograma...",
                    color = BrandMuted,
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }

            ViewerSessionStatus.DISCONNECTED,
            ViewerSessionStatus.ERROR -> {
                Text(
                    text = session.error?.toUserMessage() ?: "Conexión de escritorio remoto interrumpida",
                    color = BrandCream,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = session.effectiveUri,
                    color = BrandMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                )
                TesshNeutralButton(
                    text = "Reconectar",
                    onClick = onReconnect
                )
            }
        }
    }
}

private fun formatMinimalTelemetry(telemetry: HostTelemetry): String {
    if (!telemetry.hasMetrics) {
        return "CPU --  |  RAM --"
    }
    val cpuPart = telemetry.cpuPercent?.let { "CPU $it%" } ?: "CPU --"
    val ramPart = if (telemetry.ramUsedGb != null && telemetry.ramTotalGb != null) {
        "RAM ${formatGb(telemetry.ramUsedGb)} / ${formatGb(telemetry.ramTotalGb)} GB"
    } else {
        "RAM --"
    }
    return "$cpuPart  |  $ramPart"
}

private fun formatGb(value: Double): String {
    val rounded = (value * 10.0).roundToInt() / 10.0
    return if (abs(rounded - rounded.toInt()) < 0.05) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
}

private fun computeFramebufferRect(
    canvasWidth: Float,
    canvasHeight: Float,
    frameWidth: Int,
    frameHeight: Int,
    scaleMode: ViewerScaleMode,
    panOffsetX: Float,
    panOffsetY: Float
): Rect {
    if (canvasWidth <= 0f || canvasHeight <= 0f) return Rect.Zero
    if (frameWidth <= 0 || frameHeight <= 0) {
        return Rect(0f, 0f, canvasWidth, canvasHeight)
    }

    return when (scaleMode) {
        ViewerScaleMode.FIT -> {
            val scale = minOf(canvasWidth / frameWidth.toFloat(), canvasHeight / frameHeight.toFloat())
            val drawW = frameWidth * scale
            val drawH = frameHeight * scale
            val left = (canvasWidth - drawW) / 2f
            val top = (canvasHeight - drawH) / 2f
            Rect(left, top, left + drawW, top + drawH)
        }

        ViewerScaleMode.NATIVE_1_TO_1 -> {
            val drawW = frameWidth.toFloat()
            val drawH = frameHeight.toFloat()
            val left = (canvasWidth - drawW) / 2f + panOffsetX
            val top = (canvasHeight - drawH) / 2f + panOffsetY
            Rect(left, top, left + drawW, top + drawH)
        }
    }
}

private fun dispatchViewerRawInput(
    text: String,
    onSendDirectText: (String) -> Unit,
    onSendRibbonKey: (RemoteKeyCode) -> Unit
) {
    val buffer = StringBuilder()
    var i = 0
    while (i < text.length) {
        when (val ch = text[i]) {
            '\r' -> {
                if (buffer.isNotEmpty()) {
                    onSendDirectText(buffer.toString())
                    buffer.setLength(0)
                }
                onSendRibbonKey(RemoteKeyCode.ENTER)
                if (i + 1 < text.length && text[i + 1] == '\n') i++
            }
            '\n' -> {
                if (buffer.isNotEmpty()) {
                    onSendDirectText(buffer.toString())
                    buffer.setLength(0)
                }
                onSendRibbonKey(RemoteKeyCode.ENTER)
            }
            '\t' -> {
                if (buffer.isNotEmpty()) {
                    onSendDirectText(buffer.toString())
                    buffer.setLength(0)
                }
                onSendRibbonKey(RemoteKeyCode.TAB)
            }
            else -> buffer.append(ch)
        }
        i++
    }
    if (buffer.isNotEmpty()) {
        onSendDirectText(buffer.toString())
    }
}
