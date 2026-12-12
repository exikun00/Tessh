package com.exikun00.tessh.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RawImeInputProcessorTest {

    @Test
    fun `direct commitText streams digits, symbols, and text without sentinel corruption`() {
        val texts = mutableListOf<String>()
        var backspaces = 0
        var enters = 0
        val processor = RawImeInputProcessor(
            onTextInput = texts::add,
            onBackspace = { backspaces++ },
            onEnter = { enters++ }
        )

        processor.onCommitText("1")
        processor.onCommitText("9")
        processor.onCommitText("2")
        processor.onCommitText(".")
        processor.onCommitText("-")
        processor.onCommitText("/")
        processor.onEditorAction()

        assertEquals(listOf("1", "9", "2", ".", "-", "/"), texts)
        assertEquals(0, backspaces)
        assertEquals(1, enters)
    }

    @Test
    fun `differential composing echoes live and replaces accents without duplicates`() {
        val texts = mutableListOf<String>()
        var backspaces = 0
        val processor = RawImeInputProcessor(
            onTextInput = texts::add,
            onBackspace = { backspaces++ },
            onEnter = {}
        )

        processor.onSetComposingText("l")
        processor.onSetComposingText("ls")
        processor.onCommitText("ls") // identical to composing -> no duplicate emit
        assertEquals(listOf("l", "s"), texts)
        assertEquals(0, backspaces)

        // Composing replacement (e.g. dead key 'n' -> 'ñ')
        processor.onSetComposingText("n")
        processor.onCommitText("ñ")
        assertEquals(listOf("l", "s", "n", "ñ"), texts)
        assertEquals(1, backspaces)
    }

    @Test
    fun `deleteSurroundingText and key backspace keep composing buffer in sync`() {
        val texts = mutableListOf<String>()
        var backspaces = 0
        val processor = RawImeInputProcessor(
            onTextInput = texts::add,
            onBackspace = { backspaces++ },
            onEnter = {}
        )

        processor.onSetComposingText("ab")
        processor.onKeyBackspace()
        processor.onCommitText("ac")

        assertEquals(listOf("ab", "c"), texts)
        assertEquals(1, backspaces)

        processor.onDeleteSurroundingText(2)
        assertEquals(3, backspaces)
    }
}
