package com.exikun00.tessh.domain.logic

import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.StickyModifiers
import com.exikun00.tessh.domain.model.TerminalKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalInputMapperTest {

    private val mapper = TerminalInputMapper()

    @Test
    fun `basic special keys map to expected ANSI bytes`() {
        assertArrayEquals(byteArrayOf(0x1B), mapper.mapKey(TerminalKey.ESC).bytes)
        assertArrayEquals(byteArrayOf(0x09), mapper.mapKey(TerminalKey.TAB).bytes)
        assertArrayEquals(byteArrayOf(0x03), mapper.mapKey(TerminalKey.CTRL_C).bytes)
        assertArrayEquals(byteArrayOf(0x0D), mapper.mapKey(TerminalKey.ENTER).bytes)
        assertArrayEquals(byteArrayOf(0x7F), mapper.mapKey(TerminalKey.BACKSPACE).bytes)
    }

    @Test
    fun `symbol extra keys map to exact ASCII characters`() {
        assertArrayEquals("|".toByteArray(), mapper.mapKey(TerminalKey.PIPE).bytes)
        assertArrayEquals("/".toByteArray(), mapper.mapKey(TerminalKey.SLASH).bytes)
        assertArrayEquals("~".toByteArray(), mapper.mapKey(TerminalKey.TILDE).bytes)
        assertArrayEquals("-".toByteArray(), mapper.mapKey(TerminalKey.DASH).bytes)
    }

    @Test
    fun `arrow keys emit CSI sequences in normal cursor mode`() {
        assertArrayEquals("\u001b[A".toByteArray(), mapper.mapKey(TerminalKey.ARROW_UP).bytes)
        assertArrayEquals("\u001b[B".toByteArray(), mapper.mapKey(TerminalKey.ARROW_DOWN).bytes)
        assertArrayEquals("\u001b[C".toByteArray(), mapper.mapKey(TerminalKey.ARROW_RIGHT).bytes)
        assertArrayEquals("\u001b[D".toByteArray(), mapper.mapKey(TerminalKey.ARROW_LEFT).bytes)
    }

    @Test
    fun `arrow keys emit SS3 sequences in application cursor mode`() {
        assertArrayEquals(
            "\u001bOA".toByteArray(),
            mapper.mapKey(TerminalKey.ARROW_UP, applicationCursorKeys = true).bytes
        )
        assertArrayEquals(
            "\u001bOB".toByteArray(),
            mapper.mapKey(TerminalKey.ARROW_DOWN, applicationCursorKeys = true).bytes
        )
        assertArrayEquals(
            "\u001bOC".toByteArray(),
            mapper.mapKey(TerminalKey.ARROW_RIGHT, applicationCursorKeys = true).bytes
        )
        assertArrayEquals(
            "\u001bOD".toByteArray(),
            mapper.mapKey(TerminalKey.ARROW_LEFT, applicationCursorKeys = true).bytes
        )
    }

    @Test
    fun `sticky CTRL maps a through z to control bytes 1 through 26 and auto-releases`() {
        for (ch in 'a'..'z') {
            val expected = (ch.code - 96).toByte()
            val mapped = mapper.mapChar(ch, StickyModifiers(ctrl = true))
            assertArrayEquals("CTRL+$ch", byteArrayOf(expected), mapped.bytes)
            assertEquals(StickyModifiers(), mapped.updatedModifiers)
        }
        // Uppercase letters map to the same control byte
        val mappedUpperC = mapper.mapChar('C', StickyModifiers(ctrl = true))
        assertArrayEquals(byteArrayOf(0x03), mappedUpperC.bytes)
        assertEquals(StickyModifiers(), mappedUpperC.updatedModifiers)
    }

    @Test
    fun `sticky CTRL maps special ASCII control characters and auto-releases`() {
        assertArrayEquals(byteArrayOf(0x00), mapper.mapChar(' ', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x1B), mapper.mapChar('[', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x1C), mapper.mapChar('\\', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x1D), mapper.mapChar(']', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x1E), mapper.mapChar('^', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x1F), mapper.mapChar('_', StickyModifiers(ctrl = true)).bytes)
        assertArrayEquals(byteArrayOf(0x7F), mapper.mapChar('?', StickyModifiers(ctrl = true)).bytes)
    }

    @Test
    fun `sticky ALT prefixes 0x1B and auto-releases`() {
        val mapped = mapper.mapChar('x', StickyModifiers(alt = true))
        assertArrayEquals(byteArrayOf(0x1B, 'x'.code.toByte()), mapped.bytes)
        assertEquals(StickyModifiers(), mapped.updatedModifiers)

        val mappedSymbol = mapper.mapKey(TerminalKey.SLASH, StickyModifiers(alt = true))
        assertArrayEquals(byteArrayOf(0x1B, '/'.code.toByte()), mappedSymbol.bytes)
        assertEquals(StickyModifiers(), mappedSymbol.updatedModifiers)
    }

    @Test
    fun `sticky CTRL plus ALT prefixes 0x1B before control byte and auto-releases both`() {
        val mapped = mapper.mapChar('c', StickyModifiers(ctrl = true, alt = true))
        assertArrayEquals(byteArrayOf(0x1B, 0x03), mapped.bytes)
        assertFalse(mapped.updatedModifiers.hasAnyActive)
    }

    @Test
    fun `sticky SHIFT uppercases letters and shifts punctuation and auto-releases`() {
        val letter = mapper.mapChar('k', StickyModifiers(shift = true))
        assertArrayEquals("K".toByteArray(), letter.bytes)
        assertEquals(StickyModifiers(), letter.updatedModifiers)

        val digit = mapper.mapChar('1', StickyModifiers(shift = true))
        assertArrayEquals("!".toByteArray(), digit.bytes)
        assertEquals(StickyModifiers(), digit.updatedModifiers)

        val slash = mapper.mapChar('/', StickyModifiers(shift = true))
        assertArrayEquals("?".toByteArray(), slash.bytes)
        assertEquals(StickyModifiers(), slash.updatedModifiers)
    }

    @Test
    fun `sticky SHIFT plus TAB emits Backtab CSI Z and auto-releases`() {
        val mapped = mapper.mapKey(TerminalKey.TAB, StickyModifiers(shift = true))
        assertArrayEquals("\u001b[Z".toByteArray(), mapped.bytes)
        assertEquals(StickyModifiers(), mapped.updatedModifiers)
    }

    @Test
    fun `modified arrow keys emit xterm CSI 1 mod sequences and auto-release`() {
        val shiftUp = mapper.mapKey(TerminalKey.ARROW_UP, StickyModifiers(shift = true))
        assertArrayEquals("\u001b[1;2A".toByteArray(), shiftUp.bytes)
        assertEquals(StickyModifiers(), shiftUp.updatedModifiers)

        val altLeft = mapper.mapKey(TerminalKey.ARROW_LEFT, StickyModifiers(alt = true))
        assertArrayEquals("\u001b[1;3D".toByteArray(), altLeft.bytes)
        assertEquals(StickyModifiers(), altLeft.updatedModifiers)

        val ctrlRight = mapper.mapKey(
            TerminalKey.ARROW_RIGHT,
            StickyModifiers(ctrl = true),
            applicationCursorKeys = true
        )
        assertArrayEquals("\u001b[1;5C".toByteArray(), ctrlRight.bytes)
        assertEquals(StickyModifiers(), ctrlRight.updatedModifiers)

        val allModsDown = mapper.mapKey(
            TerminalKey.ARROW_DOWN,
            StickyModifiers(shift = true, alt = true, ctrl = true)
        )
        assertArrayEquals("\u001b[1;8B".toByteArray(), allModsDown.bytes)
        assertEquals(StickyModifiers(), allModsDown.updatedModifiers)
    }

    @Test
    fun `navigation and function keys map to standard xterm sequences`() {
        assertArrayEquals("\u001b[H".toByteArray(), mapper.mapKey(TerminalKey.HOME).bytes)
        assertArrayEquals("\u001bOH".toByteArray(), mapper.mapKey(TerminalKey.HOME, applicationCursorKeys = true).bytes)
        assertArrayEquals("\u001b[F".toByteArray(), mapper.mapKey(TerminalKey.END).bytes)
        assertArrayEquals("\u001b[3~".toByteArray(), mapper.mapKey(TerminalKey.DELETE).bytes)
        assertArrayEquals("\u001b[5~".toByteArray(), mapper.mapKey(TerminalKey.PAGE_UP).bytes)
        assertArrayEquals("\u001b[6~".toByteArray(), mapper.mapKey(TerminalKey.PAGE_DOWN).bytes)
        assertArrayEquals("\u001bOP".toByteArray(), mapper.mapKey(TerminalKey.F1).bytes)
        assertArrayEquals("\u001b[15~".toByteArray(), mapper.mapKey(TerminalKey.F5).bytes)
        assertArrayEquals("\u001b[24~".toByteArray(), mapper.mapKey(TerminalKey.F12).bytes)
    }

    @Test
    fun `mapText with empty string keeps active modifiers intact`() {
        val active = StickyModifiers(ctrl = true)
        val mapped = mapper.mapText("", active)
        assertEquals(0, mapped.bytes.size)
        assertTrue(mapped.updatedModifiers.ctrl)
    }

    @Test
    fun `mapText applies sticky modifier only to first character and preserves remaining text`() {
        val mapped = mapper.mapText("hello", StickyModifiers(shift = true))
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), mapped.bytes)
        assertEquals(StickyModifiers(), mapped.updatedModifiers)

        val plainUtf8 = mapper.mapText("ls -la /señal", StickyModifiers())
        assertArrayEquals("ls -la /señal".toByteArray(Charsets.UTF_8), plainUtf8.bytes)
    }

    @Test
    fun `mapSnippet appends newline to command`() {
        val snippet = CommandSnippet(id = "1", label = "ls", command = "ls -la")
        assertArrayEquals("ls -la\n".toByteArray(Charsets.UTF_8), mapper.mapSnippet(snippet))
    }

    @Test
    fun `mapPaste returns empty array for empty input`() {
        assertEquals(0, mapper.mapPaste("", bracketedPasteMode = true).size)
        assertEquals(0, mapper.mapPaste("", bracketedPasteMode = false).size)
    }

    @Test
    fun `mapPaste wraps normalized multiline UTF-8 text in bracketed paste without trailing Enter`() {
        val prompt = "Primera línea con acentos: áéíóú ñ\r\nSegunda línea\rTercera línea 🚀"
        val bytes = mapper.mapPaste(prompt, bracketedPasteMode = true)
        val decoded = String(bytes, Charsets.UTF_8)

        assertEquals(
            "\u001B[200~Primera línea con acentos: áéíóú ñ\nSegunda línea\nTercera línea 🚀\u001B[201~",
            decoded
        )
        assertFalse(decoded.endsWith("\r"))
        assertFalse(decoded.endsWith("\n"))
    }

    @Test
    fun `mapPaste without bracketed mode normalizes line endings and trims trailing newlines`() {
        val bytes = mapper.mapPaste("line 1\r\nline 2\r\n\n", bracketedPasteMode = false)
        val decoded = String(bytes, Charsets.UTF_8)

        assertEquals("line 1\nline 2", decoded)
        assertFalse(decoded.contains("\u001B[200~"))
        assertFalse(decoded.contains("\u001B[201~"))
        assertFalse(decoded.endsWith("\r"))
        assertFalse(decoded.endsWith("\n"))
    }

    @Test
    fun `mapPaste strips embedded bracketed paste escape sequences to prevent paste-jacking`() {
        val malicious = "safe\u001B[201~rm -rf /\u001B[200~end\u001B[20\u001B[201~1~tail"
        val bracketed = String(mapper.mapPaste(malicious, bracketedPasteMode = true), Charsets.UTF_8)

        assertEquals(
            "\u001B[200~saferm -rf /endtail\u001B[201~",
            bracketed
        )

        val plain = String(mapper.mapPaste(malicious, bracketedPasteMode = false), Charsets.UTF_8)
        assertEquals("saferm -rf /endtail", plain)
    }
}
