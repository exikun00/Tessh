package com.exikun00.tessh.domain.model

enum class SshSessionStatus {
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
    ERROR
}

data class TerminalSpan(
    val text: String,
    val foregroundArgb: Long? = null,
    val backgroundArgb: Long? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false
)

data class TerminalLine(
    val spans: List<TerminalSpan> = emptyList()
) {
    val plainText: String
        get() = spans.joinToString(separator = "") { it.text }

    companion object {
        fun plain(text: String): TerminalLine =
            if (text.isEmpty()) TerminalLine() else TerminalLine(listOf(TerminalSpan(text)))
    }
}

data class TerminalScreenBuffer(
    val lines: List<TerminalLine> = emptyList(),
    val cols: Int = 80,
    val rows: Int = 24,
    val cursorRow: Int = 0,
    val cursorCol: Int = 0,
    val cursorVisible: Boolean = true,
    val isAlternateScreen: Boolean = false,
    val applicationCursorKeys: Boolean = false,
    val bracketedPasteMode: Boolean = false,
    val scrollbackCount: Int = 0
)

data class SshSessionState(
    val sessionId: String,
    val hostId: String,
    val hostName: String,
    val sshUser: String,
    val effectiveIp: String,
    val sshPort: Int,
    val effectiveViewerUri: String = "",
    val status: SshSessionStatus = SshSessionStatus.CONNECTING,
    val screenBuffer: TerminalScreenBuffer = TerminalScreenBuffer(),
    val error: TesshError? = null,
    val connectedAt: Long? = null
)

enum class TerminalKey {
    ESC,
    TAB,
    CTRL_C,
    PIPE,
    SLASH,
    TILDE,
    DASH,
    ARROW_LEFT,
    ARROW_UP,
    ARROW_DOWN,
    ARROW_RIGHT,
    ENTER,
    BACKSPACE,
    DELETE,
    HOME,
    END,
    PAGE_UP,
    PAGE_DOWN,
    F1,
    F2,
    F3,
    F4,
    F5,
    F6,
    F7,
    F8,
    F9,
    F10,
    F11,
    F12
}

data class StickyModifiers(
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false
) {
    val hasAnyActive: Boolean
        get() = shift || ctrl || alt

    fun toggleShift(): StickyModifiers = copy(shift = !shift)
    fun toggleCtrl(): StickyModifiers = copy(ctrl = !ctrl)
    fun toggleAlt(): StickyModifiers = copy(alt = !alt)
    fun clearAll(): StickyModifiers = StickyModifiers()
}
