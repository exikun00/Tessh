package com.exikun00.tessh.ui.terminal

import com.exikun00.tessh.domain.model.TerminalLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalSelectionModelTest {

    @Test
    fun `findWordSelection selects whole token around touched column`() {
        val line = "root@proxmox:~# ping 192.168.1.50 -c 4"
        // Touch inside "192.168.1.50" (index 21..32)
        val sel = findWordSelection(lineText = line, lineIndex = 3, col = 25)
        assertEquals(TerminalCellPosition(3, 21), sel.start)
        assertEquals(TerminalCellPosition(3, 32), sel.end)
        assertEquals("192.168.1.50", extractSelectedText(listOf(
            TerminalLine.plain(""),
            TerminalLine.plain(""),
            TerminalLine.plain(""),
            TerminalLine.plain(line)
        ), sel))
    }

    @Test
    fun `findWordSelection on whitespace selects trimmed line content`() {
        val line = "  hello world   "
        val sel = findWordSelection(lineText = line, lineIndex = 0, col = 7)
        assertEquals(TerminalCellPosition(0, 2), sel.start)
        assertEquals(TerminalCellPosition(0, 12), sel.end)
        assertEquals("hello world", extractSelectedText(listOf(TerminalLine.plain(line)), sel))
    }

    @Test
    fun `extractSelectedText handles multi-line reversed selection and trims trailing spaces`() {
        val lines = listOf(
            TerminalLine.plain("alpha beta   "),
            TerminalLine.plain("gamma delta  "),
            TerminalLine.plain("epsilon zeta ")
        )
        // Reversed: anchor is after focus
        val sel = TerminalTextSelection(
            anchor = TerminalCellPosition(2, 6),
            focus = TerminalCellPosition(0, 6)
        )
        assertEquals("beta\ngamma delta\nepsilon", extractSelectedText(lines, sel))
    }

    @Test
    fun `selectionRangeForLine computes start, middle, end, and outside ranges`() {
        val sel = TerminalTextSelection(
            anchor = TerminalCellPosition(1, 4),
            focus = TerminalCellPosition(3, 2)
        )
        assertNull(selectionRangeForLine(0, 10, sel))
        assertEquals(4..9, selectionRangeForLine(1, 10, sel))
        assertEquals(0..9, selectionRangeForLine(2, 10, sel))
        assertEquals(0..2, selectionRangeForLine(3, 10, sel))
        assertNull(selectionRangeForLine(4, 10, sel))
    }

    @Test
    fun `selectAllBufferText spans first to last non-blank line`() {
        val lines = listOf(
            TerminalLine.plain("   "),
            TerminalLine.plain("first line"),
            TerminalLine.plain("second line  "),
            TerminalLine.plain("")
        )
        val sel = selectAllBufferText(lines, displayLineCount = 4)
        assertEquals(TerminalCellPosition(1, 0), sel?.start)
        assertEquals(TerminalCellPosition(2, 10), sel?.end)
        assertEquals("first line\nsecond line", extractSelectedText(lines, sel!!))
    }

    @Test
    fun `clampColumnForLine keeps end handle aligned with trimmed visible line end`() {
        assertEquals(0, clampColumnForLine(15, ""))
        assertEquals(0, clampColumnForLine(15, "    "))
        assertEquals(6, clampColumnForLine(40, "echo hi   "))
        assertEquals(0, clampColumnForLine(-5, "echo hi"))
        assertEquals(3, clampColumnForLine(3, "echo hi"))
    }

    @Test
    fun `highlighted range and extracted clipboard text match character-for-character on long and short lines`() {
        val lines = listOf(
            TerminalLine.plain("root@proxmox:~# systemctl status qemu-guest-agent.service   "),
            TerminalLine.plain("short   ")
        )
        val clampedEnd = clampColumnForLine(99, lines[0].plainText)
        val sel = TerminalTextSelection(
            anchor = TerminalCellPosition(0, 16),
            focus = TerminalCellPosition(0, clampedEnd)
        )
        val selectableLen = lines[0].plainText.trimEnd().length.coerceAtLeast(1)
        val highlightedRange = selectionRangeForLine(0, selectableLen, sel)!!
        val highlightedText = lines[0].plainText.substring(highlightedRange.first, highlightedRange.last + 1)
        val copiedText = extractSelectedText(lines, sel)

        assertEquals(highlightedText, copiedText)
        assertEquals("systemctl status qemu-guest-agent.service", copiedText)
    }
}
