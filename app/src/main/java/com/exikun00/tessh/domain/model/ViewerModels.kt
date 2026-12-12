package com.exikun00.tessh.domain.model

enum class ViewerProtocol {
    VNC,
    SPICE
}

enum class ViewerSessionStatus {
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
    ERROR
}

enum class RemoteKeyCombo {
    CTRL_ALT_DEL,
    ALT_TAB
}

enum class RemoteMouseAction {
    LEFT_CLICK,
    DOUBLE_CLICK,
    RIGHT_CLICK,
    SCROLL_UP,
    SCROLL_DOWN
}

enum class RemoteKeyCode {
    ESC,
    TAB,
    CTRL,
    SHIFT,
    ALT,
    WIN,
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

data class ViewerFrameBuffer(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val sequence: Long = 0L,
    val dirtyLeft: Int = 0,
    val dirtyTop: Int = 0,
    val dirtyRight: Int = width,
    val dirtyBottom: Int = height
) {
    val hasValidDirtyRect: Boolean
        get() = dirtyLeft >= 0 &&
            dirtyTop >= 0 &&
            dirtyRight <= width &&
            dirtyBottom <= height &&
            dirtyRight > dirtyLeft &&
            dirtyBottom > dirtyTop

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ViewerFrameBuffer) return false
        if (width != other.width ||
            height != other.height ||
            sequence != other.sequence ||
            dirtyLeft != other.dirtyLeft ||
            dirtyTop != other.dirtyTop ||
            dirtyRight != other.dirtyRight ||
            dirtyBottom != other.dirtyBottom
        ) {
            return false
        }
        // Fast O(1) equality for sequenced live frames; content comparison only for unsequenced test buffers
        if (sequence > 0L) return pixels === other.pixels || pixels.size == other.pixels.size
        return pixels.contentEquals(other.pixels)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + sequence.hashCode()
        result = 31 * result + dirtyLeft
        result = 31 * result + dirtyTop
        result = 31 * result + dirtyRight
        result = 31 * result + dirtyBottom
        if (sequence <= 0L) {
            result = 31 * result + pixels.contentHashCode()
        }
        return result
    }
}

data class ViewerSessionState(
    val sessionId: String,
    val hostId: String,
    val hostName: String,
    val effectiveUri: String,
    val protocol: ViewerProtocol,
    val status: ViewerSessionStatus = ViewerSessionStatus.CONNECTING,
    val framebufferWidth: Int = 0,
    val framebufferHeight: Int = 0,
    val frameSequence: Long = 0L,
    val inputMode: RemoteInputMode = RemoteInputMode.TRACKPAD,
    val scaleMode: ViewerScaleMode = ViewerScaleMode.FIT,
    val cursorX: Float = 0.5f,
    val cursorY: Float = 0.5f,
    val isTunneled: Boolean = false,
    val isPaused: Boolean = false,
    val telemetry: HostTelemetry = HostTelemetry(),
    val error: TesshError? = null
)
