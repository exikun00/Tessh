package com.exikun00.tessh.core.network.pty

import com.exikun00.tessh.domain.model.TerminalLine
import com.exikun00.tessh.domain.model.TerminalScreenBuffer
import com.exikun00.tessh.domain.model.TerminalSpan

data class CellStyle(
    val foregroundArgb: Long? = null,
    val backgroundArgb: Long? = null,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false
) {
    companion object {
        val DEFAULT = CellStyle()
    }
}

data class TerminalCell(
    var char: Char = ' ',
    var style: CellStyle = CellStyle.DEFAULT
) {
    fun clear(style: CellStyle = CellStyle.DEFAULT) {
        this.char = ' '
        this.style = style
    }

    fun copyFrom(other: TerminalCell) {
        this.char = other.char
        this.style = other.style
    }
}

private data class SavedCursorState(
    val row: Int = 0,
    val col: Int = 0,
    val style: CellStyle = CellStyle.DEFAULT,
    val wrapPending: Boolean = false
)

/**
 * Character cell grid with scrollback ring buffer, scroll margins, and primary/alternate screens.
 */
class TerminalBuffer(
    initialCols: Int = 80,
    initialRows: Int = 24,
    maxScrollbackLines: Int = 2000
) {
    var cols: Int = initialCols.coerceAtLeast(2)
        private set
    var rows: Int = initialRows.coerceAtLeast(2)
        private set
    var maxScrollbackLines: Int = maxScrollbackLines.coerceAtLeast(0)
        private set

    private var primaryGrid: Array<Array<TerminalCell>> = allocateGrid(rows, cols)
    private var alternateGrid: Array<Array<TerminalCell>> = allocateGrid(rows, cols)
    private val scrollback: ArrayDeque<TerminalLine> = ArrayDeque()

    var isAlternateScreen: Boolean = false
        private set

    var cursorRow: Int = 0
        private set
    var cursorCol: Int = 0
        private set
    var wrapPending: Boolean = false
        private set
    var cursorVisible: Boolean = true
    var autoWrapMode: Boolean = true
    var applicationCursorKeys: Boolean = false
    var bracketedPasteMode: Boolean = false
    var synchronizedOutput: Boolean = false
    var currentStyle: CellStyle = CellStyle.DEFAULT

    var scrollTop: Int = 0
        private set
    var scrollBottom: Int = rows - 1
        private set

    private var primarySavedCursor = SavedCursorState()
    private var alternateSavedCursor = SavedCursorState()
    private var savedBeforeAlternate = SavedCursorState()

    private val activeGrid: Array<Array<TerminalCell>>
        get() = if (isAlternateScreen) alternateGrid else primaryGrid

    fun setMaxScrollbackLines(limit: Int) {
        maxScrollbackLines = limit.coerceAtLeast(0)
        trimScrollback()
    }

    fun reset() {
        isAlternateScreen = false
        primaryGrid = allocateGrid(rows, cols)
        alternateGrid = allocateGrid(rows, cols)
        scrollback.clear()
        cursorRow = 0
        cursorCol = 0
        wrapPending = false
        cursorVisible = true
        autoWrapMode = true
        applicationCursorKeys = false
        bracketedPasteMode = false
        synchronizedOutput = false
        currentStyle = CellStyle.DEFAULT
        scrollTop = 0
        scrollBottom = rows - 1
        primarySavedCursor = SavedCursorState()
        alternateSavedCursor = SavedCursorState()
        savedBeforeAlternate = SavedCursorState()
    }

    fun resize(newCols: Int, newRows: Int) {
        val targetCols = newCols.coerceAtLeast(2)
        val targetRows = newRows.coerceAtLeast(2)
        if (targetCols == cols && targetRows == rows) return

        val anchorPrimaryCursorRow = if (isAlternateScreen) savedBeforeAlternate.row else cursorRow
        val (resizedPrimary, primaryRowDelta) = resizePrimaryGrid(
            oldGrid = primaryGrid,
            newRows = targetRows,
            newCols = targetCols,
            anchorCursorRow = anchorPrimaryCursorRow
        )
        primaryGrid = resizedPrimary
        alternateGrid = resizeAlternateGrid(alternateGrid, targetRows, targetCols)

        cols = targetCols
        rows = targetRows
        scrollTop = 0
        scrollBottom = rows - 1

        primarySavedCursor = primarySavedCursor.copy(
            row = (primarySavedCursor.row + primaryRowDelta).coerceIn(0, rows - 1),
            col = primarySavedCursor.col.coerceIn(0, cols - 1)
        )
        if (isAlternateScreen) {
            savedBeforeAlternate = savedBeforeAlternate.copy(
                row = (savedBeforeAlternate.row + primaryRowDelta).coerceIn(0, rows - 1),
                col = savedBeforeAlternate.col.coerceIn(0, cols - 1)
            )
            cursorRow = cursorRow.coerceIn(0, rows - 1)
        } else {
            cursorRow = (cursorRow + primaryRowDelta).coerceIn(0, rows - 1)
        }
        cursorCol = cursorCol.coerceIn(0, cols - 1)
        wrapPending = false
    }

    fun enterAlternateScreen(saveCursorAndClear: Boolean) {
        if (saveCursorAndClear) {
            savedBeforeAlternate = SavedCursorState(cursorRow, cursorCol, currentStyle, wrapPending)
        }
        if (!isAlternateScreen) {
            isAlternateScreen = true
            alternateGrid = allocateGrid(rows, cols)
            scrollTop = 0
            scrollBottom = rows - 1
            if (saveCursorAndClear) {
                cursorRow = 0
                cursorCol = 0
                wrapPending = false
            }
        }
    }

    fun exitAlternateScreen(restoreCursor: Boolean) {
        if (isAlternateScreen) {
            isAlternateScreen = false
            scrollTop = 0
            scrollBottom = rows - 1
            if (restoreCursor) {
                cursorRow = savedBeforeAlternate.row.coerceIn(0, rows - 1)
                cursorCol = savedBeforeAlternate.col.coerceIn(0, cols - 1)
                currentStyle = savedBeforeAlternate.style
                wrapPending = savedBeforeAlternate.wrapPending
            } else {
                cursorRow = cursorRow.coerceIn(0, rows - 1)
                cursorCol = cursorCol.coerceIn(0, cols - 1)
                wrapPending = false
            }
        }
    }

    fun saveCursor() {
        val state = SavedCursorState(cursorRow, cursorCol, currentStyle, wrapPending)
        if (isAlternateScreen) {
            alternateSavedCursor = state
        } else {
            primarySavedCursor = state
        }
    }

    fun restoreCursor() {
        val state = if (isAlternateScreen) alternateSavedCursor else primarySavedCursor
        cursorRow = state.row.coerceIn(0, rows - 1)
        cursorCol = state.col.coerceIn(0, cols - 1)
        currentStyle = state.style
        wrapPending = state.wrapPending
    }

    fun setScrollRegion(topOneBased: Int, bottomOneBased: Int) {
        val top = (topOneBased - 1).coerceIn(0, rows - 1)
        val bottom = (bottomOneBased - 1).coerceIn(0, rows - 1)
        if (top < bottom) {
            scrollTop = top
            scrollBottom = bottom
        } else {
            scrollTop = 0
            scrollBottom = rows - 1
        }
        cursorRow = 0
        cursorCol = 0
        wrapPending = false
    }

    fun putChar(ch: Char) {
        if (wrapPending) {
            if (autoWrapMode) {
                cursorCol = 0
                lineFeed()
            }
            wrapPending = false
        }

        val cell = activeGrid[cursorRow][cursorCol]
        cell.char = ch
        cell.style = currentStyle

        if (cursorCol < cols - 1) {
            cursorCol++
        } else if (autoWrapMode) {
            wrapPending = true
        }
    }

    fun carriageReturn() {
        cursorCol = 0
        wrapPending = false
    }

    fun lineFeed() {
        wrapPending = false
        if (cursorRow == scrollBottom) {
            scrollUp(1)
        } else if (cursorRow < rows - 1) {
            cursorRow++
        }
    }

    fun reverseIndex() {
        wrapPending = false
        if (cursorRow == scrollTop) {
            scrollDown(1)
        } else if (cursorRow > 0) {
            cursorRow--
        }
    }

    fun backspace() {
        wrapPending = false
        if (cursorCol > 0) {
            cursorCol--
        }
    }

    fun horizontalTab() {
        wrapPending = false
        val nextStop = ((cursorCol / 8) + 1) * 8
        cursorCol = nextStop.coerceAtMost(cols - 1)
    }

    fun setCursorPosition(rowZeroBased: Int, colZeroBased: Int) {
        cursorRow = rowZeroBased.coerceIn(0, rows - 1)
        cursorCol = colZeroBased.coerceIn(0, cols - 1)
        wrapPending = false
    }

    fun moveCursorUp(n: Int) {
        wrapPending = false
        val minRow = if (cursorRow >= scrollTop) scrollTop else 0
        cursorRow = (cursorRow - n.coerceAtLeast(1)).coerceAtLeast(minRow)
    }

    fun moveCursorDown(n: Int) {
        wrapPending = false
        val maxRow = if (cursorRow <= scrollBottom) scrollBottom else rows - 1
        cursorRow = (cursorRow + n.coerceAtLeast(1)).coerceAtMost(maxRow)
    }

    fun moveCursorForward(n: Int) {
        wrapPending = false
        cursorCol = (cursorCol + n.coerceAtLeast(1)).coerceAtMost(cols - 1)
    }

    fun moveCursorBackward(n: Int) {
        wrapPending = false
        cursorCol = (cursorCol - n.coerceAtLeast(1)).coerceAtLeast(0)
    }

    fun scrollUp(lines: Int) {
        val count = lines.coerceAtLeast(1)
        val regionHeight = scrollBottom - scrollTop + 1
        val shift = count.coerceAtMost(regionHeight)
        val grid = activeGrid
        val recordHistory = !isAlternateScreen && scrollTop == 0 && scrollBottom == rows - 1

        repeat(shift) {
            if (recordHistory) {
                pushScrollbackLine(rowToTerminalLine(grid[scrollTop]))
            }
            for (r in scrollTop until scrollBottom) {
                grid[r] = grid[r + 1]
            }
            grid[scrollBottom] = allocateRow(cols, blankStyle())
        }
    }

    fun scrollDown(lines: Int) {
        val count = lines.coerceAtLeast(1)
        val regionHeight = scrollBottom - scrollTop + 1
        val shift = count.coerceAtMost(regionHeight)
        val grid = activeGrid

        repeat(shift) {
            for (r in scrollBottom downTo scrollTop + 1) {
                grid[r] = grid[r - 1]
            }
            grid[scrollTop] = allocateRow(cols, blankStyle())
        }
    }

    fun eraseDisplay(mode: Int) {
        wrapPending = false
        val grid = activeGrid
        val fillStyle = blankStyle()
        when (mode) {
            0 -> {
                // Cursor to end of screen
                for (c in cursorCol until cols) {
                    grid[cursorRow][c].clear(fillStyle)
                }
                for (r in (cursorRow + 1) until rows) {
                    for (c in 0 until cols) {
                        grid[r][c].clear(fillStyle)
                    }
                }
            }
            1 -> {
                // Start of screen to cursor
                for (r in 0 until cursorRow) {
                    for (c in 0 until cols) {
                        grid[r][c].clear(fillStyle)
                    }
                }
                for (c in 0..cursorCol) {
                    grid[cursorRow][c].clear(fillStyle)
                }
            }
            2 -> {
                // Entire visible screen
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        grid[r][c].clear(fillStyle)
                    }
                }
            }
            3 -> {
                // Erase scrollback buffer only (standard xterm CSI 3 J; apps pair with CSI 2 J to also clear viewport)
                if (!isAlternateScreen) {
                    scrollback.clear()
                }
            }
        }
    }

    fun eraseLine(mode: Int) {
        wrapPending = false
        val row = activeGrid[cursorRow]
        val fillStyle = blankStyle()
        when (mode) {
            0 -> for (c in cursorCol until cols) row[c].clear(fillStyle)
            1 -> for (c in 0..cursorCol) row[c].clear(fillStyle)
            2 -> for (c in 0 until cols) row[c].clear(fillStyle)
        }
    }

    fun eraseChars(count: Int) {
        wrapPending = false
        val row = activeGrid[cursorRow]
        val fillStyle = blankStyle()
        val end = (cursorCol + count.coerceAtLeast(1)).coerceAtMost(cols)
        for (c in cursorCol until end) {
            row[c].clear(fillStyle)
        }
    }

    fun insertLines(count: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        wrapPending = false
        val grid = activeGrid
        val n = count.coerceAtLeast(1).coerceAtMost(scrollBottom - cursorRow + 1)
        repeat(n) {
            for (r in scrollBottom downTo cursorRow + 1) {
                grid[r] = grid[r - 1]
            }
            grid[cursorRow] = allocateRow(cols, blankStyle())
        }
    }

    fun deleteLines(count: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        wrapPending = false
        val grid = activeGrid
        val n = count.coerceAtLeast(1).coerceAtMost(scrollBottom - cursorRow + 1)
        repeat(n) {
            for (r in cursorRow until scrollBottom) {
                grid[r] = grid[r + 1]
            }
            grid[scrollBottom] = allocateRow(cols, blankStyle())
        }
    }

    fun insertBlankChars(count: Int) {
        wrapPending = false
        val row = activeGrid[cursorRow]
        val n = count.coerceAtLeast(1).coerceAtMost(cols - cursorCol)
        for (c in (cols - 1) downTo (cursorCol + n)) {
            row[c].copyFrom(row[c - n])
        }
        val fillStyle = blankStyle()
        for (c in cursorCol until (cursorCol + n)) {
            row[c].clear(fillStyle)
        }
    }

    fun deleteChars(count: Int) {
        wrapPending = false
        val row = activeGrid[cursorRow]
        val n = count.coerceAtLeast(1).coerceAtMost(cols - cursorCol)
        for (c in cursorCol until (cols - n)) {
            row[c].copyFrom(row[c + n])
        }
        val fillStyle = blankStyle()
        for (c in (cols - n) until cols) {
            row[c].clear(fillStyle)
        }
    }

    fun toSnapshot(): TerminalScreenBuffer {
        val grid = activeGrid
        val visibleLines = ArrayList<TerminalLine>(rows)
        for (r in 0 until rows) {
            visibleLines.add(rowToTerminalLine(grid[r]))
        }

        val allLines = if (isAlternateScreen) {
            visibleLines
        } else {
            val combined = ArrayList<TerminalLine>(scrollback.size + visibleLines.size)
            combined.addAll(scrollback)
            combined.addAll(visibleLines)
            combined
        }

        val historyCount = if (isAlternateScreen) 0 else scrollback.size
        return TerminalScreenBuffer(
            lines = allLines,
            cols = cols,
            rows = rows,
            cursorRow = cursorRow,
            cursorCol = cursorCol,
            cursorVisible = cursorVisible,
            isAlternateScreen = isAlternateScreen,
            applicationCursorKeys = applicationCursorKeys,
            bracketedPasteMode = bracketedPasteMode,
            scrollbackCount = historyCount
        )
    }

    private fun blankStyle(): CellStyle =
        if (currentStyle.backgroundArgb != null) {
            CellStyle(backgroundArgb = currentStyle.backgroundArgb)
        } else {
            CellStyle.DEFAULT
        }

    private fun pushScrollbackLine(line: TerminalLine) {
        if (maxScrollbackLines <= 0) return
        scrollback.addLast(line)
        trimScrollback()
    }

    private fun trimScrollback() {
        while (scrollback.size > maxScrollbackLines) {
            scrollback.removeFirst()
        }
    }

    private fun rowToTerminalLine(row: Array<TerminalCell>): TerminalLine {
        var lastSignificant = -1
        for (c in row.lastIndex downTo 0) {
            val cell = row[c]
            if (cell.char != ' ' ||
                cell.style.backgroundArgb != null ||
                cell.style.inverse ||
                cell.style.underline
            ) {
                lastSignificant = c
                break
            }
        }
        if (lastSignificant < 0) return TerminalLine()

        val spans = mutableListOf<TerminalSpan>()
        val sb = StringBuilder()
        var runStyle = row[0].style

        for (c in 0..lastSignificant) {
            val cell = row[c]
            if (cell.style == runStyle) {
                sb.append(cell.char)
            } else {
                if (sb.isNotEmpty()) {
                    spans.add(styleToSpan(sb.toString(), runStyle))
                    sb.setLength(0)
                }
                runStyle = cell.style
                sb.append(cell.char)
            }
        }
        if (sb.isNotEmpty()) {
            spans.add(styleToSpan(sb.toString(), runStyle))
        }
        return TerminalLine(spans)
    }

    private fun styleToSpan(text: String, style: CellStyle): TerminalSpan {
        val effectiveFg = when {
            style.dim && style.foregroundArgb != null -> AnsiColorPalette.dimColor(style.foregroundArgb)
            style.dim -> AnsiColorPalette.DEFAULT_DIM_FOREGROUND
            else -> style.foregroundArgb
        }
        return TerminalSpan(
            text = text,
            foregroundArgb = effectiveFg,
            backgroundArgb = style.backgroundArgb,
            bold = style.bold,
            italic = style.italic,
            underline = style.underline,
            inverse = style.inverse
        )
    }

    /**
     * Cursor-anchored resize for the primary screen buffer:
     * - When shrinking height: trims blank rows below [anchorCursorRow] first and only pushes
     *   rows above the cursor into scrollback if [anchorCursorRow] would fall off-screen,
     *   shifting the cursor row upward by the exact overflow count.
     * - When growing height: pulls previously scrolled lines back from the tail of scrollback
     *   into the top of the viewport, shifting the cursor row downward by the exact pull count.
     * This keeps the absolute line index (`scrollback.size + cursorRow`) invariant across
     * keyboard open/close and orientation changes so remote shells redraw prompts in-place.
     */
    private fun resizePrimaryGrid(
        oldGrid: Array<Array<TerminalCell>>,
        newRows: Int,
        newCols: Int,
        anchorCursorRow: Int
    ): Pair<Array<Array<TerminalCell>>, Int> {
        val oldRows = oldGrid.size
        val newGrid = allocateGrid(newRows, newCols)

        return when {
            oldRows > newRows -> {
                val clampedAnchor = anchorCursorRow.coerceIn(0, oldRows - 1)
                val overflow = (clampedAnchor - (newRows - 1)).coerceAtLeast(0)
                for (r in 0 until overflow) {
                    pushScrollbackLine(rowToTerminalLine(oldGrid[r]))
                }
                val copyRows = minOf(oldRows - overflow, newRows)
                for (r in 0 until copyRows) {
                    copyRowCells(oldGrid[r + overflow], newGrid[r], newCols)
                }
                newGrid to -overflow
            }

            oldRows < newRows -> {
                val growth = newRows - oldRows
                val pullCount = minOf(growth, scrollback.size)
                for (r in (pullCount - 1) downTo 0) {
                    val restored = scrollback.removeLast()
                    newGrid[r] = terminalLineToRow(restored, newCols)
                }
                val copyRows = minOf(oldRows, newRows - pullCount)
                for (r in 0 until copyRows) {
                    copyRowCells(oldGrid[r], newGrid[pullCount + r], newCols)
                }
                newGrid to pullCount
            }

            else -> {
                for (r in 0 until oldRows) {
                    copyRowCells(oldGrid[r], newGrid[r], newCols)
                }
                newGrid to 0
            }
        }
    }

    private fun resizeAlternateGrid(
        oldGrid: Array<Array<TerminalCell>>,
        newRows: Int,
        newCols: Int
    ): Array<Array<TerminalCell>> {
        val newGrid = allocateGrid(newRows, newCols)
        val copyRows = minOf(oldGrid.size, newRows)
        for (r in 0 until copyRows) {
            copyRowCells(oldGrid[r], newGrid[r], newCols)
        }
        return newGrid
    }

    private fun copyRowCells(
        srcRow: Array<TerminalCell>,
        dstRow: Array<TerminalCell>,
        newCols: Int
    ) {
        val copyCols = minOf(srcRow.size, newCols)
        for (c in 0 until copyCols) {
            dstRow[c].copyFrom(srcRow[c])
        }
    }

    private fun terminalLineToRow(line: TerminalLine, cols: Int): Array<TerminalCell> {
        val row = allocateRow(cols, CellStyle.DEFAULT)
        var col = 0
        for (span in line.spans) {
            val cellStyle = CellStyle(
                foregroundArgb = span.foregroundArgb,
                backgroundArgb = span.backgroundArgb,
                bold = span.bold,
                dim = false,
                italic = span.italic,
                underline = span.underline,
                inverse = span.inverse
            )
            for (ch in span.text) {
                if (col >= cols) return row
                row[col].char = ch
                row[col].style = cellStyle
                col++
            }
        }
        return row
    }

    private fun allocateGrid(rows: Int, cols: Int): Array<Array<TerminalCell>> =
        Array(rows) { allocateRow(cols, CellStyle.DEFAULT) }

    private fun allocateRow(cols: Int, style: CellStyle): Array<TerminalCell> =
        Array(cols) { TerminalCell(' ', style) }
}
