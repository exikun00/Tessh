package com.exikun00.tessh.core.network.pty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiTerminalEmulatorTest {

    @Test
    fun `writes plain text handles newline carriage return and auto wrap`() {
        val emu = AnsiTerminalEmulator(cols = 10, rows = 5, maxScrollbackLines = 50)
        emu.processText("Hello\r\nWorld")

        val snap = emu.snapshot()
        assertEquals("Hello", snap.lines[0].plainText)
        assertEquals("World", snap.lines[1].plainText)
        assertEquals(1, snap.cursorRow)
        assertEquals(5, snap.cursorCol)

        // Write past 10 columns to trigger line wrap
        emu.processText("\r\n0123456789ABC")
        val wrapped = emu.snapshot()
        assertEquals("0123456789", wrapped.lines[2].plainText)
        assertEquals("ABC", wrapped.lines[3].plainText)
        assertEquals(3, wrapped.cursorRow)
        assertEquals(3, wrapped.cursorCol)
    }

    @Test
    fun `parses SGR attributes 16 colors 256 colors and 24-bit RGB`() {
        val emu = AnsiTerminalEmulator(cols = 80, rows = 5)
        emu.processText(
            "\u001B[1;4;31mRED\u001B[0m " +
                "\u001B[38;5;196;48;5;21mX256\u001B[0m " +
                "\u001B[38;2;230;30;77;7mRGB\u001B[0m " +
                "\u001B[2mDIM\u001B[0m"
        )

        val line = emu.snapshot().lines[0]
        assertEquals("RED X256 RGB DIM", line.plainText)

        val redSpan = line.spans.first { it.text == "RED" }
        assertTrue(redSpan.bold)
        assertTrue(redSpan.underline)
        assertEquals(AnsiColorPalette.ansi16(1), redSpan.foregroundArgb)

        val x256Span = line.spans.first { it.text == "X256" }
        assertEquals(AnsiColorPalette.ansi256(196), x256Span.foregroundArgb)
        assertEquals(AnsiColorPalette.ansi256(21), x256Span.backgroundArgb)

        val rgbSpan = line.spans.first { it.text == "RGB" }
        assertEquals(0xFFE61E4DL, rgbSpan.foregroundArgb)
        assertTrue(rgbSpan.inverse)

        val dimSpan = line.spans.first { it.text == "DIM" }
        assertEquals(AnsiColorPalette.DEFAULT_DIM_FOREGROUND, dimSpan.foregroundArgb)
    }

    @Test
    fun `supports cursor positioning movement and erase sequences`() {
        val emu = AnsiTerminalEmulator(cols = 20, rows = 5)
        emu.processText("AAAAAAAAAA\r\nBBBBBBBBBB\r\nCCCCCCCCCC")

        // Move cursor to row 2, col 4 (1-based) and erase to end of line
        emu.processText("\u001B[2;4H\u001B[K")
        var snap = emu.snapshot()
        assertEquals("AAAAAAAAAA", snap.lines[0].plainText)
        assertEquals("BBB", snap.lines[1].plainText)
        assertEquals("CCCCCCCCCC", snap.lines[2].plainText)

        // Erase entire screen with CSI 2 J and home cursor
        emu.processText("\u001B[2J\u001B[HOK")
        snap = emu.snapshot()
        assertEquals("OK", snap.lines[0].plainText)
        assertEquals("", snap.lines[1].plainText)
        assertEquals("", snap.lines[2].plainText)
    }

    @Test
    fun `respects scrollback line limit when lines scroll off top`() {
        val emu = AnsiTerminalEmulator(cols = 20, rows = 3, maxScrollbackLines = 5)
        for (i in 1..12) {
            emu.processText("line-$i\r\n")
        }

        val snap = emu.snapshot()
        assertEquals(5, snap.scrollbackCount)
        assertEquals(5 + 3, snap.lines.size)
        // Visible rows should end with line-11, line-12, and empty cursor line
        assertEquals("line-11", snap.lines[snap.scrollbackCount].plainText)
        assertEquals("line-12", snap.lines[snap.scrollbackCount + 1].plainText)
    }

    @Test
    fun `alternate screen buffer 1049h and 1049l preserves primary screen and cursor`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 6)
        emu.processText("user@host:~$ htop\r\n")
        val beforeAlt = emu.snapshot()
        assertFalse(beforeAlt.isAlternateScreen)
        assertEquals(1, beforeAlt.cursorRow)
        assertEquals(0, beforeAlt.cursorCol)

        // Enter alternate screen (like htop/vim)
        emu.processText("\u001B[?1049h\u001B[1;1HCPU [||||| 42%]")
        val inAlt = emu.snapshot()
        assertTrue(inAlt.isAlternateScreen)
        assertEquals("CPU [||||| 42%]", inAlt.lines[0].plainText)
        assertEquals(0, inAlt.scrollbackCount)

        // Exit alternate screen
        emu.processText("\u001B[?1049l")
        val afterAlt = emu.snapshot()
        assertFalse(afterAlt.isAlternateScreen)
        assertEquals("user@host:~$ htop", afterAlt.lines[0].plainText)
        assertEquals(1, afterAlt.cursorRow)
        assertEquals(0, afterAlt.cursorCol)
    }

    @Test
    fun `toggles application cursor keys mode and cursor visibility`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 5)
        assertFalse(emu.isApplicationCursorKeys())
        assertTrue(emu.snapshot().cursorVisible)

        emu.processText("\u001B[?1h\u001B[?25l")
        assertTrue(emu.isApplicationCursorKeys())
        assertTrue(emu.snapshot().applicationCursorKeys)
        assertFalse(emu.snapshot().cursorVisible)

        emu.processText("\u001B[?1l\u001B[?25h")
        assertFalse(emu.isApplicationCursorKeys())
        assertFalse(emu.snapshot().applicationCursorKeys)
        assertTrue(emu.snapshot().cursorVisible)
    }

    @Test
    fun `respects scroll region DECSTBM without disturbing header or footer`() {
        val emu = AnsiTerminalEmulator(cols = 20, rows = 5)
        emu.processText("HEADER\r\nR2\r\nR3\r\nR4\r\nFOOTER")

        // Scroll region rows 2..4 (1-based), move to row 4 and line feed
        emu.processText("\u001B[2;4r\u001B[4;1H\r\nNEW4")
        val snap = emu.snapshot()
        assertEquals("HEADER", snap.lines[0].plainText)
        assertEquals("R3", snap.lines[1].plainText)
        assertEquals("R4", snap.lines[2].plainText)
        assertEquals("NEW4", snap.lines[3].plainText)
        assertEquals("FOOTER", snap.lines[4].plainText)
    }

    @Test
    fun `consumes OSC title sequences cleanly and decodes split UTF-8 bytes`() {
        var dsrReply: String? = null
        val emu = AnsiTerminalEmulator(
            cols = 40,
            rows = 4,
            responseWriter = { dsrReply = String(it, Charsets.US_ASCII) }
        )

        emu.processText("\u001B]0;root@proxmox: ~\u0007")
        assertEquals("root@proxmox: ~", emu.getWindowTitle())

        // Split multi-byte UTF-8 character 'ñ' (0xC3 0xB1) across two reads
        val utf8Bytes = "España".toByteArray(Charsets.UTF_8)
        emu.processBytes(utf8Bytes.copyOfRange(0, 5))
        emu.processBytes(utf8Bytes.copyOfRange(5, utf8Bytes.size))

        val snap = emu.snapshot()
        assertEquals("España", snap.lines[0].plainText)

        // Query cursor position (CSI 6 n)
        emu.processText("\u001B[6n")
        assertNotNull(dsrReply)
        assertEquals("\u001B[1;7R", dsrReply)
    }

    @Test
    fun `supports 47h and 47l legacy alternate screen switch`() {
        val emu = AnsiTerminalEmulator(cols = 30, rows = 4)
        emu.processText("Primary")
        emu.processText("\u001B[?47h\u001B[2J\u001B[HAltLegacy")
        assertTrue(emu.snapshot().isAlternateScreen)
        assertEquals("AltLegacy", emu.snapshot().lines[0].plainText)

        emu.processText("\u001B[?47l")
        assertFalse(emu.snapshot().isAlternateScreen)
        assertEquals("Primary", emu.snapshot().lines[0].plainText)
        assertNull(emu.snapshot().lines[0].spans.first().foregroundArgb)
    }

    @Test
    fun `toggles bracketed paste mode 2004h and 2004l preserves across alternate screen and resets`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 5)
        assertFalse(emu.isBracketedPasteMode())
        assertFalse(emu.snapshot().bracketedPasteMode)

        // Enable bracketed paste mode (e.g. agy / bash / zsh / vim)
        emu.processText("\u001B[?2004h")
        assertTrue(emu.isBracketedPasteMode())
        assertTrue(emu.snapshot().bracketedPasteMode)

        // Preserved across alternate screen enter and exit unless explicitly toggled
        emu.processText("\u001B[?1049hAltScreen")
        assertTrue(emu.snapshot().isAlternateScreen)
        assertTrue(emu.snapshot().bracketedPasteMode)

        emu.processText("\u001B[?1049l")
        assertFalse(emu.snapshot().isAlternateScreen)
        assertTrue(emu.snapshot().bracketedPasteMode)

        // Disable bracketed paste mode
        emu.processText("\u001B[?2004l")
        assertFalse(emu.isBracketedPasteMode())
        assertFalse(emu.snapshot().bracketedPasteMode)

        // Combined DEC private mode sequence and full reset
        emu.processText("\u001B[?1;2004h")
        assertTrue(emu.snapshot().applicationCursorKeys)
        assertTrue(emu.snapshot().bracketedPasteMode)

        emu.reset()
        assertFalse(emu.isBracketedPasteMode())
        assertFalse(emu.snapshot().bracketedPasteMode)
    }

    @Test
    fun `resizing smaller with blank rows below cursor does not push prompt to scrollback or shift cursor`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 30, maxScrollbackLines = 200)
        emu.processText("Welcome to Ubuntu\r\nLast login: today\r\nuser@host:~$ ")

        val before = emu.snapshot()
        assertEquals(0, before.scrollbackCount)
        assertEquals(2, before.cursorRow)
        assertEquals(13, before.cursorCol)

        // Simulate soft keyboard opening: viewport shrinks from 30 rows to 14 rows
        emu.resize(cols = 40, rows = 14)

        val afterShrink = emu.snapshot()
        assertEquals(0, afterShrink.scrollbackCount)
        assertEquals(2, afterShrink.cursorRow)
        assertEquals(13, afterShrink.cursorCol)
        assertEquals("user@host:~$", afterShrink.lines[2].plainText)

        // Simulate remote shell receiving SIGWINCH and redrawing prompt in place (\r + erase line + prompt)
        emu.processText("\r\u001B[Kuser@host:~$ ")
        val afterSigwinch = emu.snapshot()
        assertEquals(0, afterSigwinch.scrollbackCount)
        assertEquals(2, afterSigwinch.cursorRow)
        assertEquals("user@host:~$", afterSigwinch.lines[2].plainText)
        assertEquals(1, afterSigwinch.lines.count { it.plainText.contains("user@host:~$") })
    }

    @Test
    fun `shrinking and expanding height performs reversible scrollback round-trip keeping absolute cursor line constant`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 10, maxScrollbackLines = 200)
        for (i in 1..15) {
            emu.processText("out-$i\r\n")
        }
        emu.processText("user@host:~$ ")

        val before = emu.snapshot()
        val absBefore = before.scrollbackCount + before.cursorRow
        assertEquals(6, before.scrollbackCount)
        assertEquals(9, before.cursorRow)
        assertEquals("user@host:~$", before.lines[absBefore].plainText)

        // Keyboard opens: shrink from 10 rows to 5 rows
        emu.resize(cols = 40, rows = 5)
        val shrunk = emu.snapshot()
        val absShrunk = shrunk.scrollbackCount + shrunk.cursorRow
        assertEquals(absBefore, absShrunk)
        assertEquals(4, shrunk.cursorRow)
        assertEquals(11, shrunk.scrollbackCount)
        assertEquals("user@host:~$", shrunk.lines[absShrunk].plainText)

        // Shell redraws prompt in place on SIGWINCH
        emu.processText("\r\u001B[Kuser@host:~$ ")
        assertEquals(1, emu.snapshot().lines.count { it.plainText.contains("user@host:~$") })

        // Keyboard closes: expand back from 5 rows to 10 rows
        emu.resize(cols = 40, rows = 10)
        val restored = emu.snapshot()
        val absRestored = restored.scrollbackCount + restored.cursorRow
        assertEquals(absBefore, absRestored)
        assertEquals(6, restored.scrollbackCount)
        assertEquals(9, restored.cursorRow)
        assertEquals("user@host:~$", restored.lines[absRestored].plainText)
        assertEquals("out-15", restored.lines[absRestored - 1].plainText)
        assertEquals(1, restored.lines.count { it.plainText.contains("user@host:~$") })
    }

    @Test
    fun `resizing while in alternate screen preserves primary cursor anchor on exit`() {
        val emu = AnsiTerminalEmulator(cols = 40, rows = 10, maxScrollbackLines = 100)
        for (i in 1..12) {
            emu.processText("line-$i\r\n")
        }
        emu.processText("user@host:~$ vim")
        val primaryBefore = emu.snapshot()
        val primaryAbsBefore = primaryBefore.scrollbackCount + primaryBefore.cursorRow

        // Enter alternate screen and shrink height while inside vim
        emu.processText("\u001B[?1049h\u001B[1;1H~ VIM ~")
        emu.resize(cols = 40, rows = 6)
        assertTrue(emu.snapshot().isAlternateScreen)

        // Exit alternate screen: primary prompt must still sit at the exact same absolute line
        emu.processText("\u001B[?1049l")
        val afterExit = emu.snapshot()
        assertFalse(afterExit.isAlternateScreen)
        val primaryAbsAfter = afterExit.scrollbackCount + afterExit.cursorRow
        assertEquals(primaryAbsBefore, primaryAbsAfter)
        assertEquals("user@host:~$ vim", afterExit.lines[primaryAbsAfter].plainText)
    }

    @Test
    fun `tracks DEC mode 2026 synchronized output begin end and reset`() {
        val emu = AnsiTerminalEmulator(cols = 80, rows = 24)
        assertFalse(emu.isSynchronizedOutput())

        // Begin synchronized output (BSU) as emitted by tmux / agy redraws
        emu.processText("\u001B[?2026h\u001B[2J\u001B[HFrame in progress")
        assertTrue(emu.isSynchronizedOutput())

        // End synchronized output (ESU)
        emu.processText("\u001B[?2026l")
        assertFalse(emu.isSynchronizedOutput())
        assertEquals("Frame in progress", emu.snapshot().lines[0].plainText)

        // Combined private mode sequence + reset clears synchronizedOutput
        emu.processText("\u001B[?2004;2026h")
        assertTrue(emu.isBracketedPasteMode())
        assertTrue(emu.isSynchronizedOutput())

        emu.reset()
        assertFalse(emu.isSynchronizedOutput())
    }

    @Test
    fun `CSI 3 J clears scrollback without wiping active visible viewport`() {
        val emu = AnsiTerminalEmulator(cols = 30, rows = 3, maxScrollbackLines = 50)
        for (i in 1..6) {
            emu.processText("row-$i\r\n")
        }
        emu.processText("active-prompt")

        val before = emu.snapshot()
        assertTrue(before.scrollbackCount > 0)
        assertEquals("active-prompt", before.lines.last().plainText)

        // Standard xterm CSI 3 J clears scrollback only
        emu.processText("\u001B[3J")
        val after3J = emu.snapshot()
        assertEquals(0, after3J.scrollbackCount)
        assertEquals("row-5", after3J.lines[0].plainText)
        assertEquals("row-6", after3J.lines[1].plainText)
        assertEquals("active-prompt", after3J.lines[2].plainText)

        // Paired CSI 2 J + CSI 3 J clears both visible screen and scrollback
        emu.processText("\u001B[2J\u001B[3J\u001B[H")
        val after2J3J = emu.snapshot()
        assertEquals(0, after2J3J.scrollbackCount)
        assertEquals("", after2J3J.lines[0].plainText)
        assertEquals("", after2J3J.lines[1].plainText)
        assertEquals("", after2J3J.lines[2].plainText)
    }
}
