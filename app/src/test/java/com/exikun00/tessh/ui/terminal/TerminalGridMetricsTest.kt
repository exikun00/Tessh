package com.exikun00.tessh.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalGridMetricsTest {

    @Test
    fun `returns null when viewport dimensions are zero or negative`() {
        assertNull(
            computeTerminalGridDimensions(
                viewportWidthPx = 0,
                viewportHeightPx = 1200,
                horizontalPaddingTotalPx = 72f,
                verticalPaddingTotalPx = 60f,
                charWidthPx = 20f,
                lineHeightPx = 40f
            )
        )
        assertNull(
            computeTerminalGridDimensions(
                viewportWidthPx = 1080,
                viewportHeightPx = -10,
                horizontalPaddingTotalPx = 72f,
                verticalPaddingTotalPx = 60f,
                charWidthPx = 20f,
                lineHeightPx = 40f
            )
        )
    }

    @Test
    fun `computes deterministic cols and rows for phone portrait viewport`() {
        val grid = computeTerminalGridDimensions(
            viewportWidthPx = 1080,
            viewportHeightPx = 1560,
            horizontalPaddingTotalPx = 72f,
            verticalPaddingTotalPx = 60f,
            charWidthPx = 21.5f,
            lineHeightPx = 48.0f
        )

        assertNotNull(grid)
        assertEquals(1008, grid!!.usableWidthPx)
        assertEquals(1500, grid.usableHeightPx)
        assertEquals(46, grid.cols)
        assertEquals(31, grid.rows)
    }

    @Test
    fun `clamps cols and rows to valid PTY bounds`() {
        val tiny = computeTerminalGridDimensions(
            viewportWidthPx = 120,
            viewportHeightPx = 120,
            horizontalPaddingTotalPx = 24f,
            verticalPaddingTotalPx = 20f,
            charWidthPx = 30f,
            lineHeightPx = 50f
        )
        assertNotNull(tiny)
        assertEquals(20, tiny!!.cols)
        assertEquals(6, tiny.rows)

        val huge = computeTerminalGridDimensions(
            viewportWidthPx = 8000,
            viewportHeightPx = 8000,
            horizontalPaddingTotalPx = 0f,
            verticalPaddingTotalPx = 0f,
            charWidthPx = 5f,
            lineHeightPx = 10f
        )
        assertNotNull(huge)
        assertEquals(300, huge!!.cols)
        assertEquals(120, huge.rows)
    }

    @Test
    fun `guards against non-positive cell metrics without throwing or overflowing`() {
        val grid = computeTerminalGridDimensions(
            viewportWidthPx = 1080,
            viewportHeightPx = 1500,
            horizontalPaddingTotalPx = 72f,
            verticalPaddingTotalPx = 60f,
            charWidthPx = 0f,
            lineHeightPx = -4f
        )

        assertNotNull(grid)
        assertEquals(300, grid!!.cols)
        assertEquals(120, grid.rows)
    }
}
