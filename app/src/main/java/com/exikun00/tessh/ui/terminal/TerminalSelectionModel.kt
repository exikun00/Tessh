package com.exikun00.tessh.ui.terminal

import com.exikun00.tessh.domain.model.TerminalLine

data class TerminalCellPosition(
    val lineIndex: Int,
    val col: Int
) : Comparable<TerminalCellPosition> {
    override fun compareTo(other: TerminalCellPosition): Int {
        val lineCmp = lineIndex.compareTo(other.lineIndex)
        return if (lineCmp != 0) lineCmp else col.compareTo(other.col)
    }
}

/**
 * Inclusive cell-range selection across lines in the terminal buffer.
 * [start] is always <= [end] regardless of drag direction.
 */
data class TerminalTextSelection(
    val anchor: TerminalCellPosition,
    val focus: TerminalCellPosition
) {
    val start: TerminalCellPosition
        get() = if (anchor <= focus) anchor else focus

    val end: TerminalCellPosition
        get() = if (anchor <= focus) focus else anchor
}

/**
 * Selects the token/word under [col] on [lineIndex].
 * If [col] lands on whitespace or past the end of the line, selects the trimmed non-blank content
 * of the line (or a single cell at [col] if the line is completely blank).
 */
internal fun findWordSelection(
    lineText: String,
    lineIndex: Int,
    col: Int
): TerminalTextSelection {
    val trimmed = lineText.trimEnd()
    if (trimmed.isEmpty()) {
        val safeCol = col.coerceAtLeast(0)
        val pos = TerminalCellPosition(lineIndex, safeCol)
        return TerminalTextSelection(pos, pos)
    }

    val clampedCol = col.coerceIn(0, trimmed.lastIndex)
    if (trimmed[clampedCol].isWhitespace()) {
        val firstNonBlank = trimmed.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        return TerminalTextSelection(
            anchor = TerminalCellPosition(lineIndex, firstNonBlank),
            focus = TerminalCellPosition(lineIndex, trimmed.lastIndex)
        )
    }

    var startCol = clampedCol
    while (startCol > 0 && !trimmed[startCol - 1].isWhitespace()) {
        startCol--
    }
    var endCol = clampedCol
    while (endCol < trimmed.lastIndex && !trimmed[endCol + 1].isWhitespace()) {
        endCol++
    }
    return TerminalTextSelection(
        anchor = TerminalCellPosition(lineIndex, startCol),
        focus = TerminalCellPosition(lineIndex, endCol)
    )
}

/**
 * Selects all non-empty content across [lines] up to [displayLineCount].
 */
internal fun selectAllBufferText(
    lines: List<TerminalLine>,
    displayLineCount: Int
): TerminalTextSelection? {
    val limit = minOf(lines.size, displayLineCount)
    if (limit <= 0) return null
    val firstNonBlank = (0 until limit).firstOrNull { lines[it].plainText.isNotBlank() } ?: return null
    val lastNonBlank = (limit - 1 downTo firstNonBlank).firstOrNull { lines[it].plainText.isNotBlank() }
        ?: firstNonBlank
    val endLineTrimmed = lines[lastNonBlank].plainText.trimEnd()
    val endCol = (endLineTrimmed.length - 1).coerceAtLeast(0)
    return TerminalTextSelection(
        anchor = TerminalCellPosition(firstNonBlank, 0),
        focus = TerminalCellPosition(lastNonBlank, endCol)
    )
}

/**
 * Clamps [col] to the valid inclusive character index range for [lineText] (ignoring trailing spaces
 * that [extractSelectedText] trims). Returns `0` for blank lines.
 */
internal fun clampColumnForLine(col: Int, lineText: String): Int {
    val trimmedLength = lineText.trimEnd().length
    if (trimmedLength <= 0) return 0
    return col.coerceIn(0, trimmedLength - 1)
}

/**
 * Returns the inclusive column range selected on [lineIndex], or `null` if [lineIndex] is outside
 * [selection] or has no characters in range.
 */
internal fun selectionRangeForLine(
    lineIndex: Int,
    lineLength: Int,
    selection: TerminalTextSelection?
): IntRange? {
    if (selection == null || lineLength <= 0) return null
    val start = selection.start
    val end = selection.end
    if (lineIndex < start.lineIndex || lineIndex > end.lineIndex) return null

    val maxCol = lineLength - 1
    val rangeStart = if (lineIndex == start.lineIndex) start.col.coerceIn(0, maxCol) else 0
    val rangeEnd = if (lineIndex == end.lineIndex) end.col.coerceIn(0, maxCol) else maxCol
    return if (rangeStart <= rangeEnd) rangeStart..rangeEnd else null
}

/**
 * Extracts the exact plain text covered by [selection] from [lines], trimming trailing whitespace
 * on each line and joining multiple lines with `\n`.
 */
internal fun extractSelectedText(
    lines: List<TerminalLine>,
    selection: TerminalTextSelection
): String {
    if (lines.isEmpty()) return ""
    val start = selection.start
    val end = selection.end
    val fromLine = start.lineIndex.coerceIn(0, lines.lastIndex)
    val toLine = end.lineIndex.coerceIn(fromLine, lines.lastIndex)

    if (fromLine == toLine) {
        val text = lines[fromLine].plainText
        if (text.isEmpty()) return ""
        val s = start.col.coerceIn(0, text.lastIndex)
        val e = end.col.coerceIn(s, text.lastIndex)
        return text.substring(s, e + 1).trimEnd()
    }

    val sb = StringBuilder()
    for (i in fromLine..toLine) {
        val text = lines[i].plainText
        val segment = when (i) {
            fromLine -> {
                if (start.col >= text.length) ""
                else text.substring(start.col.coerceAtLeast(0)).trimEnd()
            }
            toLine -> {
                if (text.isEmpty()) ""
                else {
                    val e = end.col.coerceIn(0, text.lastIndex)
                    text.substring(0, e + 1).trimEnd()
                }
            }
            else -> text.trimEnd()
        }
        if (i > fromLine) sb.append('\n')
        sb.append(segment)
    }
    return sb.toString()
}
