package com.exikun00.tessh.core.network.ssh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class SshChunkedInputTest {

    @Test
    fun `empty input produces no chunks`() {
        assertTrue(chunkInputBytes(ByteArray(0)).isEmpty())
    }

    @Test
    fun `input smaller than or equal to chunk size produces single exact chunk`() {
        val small = "hello terminal".toByteArray(Charsets.UTF_8)
        val smallChunks = chunkInputBytes(small, chunkSize = 512)
        assertEquals(1, smallChunks.size)
        assertArrayEquals(small, smallChunks.single())

        val exact = ByteArray(512) { (it % 127).toByte() }
        val exactChunks = chunkInputBytes(exact, chunkSize = 512)
        assertEquals(1, exactChunks.size)
        assertArrayEquals(exact, exactChunks.single())
    }

    @Test
    fun `large multiline bracketed paste over 4KB preserves every byte in order across 512 byte chunks`() {
        val promptBody = buildString {
            for (i in 1..200) {
                append("Línea $i: Prompt extenso con acentos áéíóú ñ y código `kubectl get pods -A`\n")
            }
        }
        val payload = ("\u001B[200~$promptBody\u001B[201~").toByteArray(Charsets.UTF_8)
        assertTrue("Expected payload > 4096 bytes, got ${payload.size}", payload.size > 4096)

        val chunks = chunkInputBytes(payload, chunkSize = 512)
        val expectedChunkCount = (payload.size + 511) / 512
        assertEquals(expectedChunkCount, chunks.size)
        assertTrue(chunks.all { it.size in 1..512 })
        for (i in 0 until chunks.lastIndex) {
            assertEquals(512, chunks[i].size)
        }

        val reassembled = ByteArrayOutputStream(payload.size)
        chunks.forEach { reassembled.write(it) }
        assertArrayEquals(payload, reassembled.toByteArray())
        assertEquals("\u001B[200~$promptBody\u001B[201~", reassembled.toString(Charsets.UTF_8.name()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non-positive chunk size throws IllegalArgumentException`() {
        chunkInputBytes(byteArrayOf(1, 2, 3), chunkSize = 0)
    }
}
