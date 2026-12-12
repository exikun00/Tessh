package com.exikun00.tessh.domain.logic

import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.model.StickyModifiers
import com.exikun00.tessh.domain.model.TerminalKey
import javax.inject.Inject
import javax.inject.Singleton

data class MappedTerminalInput(
    val bytes: ByteArray,
    val updatedModifiers: StickyModifiers
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MappedTerminalInput) return false
        return bytes.contentEquals(other.bytes) && updatedModifiers == other.updatedModifiers
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + updatedModifiers.hashCode()
        return result
    }

    override fun toString(): String =
        "MappedTerminalInput(bytes=${bytes.joinToString(prefix = "[", postfix = "]") { "0x%02X".format(it) }}, updatedModifiers=$updatedModifiers)"
}

@Singleton
class TerminalInputMapper @Inject constructor() {

    fun mapKey(
        key: TerminalKey,
        modifiers: StickyModifiers = StickyModifiers(),
        applicationCursorKeys: Boolean = false
    ): MappedTerminalInput {
        val modParam = computeXtermModifierParam(modifiers)
        val bytes = when (key) {
            TerminalKey.ESC -> if (modifiers.alt) {
                byteArrayOf(ESC_BYTE, ESC_BYTE)
            } else {
                byteArrayOf(ESC_BYTE)
            }

            TerminalKey.TAB -> when {
                modifiers.shift && !modifiers.ctrl && !modifiers.alt -> csi("Z")
                modifiers.alt -> byteArrayOf(ESC_BYTE, TAB_BYTE)
                else -> byteArrayOf(TAB_BYTE)
            }

            TerminalKey.CTRL_C -> byteArrayOf(CTRL_C_BYTE)

            TerminalKey.PIPE -> return mapChar('|', modifiers)
            TerminalKey.SLASH -> return mapChar('/', modifiers)
            TerminalKey.TILDE -> return mapChar('~', modifiers)
            TerminalKey.DASH -> return mapChar('-', modifiers)

            TerminalKey.ARROW_UP -> mapCursorKey('A', modParam, applicationCursorKeys)
            TerminalKey.ARROW_DOWN -> mapCursorKey('B', modParam, applicationCursorKeys)
            TerminalKey.ARROW_RIGHT -> mapCursorKey('C', modParam, applicationCursorKeys)
            TerminalKey.ARROW_LEFT -> mapCursorKey('D', modParam, applicationCursorKeys)

            TerminalKey.HOME -> mapCursorKey('H', modParam, applicationCursorKeys)
            TerminalKey.END -> mapCursorKey('F', modParam, applicationCursorKeys)

            TerminalKey.DELETE -> mapTildeKey(3, modParam)
            TerminalKey.PAGE_UP -> mapTildeKey(5, modParam)
            TerminalKey.PAGE_DOWN -> mapTildeKey(6, modParam)

            TerminalKey.ENTER -> if (modifiers.alt) {
                byteArrayOf(ESC_BYTE, CR_BYTE)
            } else {
                byteArrayOf(CR_BYTE)
            }

            TerminalKey.BACKSPACE -> {
                val base = if (modifiers.ctrl) BS_BYTE else DEL_BYTE
                if (modifiers.alt) byteArrayOf(ESC_BYTE, base) else byteArrayOf(base)
            }

            TerminalKey.F1 -> mapSs3FunctionKey('P', modParam)
            TerminalKey.F2 -> mapSs3FunctionKey('Q', modParam)
            TerminalKey.F3 -> mapSs3FunctionKey('R', modParam)
            TerminalKey.F4 -> mapSs3FunctionKey('S', modParam)
            TerminalKey.F5 -> mapTildeKey(15, modParam)
            TerminalKey.F6 -> mapTildeKey(17, modParam)
            TerminalKey.F7 -> mapTildeKey(18, modParam)
            TerminalKey.F8 -> mapTildeKey(19, modParam)
            TerminalKey.F9 -> mapTildeKey(20, modParam)
            TerminalKey.F10 -> mapTildeKey(21, modParam)
            TerminalKey.F11 -> mapTildeKey(23, modParam)
            TerminalKey.F12 -> mapTildeKey(24, modParam)
        }

        return MappedTerminalInput(
            bytes = bytes,
            updatedModifiers = StickyModifiers()
        )
    }

    fun mapChar(
        char: Char,
        modifiers: StickyModifiers = StickyModifiers()
    ): MappedTerminalInput {
        if (!modifiers.hasAnyActive) {
            return MappedTerminalInput(
                bytes = char.toString().toByteArray(Charsets.UTF_8),
                updatedModifiers = modifiers
            )
        }

        val payload: ByteArray = when {
            modifiers.ctrl -> {
                val ctrlByte = mapControlByte(char)
                if (ctrlByte != null) {
                    byteArrayOf(ctrlByte)
                } else {
                    char.toString().toByteArray(Charsets.UTF_8)
                }
            }

            modifiers.shift -> {
                applyShift(char).toString().toByteArray(Charsets.UTF_8)
            }

            else -> {
                char.toString().toByteArray(Charsets.UTF_8)
            }
        }

        val finalBytes = if (modifiers.alt) {
            byteArrayOf(ESC_BYTE) + payload
        } else {
            payload
        }

        return MappedTerminalInput(
            bytes = finalBytes,
            updatedModifiers = StickyModifiers()
        )
    }

    fun mapText(
        text: String,
        modifiers: StickyModifiers = StickyModifiers()
    ): MappedTerminalInput {
        if (text.isEmpty()) {
            return MappedTerminalInput(ByteArray(0), modifiers)
        }
        if (!modifiers.hasAnyActive) {
            return MappedTerminalInput(text.toByteArray(Charsets.UTF_8), modifiers)
        }
        val first = mapChar(text[0], modifiers)
        if (text.length == 1) {
            return first
        }
        val rest = text.substring(1).toByteArray(Charsets.UTF_8)
        return MappedTerminalInput(
            bytes = first.bytes + rest,
            updatedModifiers = first.updatedModifiers
        )
    }

    fun mapSnippet(snippet: CommandSnippet): ByteArray =
        "${snippet.command}\n".toByteArray(Charsets.UTF_8)

    fun mapPaste(text: String, bracketedPasteMode: Boolean): ByteArray {
        if (text.isEmpty()) return ByteArray(0)

        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        var sanitized = normalized
        while (sanitized.contains(BRACKETED_PASTE_START) || sanitized.contains(BRACKETED_PASTE_END)) {
            sanitized = sanitized
                .replace(BRACKETED_PASTE_START, "")
                .replace(BRACKETED_PASTE_END, "")
        }

        if (sanitized.isEmpty()) return ByteArray(0)

        return if (bracketedPasteMode) {
            (BRACKETED_PASTE_START + sanitized + BRACKETED_PASTE_END).toByteArray(Charsets.UTF_8)
        } else {
            val trimmed = sanitized.trimEnd('\n')
            if (trimmed.isEmpty()) ByteArray(0) else trimmed.toByteArray(Charsets.UTF_8)
        }
    }

    private fun computeXtermModifierParam(modifiers: StickyModifiers): Int =
        1 +
            (if (modifiers.shift) 1 else 0) +
            (if (modifiers.alt) 2 else 0) +
            (if (modifiers.ctrl) 4 else 0)

    private fun mapCursorKey(code: Char, modParam: Int, applicationCursorKeys: Boolean): ByteArray =
        if (modParam == 1) {
            if (applicationCursorKeys) ss3(code.toString()) else csi(code.toString())
        } else {
            csi("1;$modParam$code")
        }

    private fun mapSs3FunctionKey(code: Char, modParam: Int): ByteArray =
        if (modParam == 1) {
            ss3(code.toString())
        } else {
            csi("1;$modParam$code")
        }

    private fun mapTildeKey(number: Int, modParam: Int): ByteArray =
        if (modParam == 1) {
            csi("$number~")
        } else {
            csi("$number;$modParam~")
        }

    private fun csi(sequence: String): ByteArray =
        byteArrayOf(ESC_BYTE, '['.code.toByte()) + sequence.toByteArray(Charsets.US_ASCII)

    private fun ss3(sequence: String): ByteArray =
        byteArrayOf(ESC_BYTE, 'O'.code.toByte()) + sequence.toByteArray(Charsets.US_ASCII)

    private fun mapControlByte(char: Char): Byte? = when (char) {
        in 'a'..'z', in 'A'..'Z' -> (char.lowercaseChar().code - 96).toByte()
        '@', ' ', '2' -> 0x00
        '[', '3' -> 0x1B
        '\\', '4' -> 0x1C
        ']', '5' -> 0x1D
        '^', '6' -> 0x1E
        '_', '/', '-', '7' -> 0x1F
        '?', '8' -> 0x7F
        else -> null
    }

    private fun applyShift(char: Char): Char = when (char) {
        in 'a'..'z' -> char.uppercaseChar()
        '1' -> '!'
        '2' -> '@'
        '3' -> '#'
        '4' -> '$'
        '5' -> '%'
        '6' -> '^'
        '7' -> '&'
        '8' -> '*'
        '9' -> '('
        '0' -> ')'
        '-' -> '_'
        '=' -> '+'
        '[' -> '{'
        ']' -> '}'
        '\\' -> '|'
        ';' -> ':'
        '\'' -> '"'
        ',' -> '<'
        '.' -> '>'
        '/' -> '?'
        '`' -> '~'
        else -> char
    }

    companion object {
        const val ESC_BYTE: Byte = 0x1B
        const val TAB_BYTE: Byte = 0x09
        const val CTRL_C_BYTE: Byte = 0x03
        const val CR_BYTE: Byte = 0x0D
        const val BS_BYTE: Byte = 0x08
        const val DEL_BYTE: Byte = 0x7F
        const val BRACKETED_PASTE_START: String = "\u001B[200~"
        const val BRACKETED_PASTE_END: String = "\u001B[201~"
    }
}
