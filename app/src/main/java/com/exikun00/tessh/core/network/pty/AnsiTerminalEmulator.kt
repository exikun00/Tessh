package com.exikun00.tessh.core.network.pty

import com.exikun00.tessh.domain.model.TerminalScreenBuffer
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/**
 * VT100 / xterm / ANSI terminal emulator processing raw byte streams into
 * immutable [TerminalScreenBuffer] snapshots.
 */
class AnsiTerminalEmulator(
    cols: Int = 80,
    rows: Int = 24,
    maxScrollbackLines: Int = 2000,
    private val responseWriter: ((ByteArray) -> Unit)? = null
) {
    private enum class ParseState {
        GROUND,
        ESCAPE,
        ESCAPE_INTERMEDIATE,
        CSI_ENTRY,
        OSC_STRING,
        OSC_ESC,
        DCS_STRING,
        DCS_ESC
    }

    private val lock = Any()
    private val buffer = TerminalBuffer(cols, rows, maxScrollbackLines)
    private val utf8Decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pendingUtf8Bytes = ByteArray(0)

    private var state: ParseState = ParseState.GROUND
    private val csiBuffer = StringBuilder(64)
    private val oscBuffer = StringBuilder(128)
    private var windowTitle: String = ""

    fun processBytes(bytes: ByteArray, length: Int = bytes.size) {
        if (length <= 0) return
        synchronized(lock) {
            val combined = if (pendingUtf8Bytes.isEmpty()) {
                ByteBuffer.wrap(bytes, 0, length)
            } else {
                val merged = ByteArray(pendingUtf8Bytes.size + length)
                System.arraycopy(pendingUtf8Bytes, 0, merged, 0, pendingUtf8Bytes.size)
                System.arraycopy(bytes, 0, merged, pendingUtf8Bytes.size, length)
                pendingUtf8Bytes = ByteArray(0)
                ByteBuffer.wrap(merged)
            }

            val charBuf = CharBuffer.allocate(combined.remaining() + 4)
            while (combined.hasRemaining()) {
                charBuf.clear()
                val result = utf8Decoder.decode(combined, charBuf, false)
                charBuf.flip()
                while (charBuf.hasRemaining()) {
                    processChar(charBuf.get())
                }
                if (result.isUnderflow) {
                    if (combined.hasRemaining()) {
                        val rem = ByteArray(combined.remaining())
                        combined.get(rem)
                        pendingUtf8Bytes = rem
                    }
                    break
                }
            }
        }
    }

    fun processText(text: String) {
        processBytes(text.toByteArray(Charsets.UTF_8))
    }

    fun resize(cols: Int, rows: Int) {
        synchronized(lock) {
            buffer.resize(cols, rows)
        }
    }

    fun setMaxScrollbackLines(lines: Int) {
        synchronized(lock) {
            buffer.setMaxScrollbackLines(lines)
        }
    }

    fun reset() {
        synchronized(lock) {
            buffer.reset()
            state = ParseState.GROUND
            csiBuffer.setLength(0)
            oscBuffer.setLength(0)
            pendingUtf8Bytes = ByteArray(0)
            utf8Decoder.reset()
        }
    }

    fun snapshot(): TerminalScreenBuffer = synchronized(lock) {
        buffer.toSnapshot()
    }

    fun isApplicationCursorKeys(): Boolean = synchronized(lock) {
        buffer.applicationCursorKeys
    }

    fun isBracketedPasteMode(): Boolean = synchronized(lock) {
        buffer.bracketedPasteMode
    }

    fun isSynchronizedOutput(): Boolean = synchronized(lock) {
        buffer.synchronizedOutput
    }

    fun getWindowTitle(): String = synchronized(lock) {
        windowTitle
    }

    private fun processChar(ch: Char) {
        when (state) {
            ParseState.GROUND -> handleGround(ch)
            ParseState.ESCAPE -> handleEscape(ch)
            ParseState.ESCAPE_INTERMEDIATE -> handleEscapeIntermediate(ch)
            ParseState.CSI_ENTRY -> handleCsi(ch)
            ParseState.OSC_STRING -> handleOsc(ch)
            ParseState.OSC_ESC -> handleOscEsc(ch)
            ParseState.DCS_STRING -> handleDcs(ch)
            ParseState.DCS_ESC -> handleDcsEsc(ch)
        }
    }

    private fun handleGround(ch: Char) {
        when (ch) {
            '\u001B' -> state = ParseState.ESCAPE
            '\r' -> buffer.carriageReturn()
            '\n', '\u000B', '\u000C' -> buffer.lineFeed()
            '\b' -> buffer.backspace()
            '\t' -> buffer.horizontalTab()
            '\u0007', '\u0000', '\u000E', '\u000F', '\u007F' -> { /* Control chars ignored */ }
            else -> {
                if (ch.code >= 0x20) {
                    buffer.putChar(ch)
                }
            }
        }
    }

    private fun handleEscape(ch: Char) {
        when (ch) {
            '[' -> {
                csiBuffer.setLength(0)
                state = ParseState.CSI_ENTRY
            }
            ']' -> {
                oscBuffer.setLength(0)
                state = ParseState.OSC_STRING
            }
            'P', '^', '_', 'X' -> {
                // DCS, PM, APC, SOS string until ST (ESC \)
                state = ParseState.DCS_STRING
            }
            '(', ')', '*', '+', '#', '%' -> {
                // Charset designation / DECALN intermediate
                state = ParseState.ESCAPE_INTERMEDIATE
            }
            '7' -> {
                buffer.saveCursor()
                state = ParseState.GROUND
            }
            '8' -> {
                buffer.restoreCursor()
                state = ParseState.GROUND
            }
            'D' -> {
                buffer.lineFeed()
                state = ParseState.GROUND
            }
            'E' -> {
                buffer.carriageReturn()
                buffer.lineFeed()
                state = ParseState.GROUND
            }
            'M' -> {
                buffer.reverseIndex()
                state = ParseState.GROUND
            }
            'c' -> {
                buffer.reset()
                state = ParseState.GROUND
            }
            '=', '>' -> {
                // Application / Normal keypad mode
                state = ParseState.GROUND
            }
            '\\' -> {
                state = ParseState.GROUND
            }
            else -> {
                state = ParseState.GROUND
            }
        }
    }

    private fun handleEscapeIntermediate(ch: Char) {
        // Consume one final byte (e.g., ESC ( B for US-ASCII charset)
        if (ch.code in 0x20..0x2F) {
            // Stay in intermediate
            return
        }
        state = ParseState.GROUND
    }

    private fun handleCsi(ch: Char) {
        // C0 controls inside CSI can execute immediately
        when (ch) {
            '\u001B' -> {
                csiBuffer.setLength(0)
                state = ParseState.ESCAPE
                return
            }
            '\u0007', '\u0000' -> return
            '\b' -> {
                buffer.backspace()
                return
            }
            '\r' -> {
                buffer.carriageReturn()
                return
            }
            '\n' -> {
                buffer.lineFeed()
                return
            }
        }

        if (ch.code in 0x40..0x7E) {
            dispatchCsi(csiBuffer.toString(), ch)
            csiBuffer.setLength(0)
            state = ParseState.GROUND
        } else if (csiBuffer.length < MAX_SEQUENCE_LENGTH) {
            csiBuffer.append(ch)
        }
    }

    private fun handleOsc(ch: Char) {
        when (ch) {
            '\u0007' -> {
                dispatchOsc(oscBuffer.toString())
                oscBuffer.setLength(0)
                state = ParseState.GROUND
            }
            '\u001B' -> {
                state = ParseState.OSC_ESC
            }
            else -> {
                if (oscBuffer.length < MAX_OSC_LENGTH) {
                    oscBuffer.append(ch)
                }
            }
        }
    }

    private fun handleOscEsc(ch: Char) {
        if (ch == '\\') {
            dispatchOsc(oscBuffer.toString())
            oscBuffer.setLength(0)
            state = ParseState.GROUND
        } else {
            // Aborted OSC, treat as new ESC sequence
            oscBuffer.setLength(0)
            state = ParseState.ESCAPE
            handleEscape(ch)
        }
    }

    private fun handleDcs(ch: Char) {
        if (ch == '\u001B') {
            state = ParseState.DCS_ESC
        }
    }

    private fun handleDcsEsc(ch: Char) {
        if (ch == '\\') {
            state = ParseState.GROUND
        } else {
            state = ParseState.DCS_STRING
        }
    }

    private fun dispatchOsc(raw: String) {
        val sep = raw.indexOf(';')
        if (sep <= 0) return
        val code = raw.substring(0, sep).toIntOrNull() ?: return
        val value = raw.substring(sep + 1)
        if (code == 0 || code == 2) {
            windowTitle = value
        }
    }

    private fun dispatchCsi(rawParams: String, finalChar: Char) {
        if (rawParams.startsWith("?")) {
            handlePrivateDecMode(rawParams.substring(1), finalChar)
            return
        }
        if (rawParams.startsWith(">") || rawParams.startsWith("<") || rawParams.startsWith("=")) {
            // Secondary DA / Kitty keyboard / private modifiers — ignore gracefully
            return
        }

        // Strip trailing intermediate bytes (e.g. space in DECSCUSR "CSI 2 SP q")
        val cleaned = rawParams.trimEnd { it.code in 0x20..0x2F }
        if (cleaned.length != rawParams.length) {
            // CSI with intermediate bytes (e.g. cursor style) — safely ignore
            return
        }

        when (finalChar) {
            'm' -> handleSgr(cleaned)
            'A' -> buffer.moveCursorUp(parseSingleParam(cleaned, 1))
            'B' -> buffer.moveCursorDown(parseSingleParam(cleaned, 1))
            'C' -> buffer.moveCursorForward(parseSingleParam(cleaned, 1))
            'D' -> buffer.moveCursorBackward(parseSingleParam(cleaned, 1))
            'E' -> {
                buffer.moveCursorDown(parseSingleParam(cleaned, 1))
                buffer.carriageReturn()
            }
            'F' -> {
                buffer.moveCursorUp(parseSingleParam(cleaned, 1))
                buffer.carriageReturn()
            }
            'G', '`' -> {
                val col = parseSingleParam(cleaned, 1)
                buffer.setCursorPosition(buffer.cursorRow, col - 1)
            }
            'd' -> {
                val row = parseSingleParam(cleaned, 1)
                buffer.setCursorPosition(row - 1, buffer.cursorCol)
            }
            'H', 'f' -> {
                val parts = parseParams(cleaned)
                val row = parts.getOrElse(0) { 1 }.let { if (it <= 0) 1 else it }
                val col = parts.getOrElse(1) { 1 }.let { if (it <= 0) 1 else it }
                buffer.setCursorPosition(row - 1, col - 1)
            }
            'J' -> buffer.eraseDisplay(parseSingleParam(cleaned, 0))
            'K' -> buffer.eraseLine(parseSingleParam(cleaned, 0))
            'X' -> buffer.eraseChars(parseSingleParam(cleaned, 1))
            'L' -> buffer.insertLines(parseSingleParam(cleaned, 1))
            'M' -> buffer.deleteLines(parseSingleParam(cleaned, 1))
            '@' -> buffer.insertBlankChars(parseSingleParam(cleaned, 1))
            'P' -> buffer.deleteChars(parseSingleParam(cleaned, 1))
            'S' -> buffer.scrollUp(parseSingleParam(cleaned, 1))
            'T' -> buffer.scrollDown(parseSingleParam(cleaned, 1))
            'r' -> {
                val parts = parseParams(cleaned)
                val top = parts.getOrElse(0) { 1 }.let { if (it <= 0) 1 else it }
                val bottom = parts.getOrElse(1) { buffer.rows }.let { if (it <= 0) buffer.rows else it }
                buffer.setScrollRegion(top, bottom)
            }
            's' -> buffer.saveCursor()
            'u' -> buffer.restoreCursor()
            'n' -> {
                val code = parseSingleParam(cleaned, 0)
                if (code == 6) {
                    val reply = "\u001B[${buffer.cursorRow + 1};${buffer.cursorCol + 1}R"
                    responseWriter?.invoke(reply.toByteArray(Charsets.US_ASCII))
                } else if (code == 5) {
                    responseWriter?.invoke("\u001B[0n".toByteArray(Charsets.US_ASCII))
                }
            }
            'c' -> {
                // Primary Device Attributes query
                responseWriter?.invoke("\u001B[?1;2c".toByteArray(Charsets.US_ASCII))
            }
        }
    }

    private fun handlePrivateDecMode(rawParams: String, finalChar: Char) {
        if (finalChar != 'h' && finalChar != 'l') return
        val enable = finalChar == 'h'
        val modes = parseParams(rawParams)
        for (mode in modes) {
            when (mode) {
                1 -> buffer.applicationCursorKeys = enable
                7 -> buffer.autoWrapMode = enable
                25 -> buffer.cursorVisible = enable
                47, 1047 -> {
                    if (enable) {
                        buffer.enterAlternateScreen(saveCursorAndClear = false)
                    } else {
                        buffer.exitAlternateScreen(restoreCursor = false)
                    }
                }
                1049 -> {
                    if (enable) {
                        buffer.enterAlternateScreen(saveCursorAndClear = true)
                    } else {
                        buffer.exitAlternateScreen(restoreCursor = true)
                    }
                }
                2004 -> buffer.bracketedPasteMode = enable
                2026 -> buffer.synchronizedOutput = enable
            }
        }
    }

    private fun handleSgr(rawParams: String) {
        if (rawParams.isEmpty()) {
            buffer.currentStyle = CellStyle.DEFAULT
            return
        }

        // Normalize colon-separated subparams (e.g. 38:2:r:g:b or 38:5:n) into semicolon tokens
        val tokens = rawParams.split(';')
        val params = ArrayList<Int>(tokens.size)
        for (token in tokens) {
            if (token.contains(':')) {
                val sub = token.split(':')
                // Handle ITU T.416 optional colorspace ID in 38:2::R:G:B vs 38:2:R:G:B
                if (sub.size >= 5 && (sub[0] == "38" || sub[0] == "48") && sub[1] == "2") {
                    params.add(sub[0].toIntOrNull() ?: 0)
                    params.add(2)
                    val offset = if (sub.size >= 6) 3 else 2
                    params.add(sub.getOrNull(offset)?.toIntOrNull() ?: 0)
                    params.add(sub.getOrNull(offset + 1)?.toIntOrNull() ?: 0)
                    params.add(sub.getOrNull(offset + 2)?.toIntOrNull() ?: 0)
                } else {
                    for (part in sub) {
                        params.add(part.toIntOrNull() ?: 0)
                    }
                }
            } else {
                params.add(token.toIntOrNull() ?: 0)
            }
        }

        var style = buffer.currentStyle
        var i = 0
        while (i < params.size) {
            when (val code = params[i]) {
                0 -> style = CellStyle.DEFAULT
                1 -> style = style.copy(bold = true)
                2 -> style = style.copy(dim = true)
                3 -> style = style.copy(italic = true)
                4 -> style = style.copy(underline = true)
                7 -> style = style.copy(inverse = true)
                22 -> style = style.copy(bold = false, dim = false)
                23 -> style = style.copy(italic = false)
                24 -> style = style.copy(underline = false)
                27 -> style = style.copy(inverse = false)
                in 30..37 -> style = style.copy(foregroundArgb = AnsiColorPalette.ansi16(code - 30))
                38 -> {
                    val mode = params.getOrNull(i + 1)
                    if (mode == 5 && i + 2 < params.size) {
                        style = style.copy(foregroundArgb = AnsiColorPalette.ansi256(params[i + 2]))
                        i += 2
                    } else if (mode == 2 && i + 4 < params.size) {
                        style = style.copy(
                            foregroundArgb = AnsiColorPalette.rgb(
                                params[i + 2],
                                params[i + 3],
                                params[i + 4]
                            )
                        )
                        i += 4
                    }
                }
                39 -> style = style.copy(foregroundArgb = null)
                in 40..47 -> style = style.copy(backgroundArgb = AnsiColorPalette.ansi16(code - 40))
                48 -> {
                    val mode = params.getOrNull(i + 1)
                    if (mode == 5 && i + 2 < params.size) {
                        style = style.copy(backgroundArgb = AnsiColorPalette.ansi256(params[i + 2]))
                        i += 2
                    } else if (mode == 2 && i + 4 < params.size) {
                        style = style.copy(
                            backgroundArgb = AnsiColorPalette.rgb(
                                params[i + 2],
                                params[i + 3],
                                params[i + 4]
                            )
                        )
                        i += 4
                    }
                }
                49 -> style = style.copy(backgroundArgb = null)
                in 90..97 -> style = style.copy(foregroundArgb = AnsiColorPalette.ansi16(code - 90 + 8))
                in 100..107 -> style = style.copy(backgroundArgb = AnsiColorPalette.ansi16(code - 100 + 8))
            }
            i++
        }
        buffer.currentStyle = style
    }

    private fun parseSingleParam(raw: String, defaultValue: Int): Int {
        if (raw.isEmpty()) return defaultValue
        val first = raw.substringBefore(';')
        val parsed = first.toIntOrNull()
        return if (parsed == null || parsed == 0) defaultValue else parsed
    }

    private fun parseParams(raw: String): List<Int> {
        if (raw.isEmpty()) return emptyList()
        return raw.split(';').map { it.toIntOrNull() ?: 0 }
    }

    companion object {
        private const val MAX_SEQUENCE_LENGTH = 256
        private const val MAX_OSC_LENGTH = 1024
    }
}
