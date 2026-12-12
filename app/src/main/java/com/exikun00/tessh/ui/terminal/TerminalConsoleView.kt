package com.exikun00.tessh.ui.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyCharacterMap
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.TerminalKey
import com.exikun00.tessh.domain.model.TerminalLine
import com.exikun00.tessh.domain.model.TerminalScreenBuffer
import com.exikun00.tessh.domain.model.TerminalSpan
import com.exikun00.tessh.ui.components.RawImeInputView
import com.exikun00.tessh.ui.components.rememberRawImeController
import com.exikun00.tessh.ui.theme.BrandBg
import com.exikun00.tessh.ui.theme.BrandBorder
import com.exikun00.tessh.ui.theme.BrandCream
import com.exikun00.tessh.ui.theme.BrandCrimsonBg
import com.exikun00.tessh.ui.theme.BrandElevated
import com.exikun00.tessh.ui.theme.BrandPrimary
import com.exikun00.tessh.ui.theme.InterFontFamily
import com.exikun00.tessh.ui.theme.JetBrainsMonoFontFamily
import com.exikun00.tessh.ui.theme.TesshMonoStyles
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PASTE_LENGTH_THRESHOLD = 24
private const val CELL_METRICS_SAMPLE = "MMMMMMMMMMMMMMMMMMMM"
private val CONSOLE_HORIZONTAL_PADDING = 12.dp
private val CONSOLE_VERTICAL_PADDING = 10.dp
private val HANDLE_TOUCH_SIZE = 36.dp

/**
 * Direct-input ANSI terminal console view:
 * - Renders `TerminalScreenBuffer` lines with full ANSI styling and blinking cursor.
 * - Uses [RawImeInputView] (`BaseInputConnection` with `NO_SUGGESTIONS | VISIBLE_PASSWORD`)
 *   so soft keyboards never flicker prediction strips or reset `?123` layouts after a single key.
 * - Supports long-press text selection with draggable start/end handles and floating Copy/All/Paste bar.
 * - Supports two-finger pinch-to-zoom (`8sp..24sp`) with live HUD badge and clean PTY resize.
 * - Automatically calculates `(cols, rows)` via `onSizeChanged` + `TextMeasurer` and reports PTY resizes.
 */
@Composable
fun TerminalConsoleView(
    sessionId: String,
    screenBuffer: TerminalScreenBuffer,
    fontSizeSp: Int,
    inputEnabled: Boolean,
    onDirectTextInput: (String) -> Unit,
    onTerminalKeyPress: (TerminalKey) -> Unit,
    onPasteText: (String) -> Unit,
    onResizeTerminal: (cols: Int, rows: Int, widthPx: Int, heightPx: Int) -> Unit,
    modifier: Modifier = Modifier,
    hapticEnabled: Boolean = true,
    scrollToBottomTrigger: Long = 0L,
    onFontSizeChanged: (Int) -> Unit = {},
    onTextCopied: () -> Unit = {}
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val imeController = rememberRawImeController()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Live font size for smooth pinch-to-zoom without waiting on DataStore round-trips
    var liveFontSizeSp by remember { mutableIntStateOf(fontSizeSp) }
    var isPinching by remember { mutableStateOf(false) }
    var showZoomHud by remember { mutableStateOf(false) }
    var zoomHudNonce by remember { mutableLongStateOf(0L) }

    LaunchedEffect(fontSizeSp, isPinching) {
        if (!isPinching && liveFontSizeSp != fontSizeSp) {
            liveFontSizeSp = fontSizeSp
        }
    }

    LaunchedEffect(zoomHudNonce) {
        if (zoomHudNonce > 0L) {
            showZoomHud = true
            delay(950L)
            if (!isPinching) {
                showZoomHud = false
            }
        }
    }

    // Selection state (freezes a visual snapshot while active so streaming output never shifts selection)
    var activeSelection by remember(sessionId) { mutableStateOf<TerminalTextSelection?>(null) }
    var frozenSelectionBuffer by remember(sessionId) { mutableStateOf<TerminalScreenBuffer?>(null) }
    val isSelectionActive = activeSelection != null

    val clearSelection: () -> Unit = {
        activeSelection = null
        frozenSelectionBuffer = null
    }

    BackHandler(enabled = isSelectionActive) {
        clearSelection()
    }

    val effectiveBuffer = frozenSelectionBuffer ?: screenBuffer

    val consoleTextStyle = remember(liveFontSizeSp) { TesshMonoStyles.console(liveFontSizeSp) }
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val resolvedTypeface by remember(consoleTextStyle, fontFamilyResolver) {
        fontFamilyResolver.resolve(
            fontFamily = consoleTextStyle.fontFamily,
            fontWeight = consoleTextStyle.fontWeight ?: FontWeight.Normal,
            fontStyle = consoleTextStyle.fontStyle ?: FontStyle.Normal,
            fontSynthesis = consoleTextStyle.fontSynthesis ?: FontSynthesis.All
        )
    }
    val cellMetrics = remember(consoleTextStyle, density, resolvedTypeface) {
        computeTerminalCellMetrics(textMeasurer, consoleTextStyle)
    }
    val lineHeightDp = remember(cellMetrics.second, density) {
        with(density) { cellMetrics.second.toDp() }
    }
    val lineLayouts = remember(sessionId) { mutableStateMapOf<Int, TextLayoutResult>() }
    var containerTopLeftInRoot by remember { mutableStateOf(Offset.Zero) }
    val horizontalPaddingPx = with(density) { CONSOLE_HORIZONTAL_PADDING.toPx() }
    val handleTouchPx = with(density) { HANDLE_TOUCH_SIZE.toPx() }
    val autoScrollEdgePx = with(density) { 40.dp.toPx() }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var lastReportedCols by remember(sessionId) { mutableIntStateOf(-1) }
    var lastReportedRows by remember(sessionId) { mutableIntStateOf(-1) }

    // Report PTY dimensions whenever viewport size, font size, or active session changes (paused while pinching).
    LaunchedEffect(sessionId, viewportSize, cellMetrics, density, isPinching) {
        if (isPinching) return@LaunchedEffect
        val totalHorizontalPaddingPx = with(density) { (CONSOLE_HORIZONTAL_PADDING * 2).toPx() }
        val totalVerticalPaddingPx = with(density) { (CONSOLE_VERTICAL_PADDING * 2).toPx() }
        val grid = computeTerminalGridDimensions(
            viewportWidthPx = viewportSize.width,
            viewportHeightPx = viewportSize.height,
            horizontalPaddingTotalPx = totalHorizontalPaddingPx,
            verticalPaddingTotalPx = totalVerticalPaddingPx,
            charWidthPx = cellMetrics.first,
            lineHeightPx = cellMetrics.second
        ) ?: return@LaunchedEffect
        if (grid.cols != lastReportedCols || grid.rows != lastReportedRows) {
            if (lastReportedCols != -1 && lastReportedRows != -1) {
                delay(120L)
            }
            lastReportedCols = grid.cols
            lastReportedRows = grid.rows
            onResizeTerminal(grid.cols, grid.rows, grid.usableWidthPx, grid.usableHeightPx)
        }
    }

    // Blinking cursor timer
    var cursorBlinkOn by remember { mutableStateOf(true) }
    LaunchedEffect(sessionId, effectiveBuffer.cursorVisible, isSelectionActive) {
        cursorBlinkOn = true
        while (effectiveBuffer.cursorVisible && !isSelectionActive) {
            delay(540L)
            cursorBlinkOn = !cursorBlinkOn
        }
    }

    val absoluteCursorLineIndex = (effectiveBuffer.scrollbackCount + effectiveBuffer.cursorRow)
        .coerceAtLeast(0)

    val displayLineCount = remember(
        effectiveBuffer.lines,
        absoluteCursorLineIndex,
        effectiveBuffer.isAlternateScreen,
        effectiveBuffer.rows
    ) {
        if (effectiveBuffer.isAlternateScreen) {
            effectiveBuffer.rows.coerceAtLeast(1)
        } else {
            val lastNonBlank = effectiveBuffer.lines.indexOfLast { it.spans.isNotEmpty() }
            maxOf(lastNonBlank + 1, absoluteCursorLineIndex + 1, 1)
        }
    }

    // Explicit user-intent auto-follow flag
    var autoFollowBottom by remember(sessionId) { mutableStateOf(true) }
    var localInputTrigger by remember(sessionId) { mutableLongStateOf(0L) }

    val notifyUserInput: () -> Unit = {
        if (isSelectionActive) {
            clearSelection()
        }
        autoFollowBottom = true
        localInputTrigger++
    }

    val userScrollConnection = remember(listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (available.y > 0f && (listState.canScrollBackward || listState.canScrollForward)) {
                        autoFollowBottom = false
                    } else if (available.y < 0f && !listState.canScrollForward) {
                        autoFollowBottom = true
                    }
                }
                return Offset.Zero
            }
        }
    }

    // Resume auto-follow automatically if user scrolls back down to bottom (only outside selection mode)
    LaunchedEffect(listState, isSelectionActive) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (inProgress, canScrollForward) ->
                if (!isSelectionActive && !inProgress && !canScrollForward) {
                    autoFollowBottom = true
                }
            }
    }

    // Snap to bottom whenever user types, pastes, or taps extra keys / snippets
    LaunchedEffect(sessionId, scrollToBottomTrigger, localInputTrigger) {
        if (scrollToBottomTrigger > 0L || localInputTrigger > 0L) {
            autoFollowBottom = true
            if (displayLineCount > 0) {
                if (effectiveBuffer.isAlternateScreen) {
                    listState.scrollToItem(0)
                } else {
                    listState.scrollToItem(displayLineCount - 1)
                }
            }
        }
    }

    // Auto-follow bottom on new output, cursor updates, or viewport height changes
    LaunchedEffect(
        sessionId,
        effectiveBuffer,
        displayLineCount,
        absoluteCursorLineIndex,
        viewportSize.height,
        autoFollowBottom,
        isSelectionActive
    ) {
        if (!isSelectionActive && autoFollowBottom && displayLineCount > 0) {
            if (effectiveBuffer.isAlternateScreen) {
                listState.scrollToItem(0)
            } else {
                listState.scrollToItem(displayLineCount - 1)
            }
        }
    }

    val showJumpToBottom by remember {
        derivedStateOf {
            !isSelectionActive && !autoFollowBottom && listState.canScrollForward && displayLineCount > 4
        }
    }

    val copyActiveSelection: () -> Unit = {
        val sel = activeSelection
        if (sel != null) {
            val selectedText = extractSelectedText(effectiveBuffer.lines, sel)
            if (selectedText.isNotEmpty()) {
                writeClipboardText(context, selectedText)
                onTextCopied()
            }
            clearSelection()
        }
    }

    // Keep latest state accessible inside pointerInput coroutines
    val currentInputEnabled by rememberUpdatedState(inputEnabled)
    val currentScreenBuffer by rememberUpdatedState(screenBuffer)
    val currentEffectiveBuffer by rememberUpdatedState(effectiveBuffer)
    val currentDisplayLineCount by rememberUpdatedState(displayLineCount)
    val currentCellMetrics by rememberUpdatedState(cellMetrics)
    val currentLiveFontSize by rememberUpdatedState(liveFontSizeSp)
    val currentHapticEnabled by rememberUpdatedState(hapticEnabled)
    val currentSelection by rememberUpdatedState(activeSelection)
    val currentOnFontSizeChanged by rememberUpdatedState(onFontSizeChanged)
    val currentClearSelection by rememberUpdatedState(clearSelection)
    val currentCopySelection by rememberUpdatedState(copyActiveSelection)

    Box(
        modifier = modifier
            .background(BrandBg)
            .onGloballyPositioned { containerTopLeftInRoot = it.positionInRoot() }
            .onSizeChanged { viewportSize = it }
            // Two-finger pinch-to-zoom (Initial pass consumes only when 2+ fingers are pressed)
            .pointerInput(sessionId) {
                awaitEachGesture {
                    var pinching = false
                    var startFontSp = currentLiveFontSize.toFloat()
                    var cumulativeZoom = 1f
                    var lastAppliedSp = currentLiveFontSize

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            if (!pinching) {
                                pinching = true
                                isPinching = true
                                startFontSp = currentLiveFontSize.toFloat()
                                cumulativeZoom = 1f
                                lastAppliedSp = currentLiveFontSize
                                showZoomHud = true
                            }
                            val zoomStep = event.calculateZoom()
                            if (zoomStep.isFinite() && zoomStep > 0f) {
                                cumulativeZoom = (cumulativeZoom * zoomStep).coerceIn(0.35f, 3.0f)
                                val nextSp = (startFontSp * cumulativeZoom)
                                    .roundToInt()
                                    .coerceIn(
                                        AppSettings.MIN_TERMINAL_FONT_SIZE_SP,
                                        AppSettings.MAX_TERMINAL_FONT_SIZE_SP
                                    )
                                if (nextSp != lastAppliedSp) {
                                    lastAppliedSp = nextSp
                                    liveFontSizeSp = nextSp
                                    zoomHudNonce++
                                    if (currentHapticEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (pinching) {
                            // Consume trailing finger lift so LazyColumn/tap does not trigger right after pinch
                            event.changes.forEach { it.consume() }
                        }
                    }

                    if (pinching) {
                        isPinching = false
                        zoomHudNonce++
                        currentOnFontSizeChanged(lastAppliedSp)
                    }
                }
            }
    ) {
        // Native zero-chrome IME & hardware keyboard capture (no sentinel-space resets)
        RawImeInputView(
            controller = imeController,
            enabled = inputEnabled,
            onTextInput = { inserted ->
                if (!inputEnabled) return@RawImeInputView
                notifyUserInput()
                dispatchConsoleInput(
                    inserted = inserted,
                    onDirectTextInput = onDirectTextInput,
                    onTerminalKeyPress = onTerminalKeyPress,
                    onPasteText = onPasteText
                )
            },
            onBackspace = {
                if (!inputEnabled) return@RawImeInputView
                notifyUserInput()
                onTerminalKeyPress(TerminalKey.BACKSPACE)
            },
            onEnter = {
                if (!inputEnabled) return@RawImeInputView
                notifyUserInput()
                onTerminalKeyPress(TerminalKey.ENTER)
            },
            onHardwareKeyEvent = { androidEvent ->
                if (androidEvent.action != AndroidKeyEvent.ACTION_DOWN) {
                    return@RawImeInputView false
                }
                // Handle selection copy / dismiss via physical keyboard
                if (currentSelection != null) {
                    if (androidEvent.keyCode == AndroidKeyEvent.KEYCODE_ESCAPE) {
                        currentClearSelection()
                        return@RawImeInputView true
                    }
                    if (androidEvent.isCtrlPressed && androidEvent.keyCode == AndroidKeyEvent.KEYCODE_C) {
                        currentCopySelection()
                        return@RawImeInputView true
                    }
                }
                if (!inputEnabled) return@RawImeInputView false
                val handled = handleAndroidHardwareKeyEvent(
                    event = androidEvent,
                    onTerminalKeyPress = onTerminalKeyPress,
                    onDirectTextInput = onDirectTextInput,
                    onPasteText = onPasteText,
                    readClipboard = { readClipboardText(context) }
                )
                if (handled) {
                    notifyUserInput()
                }
                handled
            }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(userScrollConnection)
                .pointerInput(sessionId) {
                    detectTapGestures(
                        onTap = {
                            if (currentSelection != null) {
                                currentClearSelection()
                            } else if (currentInputEnabled) {
                                imeController.showKeyboard()
                            }
                        },
                        onLongPress = { pressOffset ->
                            val snapshot = currentScreenBuffer
                            val hit = hitTestTerminalCell(
                                offset = pressOffset,
                                listState = listState,
                                lines = snapshot.lines,
                                lineLayouts = lineLayouts,
                                displayLineCount = currentDisplayLineCount,
                                horizontalPaddingPx = horizontalPaddingPx,
                                charWidthPx = currentCellMetrics.first,
                                maxCols = snapshot.cols,
                                mode = HitTestMode.CHARACTER_CELL
                            ) ?: return@detectTapGestures

                            if (currentHapticEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            imeController.hideKeyboard(clearFocus = true)
                            autoFollowBottom = false
                            frozenSelectionBuffer = snapshot
                            val lineText = snapshot.lines.getOrNull(hit.lineIndex)?.plainText.orEmpty()
                            activeSelection = findWordSelection(
                                lineText = lineText,
                                lineIndex = hit.lineIndex,
                                col = hit.col
                            )
                        }
                    )
                },
            contentPadding = PaddingValues(
                horizontal = CONSOLE_HORIZONTAL_PADDING,
                vertical = CONSOLE_VERTICAL_PADDING
            )
        ) {
            items(
                count = displayLineCount,
                key = { lineIndex -> "${sessionId}_$lineIndex" }
            ) { lineIndex ->
                val line = effectiveBuffer.lines.getOrNull(lineIndex) ?: TerminalLine()
                val isCursorRow = !isSelectionActive &&
                    effectiveBuffer.cursorVisible &&
                    lineIndex == absoluteCursorLineIndex
                val lineSelectableLength = line.plainText.trimEnd().length.coerceAtLeast(1)
                val lineSelectionRange = remember(activeSelection, lineIndex, lineSelectableLength) {
                    selectionRangeForLine(
                        lineIndex = lineIndex,
                        lineLength = lineSelectableLength,
                        selection = activeSelection
                    )
                }
                val renderedLine = remember(
                    line,
                    isCursorRow,
                    effectiveBuffer.cursorCol,
                    cursorBlinkOn,
                    lineSelectionRange
                ) {
                    buildTerminalLineAnnotatedString(
                        line = line,
                        cursorCol = if (isCursorRow) effectiveBuffer.cursorCol else -1,
                        showCursor = isCursorRow && cursorBlinkOn,
                        selectionRange = lineSelectionRange
                    )
                }

                DisposableEffect(sessionId, lineIndex) {
                    onDispose { lineLayouts.remove(lineIndex) }
                }

                Text(
                    text = renderedLine,
                    style = consoleTextStyle,
                    color = BrandCream,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    onTextLayout = { layoutResult ->
                        lineLayouts[lineIndex] = layoutResult
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(lineHeightDp)
                )
            }
        }

        // Draggable selection handles (start & end) when selection mode is active
        val selection = activeSelection
        if (selection != null) {
            var fixedDragEndpoint by remember(sessionId) { mutableStateOf<TerminalCellPosition?>(null) }

            val startHandleOffset by remember(selection, effectiveBuffer, horizontalPaddingPx, cellMetrics) {
                derivedStateOf {
                    val startLineText = effectiveBuffer.lines.getOrNull(selection.start.lineIndex)?.plainText.orEmpty()
                    computeHandleAnchorOffset(
                        position = selection.start,
                        isEndHandle = false,
                        lineText = startLineText,
                        lineLayout = lineLayouts[selection.start.lineIndex],
                        listState = listState,
                        horizontalPaddingPx = horizontalPaddingPx,
                        charWidthPx = cellMetrics.first
                    )
                }
            }
            val endHandleOffset by remember(selection, effectiveBuffer, horizontalPaddingPx, cellMetrics) {
                derivedStateOf {
                    val endLineText = effectiveBuffer.lines.getOrNull(selection.end.lineIndex)?.plainText.orEmpty()
                    computeHandleAnchorOffset(
                        position = selection.end,
                        isEndHandle = true,
                        lineText = endLineText,
                        lineLayout = lineLayouts[selection.end.lineIndex],
                        listState = listState,
                        horizontalPaddingPx = horizontalPaddingPx,
                        charWidthPx = cellMetrics.first
                    )
                }
            }

            startHandleOffset?.let { anchorPx ->
                TerminalSelectionHandle(
                    anchorPx = anchorPx,
                    containerTopLeftInRoot = containerTopLeftInRoot,
                    isEndHandle = false,
                    touchSizePx = handleTouchPx,
                    onDragStart = { fixedDragEndpoint = currentSelection?.end },
                    onDragEnd = { fixedDragEndpoint = null },
                    onDragToViewportPoint = { tipPoint ->
                        val fixed = fixedDragEndpoint ?: currentSelection?.end ?: return@TerminalSelectionHandle
                        val hit = hitTestTerminalCell(
                            offset = Offset(
                                x = tipPoint.x,
                                y = tipPoint.y - currentCellMetrics.second * 0.5f
                            ),
                            listState = listState,
                            lines = currentEffectiveBuffer.lines,
                            lineLayouts = lineLayouts,
                            displayLineCount = currentDisplayLineCount,
                            horizontalPaddingPx = horizontalPaddingPx,
                            charWidthPx = currentCellMetrics.first,
                            maxCols = currentEffectiveBuffer.cols,
                            mode = HitTestMode.START_EDGE
                        ) ?: return@TerminalSelectionHandle
                        activeSelection = TerminalTextSelection(anchor = fixed, focus = hit)
                        maybeAutoScrollSelection(
                            y = tipPoint.y,
                            viewportHeight = viewportSize.height.toFloat(),
                            edgePx = autoScrollEdgePx,
                            listState = listState,
                            scope = scope
                        )
                    }
                )
            }

            endHandleOffset?.let { anchorPx ->
                TerminalSelectionHandle(
                    anchorPx = anchorPx,
                    containerTopLeftInRoot = containerTopLeftInRoot,
                    isEndHandle = true,
                    touchSizePx = handleTouchPx,
                    onDragStart = { fixedDragEndpoint = currentSelection?.start },
                    onDragEnd = { fixedDragEndpoint = null },
                    onDragToViewportPoint = { tipPoint ->
                        val fixed = fixedDragEndpoint ?: currentSelection?.start ?: return@TerminalSelectionHandle
                        val hit = hitTestTerminalCell(
                            offset = Offset(
                                x = tipPoint.x,
                                y = tipPoint.y - currentCellMetrics.second * 0.5f
                            ),
                            listState = listState,
                            lines = currentEffectiveBuffer.lines,
                            lineLayouts = lineLayouts,
                            displayLineCount = currentDisplayLineCount,
                            horizontalPaddingPx = horizontalPaddingPx,
                            charWidthPx = currentCellMetrics.first,
                            maxCols = currentEffectiveBuffer.cols,
                            mode = HitTestMode.END_EDGE
                        ) ?: return@TerminalSelectionHandle
                        activeSelection = TerminalTextSelection(anchor = fixed, focus = hit)
                        maybeAutoScrollSelection(
                            y = tipPoint.y,
                            viewportHeight = viewportSize.height.toFloat(),
                            edgePx = autoScrollEdgePx,
                            listState = listState,
                            scope = scope
                        )
                    }
                )
            }
        }

        // Floating selection action bar (Copiar / Todo / Pegar / Cerrar)
        AnimatedVisibility(
            visible = isSelectionActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp, start = 12.dp, end = 12.dp)
        ) {
            val clipboardHasText = remember(isSelectionActive) {
                readClipboardText(context).isNotEmpty()
            }
            TerminalSelectionActionBar(
                canPaste = inputEnabled && clipboardHasText,
                onCopy = copyActiveSelection,
                onSelectAll = {
                    val full = selectAllBufferText(effectiveBuffer.lines, displayLineCount)
                    if (full != null) {
                        activeSelection = full
                    }
                },
                onPaste = {
                    val clip = readClipboardText(context)
                    clearSelection()
                    if (clip.isNotEmpty() && inputEnabled) {
                        notifyUserInput()
                        onPasteText(clip)
                    }
                },
                onClose = clearSelection
            )
        }

        // Floating pinch-to-zoom font size indicator
        AnimatedVisibility(
            visible = showZoomHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = BrandElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, BrandPrimary.copy(alpha = 0.65f)),
                shadowElevation = 8.dp
            ) {
                Text(
                    text = "${liveFontSizeSp} sp",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = BrandCream,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }

        // Floating jump-to-bottom button when scrolled up in history
        AnimatedVisibility(
            visible = showJumpToBottom,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
        ) {
            Surface(
                onClick = {
                    autoFollowBottom = true
                    scope.launch {
                        if (displayLineCount > 0) {
                            listState.animateScrollToItem(displayLineCount - 1)
                        }
                    }
                },
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = BrandElevated.copy(alpha = 0.92f),
                contentColor = BrandCream,
                border = BorderStroke(1.dp, BrandBorder),
                shadowElevation = 6.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Ir al final de la consola",
                        tint = BrandCream,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalSelectionActionBar(
    canPaste: Boolean,
    onCopy: () -> Unit,
    onSelectAll: () -> Unit,
    onPaste: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = BrandElevated.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, BrandBorder),
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SelectionActionPill(
                icon = Icons.Rounded.ContentCopy,
                label = "Copiar",
                highlighted = true,
                onClick = onCopy
            )
            SelectionActionPill(
                icon = Icons.Rounded.SelectAll,
                label = "Todo",
                highlighted = false,
                onClick = onSelectAll
            )
            if (canPaste) {
                SelectionActionPill(
                    icon = Icons.Rounded.ContentPaste,
                    label = "Pegar",
                    highlighted = false,
                    onClick = onPaste
                )
            }
            Surface(
                onClick = onClose,
                shape = RoundedCornerShape(10.dp),
                color = Color.Transparent
            ) {
                Box(
                    modifier = Modifier.size(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar selección",
                        tint = BrandCream,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActionPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) BrandPrimary else BrandCrimsonBg.copy(alpha = 0.45f),
        border = if (highlighted) null else BorderStroke(1.dp, BrandBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = BrandCream,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                color = BrandCream,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

private enum class HitTestMode {
    CHARACTER_CELL,
    START_EDGE,
    END_EDGE
}

@Composable
private fun TerminalSelectionHandle(
    anchorPx: Offset,
    containerTopLeftInRoot: Offset,
    isEndHandle: Boolean,
    touchSizePx: Float,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onDragToViewportPoint: (Offset) -> Unit
) {
    val currentContainerTopLeft by rememberUpdatedState(containerTopLeftInRoot)
    val currentOnDragTo by rememberUpdatedState(onDragToViewportPoint)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    var handleTopLeftInRoot by remember { mutableStateOf(Offset.Zero) }

    val topLeftX = (anchorPx.x - touchSizePx / 2f).roundToInt()
    val topLeftY = anchorPx.y.roundToInt()

    Box(
        modifier = Modifier
            .offset { IntOffset(topLeftX, topLeftY) }
            .size(HANDLE_TOUCH_SIZE)
            .onGloballyPositioned { handleTopLeftInRoot = it.positionInRoot() }
            .pointerInput(isEndHandle) {
                var grabOffsetFromTip = Offset.Zero
                detectDragGestures(
                    onDragStart = { touchLocal ->
                        val tipLocal = Offset(touchSizePx / 2f, 0f)
                        grabOffsetFromTip = touchLocal - tipLocal
                        currentOnDragStart()
                    },
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() },
                    onDrag = { change, _ ->
                        change.consume()
                        val pointerInRoot = handleTopLeftInRoot + change.position
                        val tipInViewport = pointerInRoot - currentContainerTopLeft - grabOffsetFromTip
                        currentOnDragTo(tipInViewport)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = 8.dp.toPx()
            val tipX = size.width / 2f
            val tipY = 0f
            val centerY = radius + 4.dp.toPx()
            val centerX = if (isEndHandle) tipX + radius * 0.35f else tipX - radius * 0.35f

            val dropPath = Path().apply {
                moveTo(tipX, tipY)
                lineTo(centerX - radius * 0.8f, centerY - radius * 0.3f)
                lineTo(centerX + radius * 0.8f, centerY - radius * 0.3f)
                close()
            }
            drawPath(path = dropPath, color = BrandPrimary)
            drawCircle(
                color = BrandPrimary,
                radius = radius,
                center = Offset(centerX, centerY)
            )
            drawCircle(
                color = BrandCream,
                radius = radius * 0.32f,
                center = Offset(centerX, centerY)
            )
        }
    }
}

private fun computeHandleAnchorOffset(
    position: TerminalCellPosition,
    isEndHandle: Boolean,
    lineText: String,
    lineLayout: TextLayoutResult?,
    listState: LazyListState,
    horizontalPaddingPx: Float,
    charWidthPx: Float
): Offset? {
    val layoutInfo = listState.layoutInfo
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == position.lineIndex }
        ?: return null
    val itemTopPx = (item.offset + layoutInfo.beforeContentPadding).toFloat()
    val clampedCol = clampColumnForLine(position.col, lineText)

    if (lineLayout != null && lineLayout.layoutInput.text.isNotEmpty()) {
        val safeOffset = clampedCol.coerceIn(0, lineLayout.layoutInput.text.length - 1)
        val charBox = lineLayout.getBoundingBox(safeOffset)
        val x = horizontalPaddingPx + if (isEndHandle) charBox.right else charBox.left
        val y = itemTopPx + charBox.bottom
        return Offset(x, y)
    }

    val colIndex = if (isEndHandle) clampedCol + 1 else clampedCol
    val x = horizontalPaddingPx + colIndex * charWidthPx
    val y = itemTopPx + item.size
    return Offset(x, y)
}

private fun hitTestTerminalCell(
    offset: Offset,
    listState: LazyListState,
    lines: List<TerminalLine>,
    lineLayouts: Map<Int, TextLayoutResult>,
    displayLineCount: Int,
    horizontalPaddingPx: Float,
    charWidthPx: Float,
    maxCols: Int,
    mode: HitTestMode
): TerminalCellPosition? {
    val layoutInfo = listState.layoutInfo
    val visible = layoutInfo.visibleItemsInfo
    if (visible.isEmpty() || displayLineCount <= 0) return null

    val topPad = layoutInfo.beforeContentPadding
    val matchedItem = visible.firstOrNull { item ->
        val top = (item.offset + topPad).toFloat()
        val bottom = top + item.size
        offset.y in top..bottom
    } ?: if (offset.y < (visible.first().offset + topPad)) {
        visible.first()
    } else {
        visible.last()
    }

    val lineIndex = matchedItem.index.coerceIn(0, displayLineCount - 1)
    val lineText = lines.getOrNull(lineIndex)?.plainText.orEmpty()
    val layout = lineLayouts[lineIndex]

    val rawCol = if (layout != null && layout.layoutInput.text.isNotEmpty()) {
        val localX = (offset.x - horizontalPaddingPx).coerceAtLeast(0f)
        val localY = (offset.y - (matchedItem.offset + topPad))
            .coerceIn(0f, (layout.size.height - 1).coerceAtLeast(0).toFloat())
        val textLength = layout.layoutInput.text.length
        val boundary = layout.getOffsetForPosition(Offset(localX, localY))
        when (mode) {
            HitTestMode.END_EDGE -> (boundary - 1).coerceIn(0, textLength - 1)
            HitTestMode.START_EDGE -> boundary.coerceIn(0, textLength - 1)
            HitTestMode.CHARACTER_CELL -> {
                if (boundary > 0 && localX < layout.getBoundingBox(boundary - 1).right) {
                    (boundary - 1).coerceIn(0, textLength - 1)
                } else {
                    boundary.coerceIn(0, textLength - 1)
                }
            }
        }
    } else {
        val shiftedX = when (mode) {
            HitTestMode.END_EDGE -> offset.x - horizontalPaddingPx - charWidthPx * 0.5f
            HitTestMode.START_EDGE, HitTestMode.CHARACTER_CELL -> offset.x - horizontalPaddingPx
        }
        (shiftedX / charWidthPx).toInt().coerceIn(0, (maxCols - 1).coerceAtLeast(0))
    }

    val clampedCol = clampColumnForLine(rawCol, lineText)
    return TerminalCellPosition(lineIndex = lineIndex, col = clampedCol)
}

private fun maybeAutoScrollSelection(
    y: Float,
    viewportHeight: Float,
    edgePx: Float,
    listState: LazyListState,
    scope: kotlinx.coroutines.CoroutineScope
) {
    if (viewportHeight <= 0f) return
    val delta = when {
        y < edgePx -> -18f
        y > viewportHeight - edgePx -> 18f
        else -> 0f
    }
    if (delta != 0f) {
        scope.launch {
            listState.scrollBy(delta)
        }
    }
}

internal data class TerminalGridDimensions(
    val cols: Int,
    val rows: Int,
    val usableWidthPx: Int,
    val usableHeightPx: Int
)

private fun computeTerminalCellMetrics(
    textMeasurer: TextMeasurer,
    style: TextStyle
): Pair<Float, Float> {
    val sample = textMeasurer.measure(
        text = CELL_METRICS_SAMPLE,
        style = style,
        softWrap = false,
        maxLines = 1
    )
    val measuredWidth = if (sample.lineCount > 0) {
        sample.getLineRight(0)
    } else {
        sample.size.width.toFloat()
    }
    val charWidthPx = (measuredWidth / CELL_METRICS_SAMPLE.length).coerceAtLeast(1f)
    val lineHeightPx = sample.size.height.toFloat().coerceAtLeast(1f)
    return charWidthPx to lineHeightPx
}

internal fun computeTerminalGridDimensions(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    horizontalPaddingTotalPx: Float,
    verticalPaddingTotalPx: Float,
    charWidthPx: Float,
    lineHeightPx: Float
): TerminalGridDimensions? {
    if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return null
    val safeCharWidth = charWidthPx.coerceAtLeast(1f)
    val safeLineHeight = lineHeightPx.coerceAtLeast(1f)
    val usableWidth = (viewportWidthPx - horizontalPaddingTotalPx).coerceAtLeast(1f)
    val usableHeight = (viewportHeightPx - verticalPaddingTotalPx).coerceAtLeast(1f)
    val cols = (usableWidth / safeCharWidth).toInt().coerceIn(20, 300)
    val rows = (usableHeight / safeLineHeight).toInt().coerceIn(6, 120)
    return TerminalGridDimensions(
        cols = cols,
        rows = rows,
        usableWidthPx = usableWidth.toInt(),
        usableHeightPx = usableHeight.toInt()
    )
}

internal fun dispatchConsoleInput(
    inserted: String,
    onDirectTextInput: (String) -> Unit,
    onTerminalKeyPress: (TerminalKey) -> Unit,
    onPasteText: (String) -> Unit
) {
    if (inserted.isEmpty()) return
    when {
        inserted == "\n" || inserted == "\r" || inserted == "\r\n" -> {
            onTerminalKeyPress(TerminalKey.ENTER)
        }
        (inserted.length > 1 && (inserted.contains('\n') || inserted.contains('\r'))) ||
            inserted.length >= PASTE_LENGTH_THRESHOLD -> {
            onPasteText(inserted)
        }
        else -> {
            dispatchSingleLineInput(
                text = inserted,
                onDirectTextInput = onDirectTextInput,
                onTerminalKeyPress = onTerminalKeyPress
            )
        }
    }
}

private fun dispatchSingleLineInput(
    text: String,
    onDirectTextInput: (String) -> Unit,
    onTerminalKeyPress: (TerminalKey) -> Unit
) {
    val buffer = StringBuilder()
    for (ch in text) {
        if (ch == '\t') {
            if (buffer.isNotEmpty()) {
                onDirectTextInput(buffer.toString())
                buffer.setLength(0)
            }
            onTerminalKeyPress(TerminalKey.TAB)
        } else {
            buffer.append(ch)
        }
    }
    if (buffer.isNotEmpty()) {
        onDirectTextInput(buffer.toString())
    }
}

private fun readClipboardText(context: Context): String {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return ""
    val clip = clipboard.primaryClip ?: return ""
    if (clip.itemCount <= 0) return ""
    return clip.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
}

private fun writeClipboardText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("TESSH Terminal", text))
}

private fun handleAndroidHardwareKeyEvent(
    event: AndroidKeyEvent,
    onTerminalKeyPress: (TerminalKey) -> Unit,
    onDirectTextInput: (String) -> Unit,
    onPasteText: (String) -> Unit,
    readClipboard: () -> String
): Boolean {
    val mappedKey = when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalKey.ENTER
        AndroidKeyEvent.KEYCODE_DEL -> TerminalKey.BACKSPACE
        AndroidKeyEvent.KEYCODE_FORWARD_DEL -> TerminalKey.DELETE
        AndroidKeyEvent.KEYCODE_ESCAPE -> TerminalKey.ESC
        AndroidKeyEvent.KEYCODE_TAB -> TerminalKey.TAB
        AndroidKeyEvent.KEYCODE_DPAD_UP -> TerminalKey.ARROW_UP
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> TerminalKey.ARROW_DOWN
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> TerminalKey.ARROW_LEFT
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> TerminalKey.ARROW_RIGHT
        AndroidKeyEvent.KEYCODE_MOVE_HOME -> TerminalKey.HOME
        AndroidKeyEvent.KEYCODE_MOVE_END -> TerminalKey.END
        AndroidKeyEvent.KEYCODE_PAGE_UP -> TerminalKey.PAGE_UP
        AndroidKeyEvent.KEYCODE_PAGE_DOWN -> TerminalKey.PAGE_DOWN
        AndroidKeyEvent.KEYCODE_F1 -> TerminalKey.F1
        AndroidKeyEvent.KEYCODE_F2 -> TerminalKey.F2
        AndroidKeyEvent.KEYCODE_F3 -> TerminalKey.F3
        AndroidKeyEvent.KEYCODE_F4 -> TerminalKey.F4
        AndroidKeyEvent.KEYCODE_F5 -> TerminalKey.F5
        AndroidKeyEvent.KEYCODE_F6 -> TerminalKey.F6
        AndroidKeyEvent.KEYCODE_F7 -> TerminalKey.F7
        AndroidKeyEvent.KEYCODE_F8 -> TerminalKey.F8
        AndroidKeyEvent.KEYCODE_F9 -> TerminalKey.F9
        AndroidKeyEvent.KEYCODE_F10 -> TerminalKey.F10
        AndroidKeyEvent.KEYCODE_F11 -> TerminalKey.F11
        AndroidKeyEvent.KEYCODE_F12 -> TerminalKey.F12
        else -> null
    }
    if (mappedKey != null) {
        onTerminalKeyPress(mappedKey)
        return true
    }

    val isCtrl = event.isCtrlPressed
    val isAlt = event.isAltPressed
    val isShift = event.isShiftPressed

    if (isCtrl && isShift && event.keyCode == AndroidKeyEvent.KEYCODE_V) {
        val clipText = readClipboard()
        if (clipText.isNotEmpty()) {
            onPasteText(clipText)
        }
        return true
    }

    if (isCtrl && event.keyCode == AndroidKeyEvent.KEYCODE_C) {
        onTerminalKeyPress(TerminalKey.CTRL_C)
        return true
    }

    if (isCtrl || isAlt) {
        val baseUnicode = event.getUnicodeChar(0)
        val effectiveUnicode = if (baseUnicode > 0) baseUnicode else event.unicodeChar
        if (effectiveUnicode > 0 && (effectiveUnicode and KeyCharacterMap.COMBINING_ACCENT) == 0) {
            val ch = effectiveUnicode.toChar()
            if (isCtrl && ch.isLetter()) {
                val ctrlByte = (ch.lowercaseChar().code - 96).coerceIn(1, 26)
                onDirectTextInput(ctrlByte.toChar().toString())
                return true
            }
            if (isAlt && !isShift) {
                onDirectTextInput("\u001B$ch")
                return true
            }
        }
    }

    return false
}

/**
 * Converts a `TerminalLine` of ANSI spans into a styled Compose `AnnotatedString`,
 * optionally overlaying a blinking `BrandPrimary` block cursor at [cursorCol] and/or
 * a text selection highlight across [selectionRange].
 */
internal fun buildTerminalLineAnnotatedString(
    line: TerminalLine,
    cursorCol: Int,
    showCursor: Boolean,
    selectionRange: IntRange? = null
): AnnotatedString = buildAnnotatedString {
    val selectionBg = BrandPrimary.copy(alpha = 0.42f)
    var colIndex = 0
    for (span in line.spans) {
        val style = span.toComposeSpanStyle()
        val spanEnd = colIndex + span.text.length
        val hasCursor = cursorCol in colIndex until spanEnd
        val hasSelection = selectionRange != null &&
            selectionRange.first < spanEnd &&
            selectionRange.last >= colIndex

        if (!hasCursor && !hasSelection) {
            pushStyle(style)
            append(span.text)
            pop()
        } else {
            for (offset in span.text.indices) {
                val c = colIndex + offset
                val ch = span.text[offset]
                val isCursorCell = c == cursorCol && showCursor
                val isSelectedCell = selectionRange != null && c in selectionRange
                val cellStyle = when {
                    isCursorCell -> SpanStyle(
                        color = BrandBg,
                        background = BrandPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    isSelectedCell -> style.copy(
                        color = BrandCream,
                        background = selectionBg
                    )
                    else -> style
                }
                pushStyle(cellStyle)
                append(ch)
                pop()
            }
        }
        colIndex = spanEnd
    }

    if (cursorCol >= colIndex) {
        val paddingSpaces = (cursorCol - colIndex).coerceAtMost(240)
        if (paddingSpaces > 0) {
            append(" ".repeat(paddingSpaces))
        }
        if (showCursor) {
            pushStyle(
                SpanStyle(
                    color = BrandBg,
                    background = BrandPrimary
                )
            )
            append(" ")
            pop()
        } else {
            append(" ")
        }
    } else if (colIndex == 0) {
        if (selectionRange != null && 0 in selectionRange) {
            pushStyle(SpanStyle(color = BrandCream, background = selectionBg))
            append(" ")
            pop()
        } else {
            append(" ")
        }
    }
}

private fun TerminalSpan.toComposeSpanStyle(): SpanStyle {
    val baseFg = foregroundArgb?.let { Color(it.toInt()) } ?: BrandCream
    val baseBg = backgroundArgb?.let { Color(it.toInt()) } ?: Color.Unspecified

    val effectiveFg = if (inverse) {
        if (baseBg != Color.Unspecified) baseBg else BrandBg
    } else {
        baseFg
    }
    val effectiveBg = if (inverse) {
        baseFg
    } else {
        baseBg
    }

    return SpanStyle(
        color = effectiveFg,
        background = effectiveBg,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (underline) TextDecoration.Underline else TextDecoration.None
    )
}
