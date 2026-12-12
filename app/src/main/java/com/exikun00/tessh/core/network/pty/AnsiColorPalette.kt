package com.exikun00.tessh.core.network.pty

/**
 * Standard 16 ANSI colors, xterm 256-color palette, and 24-bit RGB helpers.
 * Colors are encoded as 32-bit ARGB stored in a Long (0xFFRRGGBBL) matching TerminalSpan.
 */
object AnsiColorPalette {

    // 16 standard xterm/ANSI colors tuned for dark terminal readability
    private val ANSI_16: LongArray = longArrayOf(
        // Normal 0..7
        0xFF1A1818L, // 0: Black
        0xFFE63956L, // 1: Red
        0xFF4ADE80L, // 2: Green
        0xFFFACC15L, // 3: Yellow
        0xFF60A5FAL, // 4: Blue
        0xFFC084FCL, // 5: Magenta
        0xFF22D3EEL, // 6: Cyan
        0xFFEAE4DCL, // 7: White
        // Bright 8..15
        0xFF66615FL, // 8: Bright Black (Gray)
        0xFFFF6B81L, // 9: Bright Red
        0xFF86EFACL, // 10: Bright Green
        0xFFFDE047L, // 11: Bright Yellow
        0xFF93C5FDL, // 12: Bright Blue
        0xFFD8B4FEL, // 13: Bright Magenta
        0xFF67E8F9L, // 14: Bright Cyan
        0xFFFFFFFFL  // 15: Bright White
    )

    private val CUBE_LEVELS = intArrayOf(0x00, 0x5F, 0x87, 0xAF, 0xD7, 0xFF)

    fun ansi16(index: Int): Long = ANSI_16[index.coerceIn(0, 15)]

    fun ansi256(index: Int): Long {
        val clamped = index.coerceIn(0, 255)
        return when {
            clamped < 16 -> ANSI_16[clamped]
            clamped < 232 -> {
                val cubeIndex = clamped - 16
                val r = CUBE_LEVELS[cubeIndex / 36]
                val g = CUBE_LEVELS[(cubeIndex % 36) / 6]
                val b = CUBE_LEVELS[cubeIndex % 6]
                rgb(r, g, b)
            }
            else -> {
                val gray = 8 + (clamped - 232) * 10
                rgb(gray, gray, gray)
            }
        }
    }

    fun rgb(r: Int, g: Int, b: Int): Long {
        val cr = r.coerceIn(0, 255).toLong()
        val cg = g.coerceIn(0, 255).toLong()
        val cb = b.coerceIn(0, 255).toLong()
        return (0xFFL shl 24) or (cr shl 16) or (cg shl 8) or cb
    }

    /**
     * Dims an ARGB color by ~35% for SGR dim (code 2).
     */
    fun dimColor(argb: Long): Long {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * 65) / 100
        val g = (((argb ushr 8) and 0xFF) * 65) / 100
        val b = ((argb and 0xFF) * 65) / 100
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    const val DEFAULT_DIM_FOREGROUND: Long = 0xFF9A9491L
}
