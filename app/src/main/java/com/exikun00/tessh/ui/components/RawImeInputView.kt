package com.exikun00.tessh.ui.components

import android.content.Context
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Pure, JVM-testable state machine for raw terminal/viewer IME input.
 *
 * Uses differential composing so that:
 * - Standard Latin IMEs with `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | TYPE_TEXT_FLAG_NO_SUGGESTIONS`
 *   deliver every character directly through [onCommitText] with zero sentinel resets.
 * - OEM / dead-key / CJK IMEs that still emit [onSetComposingText] get instant live echo without
 *   duplicate characters or stuck composing buffers.
 */
internal class RawImeInputProcessor(
    private val onTextInput: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onEnter: () -> Unit
) {
    private var composingText: String = ""

    fun onCommitText(text: CharSequence?) {
        val next = text?.toString().orEmpty()
        if (composingText.isNotEmpty()) {
            applyDiff(previous = composingText, next = next)
            composingText = ""
        } else if (next.isNotEmpty()) {
            onTextInput(next)
        }
    }

    fun onSetComposingText(text: CharSequence?) {
        val next = text?.toString().orEmpty()
        applyDiff(previous = composingText, next = next)
        composingText = next
    }

    fun onFinishComposingText() {
        composingText = ""
    }

    fun onDeleteSurroundingText(beforeLength: Int) {
        val count = beforeLength.coerceAtLeast(0)
        if (count == 0) return
        if (composingText.isNotEmpty()) {
            val dropCount = minOf(count, composingText.length)
            composingText = composingText.dropLast(dropCount)
        }
        repeat(count) { onBackspace() }
    }

    fun onKeyBackspace() {
        if (composingText.isNotEmpty()) {
            composingText = composingText.dropLast(1)
        }
        onBackspace()
    }

    fun onEditorAction() {
        composingText = ""
        onEnter()
    }

    fun reset() {
        composingText = ""
    }

    private fun applyDiff(previous: String, next: String) {
        val maxPrefix = minOf(previous.length, next.length)
        var commonPrefix = 0
        while (commonPrefix < maxPrefix && previous[commonPrefix] == next[commonPrefix]) {
            commonPrefix++
        }
        val toDelete = previous.length - commonPrefix
        if (toDelete > 0) {
            repeat(toDelete) { onBackspace() }
        }
        if (commonPrefix < next.length) {
            onTextInput(next.substring(commonPrefix))
        }
    }
}

/**
 * Imperative controller for focusing and showing/hiding the Android soft keyboard attached to
 * [RawImeInputView].
 */
class RawImeController internal constructor() {
    internal var hostView: RawImeHostView? = null

    fun showKeyboard() {
        val view = hostView ?: return
        view.post {
            if (!view.isAttachedToWindow) return@post
            view.requestFocus()
            val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(view, 0)
        }
    }

    fun hideKeyboard(clearFocus: Boolean = false) {
        val view = hostView ?: return
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
        if (clearFocus) {
            view.clearFocus()
        }
    }

    fun requestFocusOnly() {
        val view = hostView ?: return
        view.post {
            if (view.isAttachedToWindow) {
                view.requestFocus()
            }
        }
    }

    fun clearFocus() {
        hostView?.clearFocus()
    }
}

@Composable
fun rememberRawImeController(): RawImeController = remember { RawImeController() }

/**
 * Zero-chrome native Android [View] + [BaseInputConnection] for raw terminal and remote viewer
 * keyboard capture.
 *
 * Avoids the Compose `BasicTextField` sentinel-space (`" "`) workaround that caused:
 * 1. Prediction-bar flickering on every keystroke, and
 * 2. Numeric/symbol (`?123`) keyboards automatically snapping back to `ABC` after a single key.
 */
@Composable
fun RawImeInputView(
    controller: RawImeController,
    enabled: Boolean,
    onTextInput: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onHardwareKeyEvent: (KeyEvent) -> Boolean,
    modifier: Modifier = Modifier
) {
    val currentEnabled = rememberUpdatedState(enabled)
    val currentTextInput = rememberUpdatedState(onTextInput)
    val currentBackspace = rememberUpdatedState(onBackspace)
    val currentEnter = rememberUpdatedState(onEnter)
    val currentHardwareKey = rememberUpdatedState(onHardwareKeyEvent)

    DisposableEffect(controller) {
        onDispose {
            controller.hideKeyboard(clearFocus = true)
            controller.hostView = null
        }
    }

    AndroidView(
        factory = { context ->
            RawImeHostView(context).apply {
                isInputEnabled = currentEnabled.value
                onTextCallback = { currentTextInput.value(it) }
                onBackspaceCallback = { currentBackspace.value() }
                onEnterCallback = { currentEnter.value() }
                onHardwareKeyCallback = { currentHardwareKey.value(it) }
                controller.hostView = this
            }
        },
        update = { view ->
            view.isInputEnabled = currentEnabled.value
            view.onTextCallback = { currentTextInput.value(it) }
            view.onBackspaceCallback = { currentBackspace.value() }
            view.onEnterCallback = { currentEnter.value() }
            view.onHardwareKeyCallback = { currentHardwareKey.value(it) }
            controller.hostView = view
            if (!currentEnabled.value && view.hasFocus()) {
                val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(view.windowToken, 0)
            }
        },
        modifier = modifier.size(1.dp)
    )
}

internal class RawImeHostView(context: Context) : View(context) {
    var isInputEnabled: Boolean = true
        set(value) {
            field = value
            isFocusable = value
            isFocusableInTouchMode = value
            if (!value) {
                processor.reset()
            }
        }

    var onTextCallback: (String) -> Unit = {}
    var onBackspaceCallback: () -> Unit = {}
    var onEnterCallback: () -> Unit = {}
    var onHardwareKeyCallback: (KeyEvent) -> Boolean = { false }

    private val processor = RawImeInputProcessor(
        onTextInput = { text -> if (isInputEnabled) onTextCallback(text) },
        onBackspace = { if (isInputEnabled) onBackspaceCallback() },
        onEnter = { if (isInputEnabled) onEnterCallback() }
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
    }

    override fun onCheckIsTextEditor(): Boolean = isInputEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!isInputEnabled) return null
        processor.reset()
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_ACTION_NONE
        outAttrs.initialSelStart = -1
        outAttrs.initialSelEnd = -1
        return RawTerminalInputConnection(
            targetView = this,
            processor = processor,
            onDirectKeyEvent = ::handleSoftKeyEvent
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isInputEnabled) return super.onKeyDown(keyCode, event)
        if (isSystemPassthroughKey(keyCode)) return super.onKeyDown(keyCode, event)
        if (onHardwareKeyCallback(event)) return true
        val unicodeChar = event.unicodeChar
        if (unicodeChar > 0 && (unicodeChar and KeyCharacterMap.COMBINING_ACCENT) == 0) {
            processor.onCommitText(unicodeChar.toChar().toString())
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isInputEnabled) return super.onKeyUp(keyCode, event)
        if (isSystemPassthroughKey(keyCode)) return super.onKeyUp(keyCode, event)
        if (onHardwareKeyCallback(event)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun handleSoftKeyEvent(event: KeyEvent): Boolean {
        if (!isInputEnabled) return false
        if (isSystemPassthroughKey(event.keyCode)) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL -> {
                        processor.onKeyBackspace()
                        return true
                    }
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        processor.onEditorAction()
                        return true
                    }
                    else -> {
                        if (onHardwareKeyCallback(event)) {
                            processor.onFinishComposingText()
                            return true
                        }
                        val unicodeChar = event.unicodeChar
                        if (unicodeChar > 0 && (unicodeChar and KeyCharacterMap.COMBINING_ACCENT) == 0) {
                            processor.onCommitText(unicodeChar.toChar().toString())
                            return true
                        }
                    }
                }
            }

            @Suppress("DEPRECATION")
            KeyEvent.ACTION_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val chars = event.characters
                if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN && !chars.isNullOrEmpty()) {
                    processor.onCommitText(chars)
                    return true
                }
            }

            KeyEvent.ACTION_UP -> {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> return true
                    else -> {
                        if (onHardwareKeyCallback(event)) return true
                        val unicodeChar = event.unicodeChar
                        if (unicodeChar > 0 && (unicodeChar and KeyCharacterMap.COMBINING_ACCENT) == 0) {
                            return true
                        }
                    }
                }
            }
        }
        return false
    }

    private fun isSystemPassthroughKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_APP_SWITCH,
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_HEADSETHOOK -> true
        else -> false
    }
}

private class RawTerminalInputConnection(
    targetView: View,
    private val processor: RawImeInputProcessor,
    private val onDirectKeyEvent: (KeyEvent) -> Boolean
) : BaseInputConnection(targetView, false) {

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        processor.onCommitText(text)
        return true
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        processor.onSetComposingText(text)
        return true
    }

    override fun finishComposingText(): Boolean {
        processor.onFinishComposingText()
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (beforeLength > 0) {
            processor.onDeleteSurroundingText(beforeLength)
            return true
        }
        if (beforeLength == 0 && afterLength == 0) {
            processor.onKeyBackspace()
            return true
        }
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        return deleteSurroundingText(beforeLength, afterLength)
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (onDirectKeyEvent(event)) {
            return true
        }
        return super.sendKeyEvent(event)
    }

    override fun performEditorAction(editorAction: Int): Boolean {
        processor.onEditorAction()
        return true
    }
}
