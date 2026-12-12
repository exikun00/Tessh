package com.exikun00.tessh.core.network.wol

import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshException
import com.exikun00.tessh.domain.model.TesshResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WolEngineImplTest {

    private val engine = WolEngineImpl()

    @Test
    fun `validates colon and dash MAC formats and rejects malformed inputs`() {
        assertTrue(engine.validateMacAddress("AA:BB:CC:11:22:33"))
        assertTrue(engine.validateMacAddress("aa-bb-cc-11-22-33"))
        assertTrue(engine.validateMacAddress("  00:1A:2b:3C:4d:5E  "))

        assertFalse(engine.validateMacAddress(""))
        assertFalse(engine.validateMacAddress("AA:BB:CC-11:22:33")) // mixed separators
        assertFalse(engine.validateMacAddress("AA:BB:CC:11:22"))    // too short
        assertFalse(engine.validateMacAddress("AA:BB:CC:11:22:33:44")) // too long
        assertFalse(engine.validateMacAddress("GG:BB:CC:11:22:33")) // invalid hex
        assertFalse(engine.validateMacAddress("AABBCC112233"))      // missing separators
    }

    @Test
    fun `builds exact 102 byte magic packet with 6x 0xFF and 16x MAC`() {
        val packet = engine.buildMagicPacket("AA:BB:CC:11:22:33")
        assertEquals(102, packet.size)

        // First 6 bytes are 0xFF
        for (i in 0 until 6) {
            assertEquals(0xFF.toByte(), packet[i])
        }

        val expectedMac = byteArrayOf(
            0xAA.toByte(),
            0xBB.toByte(),
            0xCC.toByte(),
            0x11.toByte(),
            0x22.toByte(),
            0x33.toByte()
        )
        for (rep in 0 until 16) {
            val offset = 6 + rep * 6
            val slice = packet.copyOfRange(offset, offset + 6)
            assertArrayEquals("Mismatch at repetition $rep", expectedMac, slice)
        }
    }

    @Test
    fun `builds identical magic packet for dash-separated lowercase MAC`() {
        val colonPacket = engine.buildMagicPacket("AA:BB:CC:11:22:33")
        val dashPacket = engine.buildMagicPacket("aa-bb-cc-11-22-33")
        assertArrayEquals(colonPacket, dashPacket)
    }

    @Test
    fun `buildMagicPacket throws InvalidMacAddress on invalid MAC`() {
        try {
            engine.buildMagicPacket("invalid-mac")
            fail("Expected TesshException(InvalidMacAddress)")
        } catch (e: TesshException) {
            assertEquals(TesshError.InvalidMacAddress, e.error)
        }
    }

    @Test
    fun `sendWakeOnLan returns Failure InvalidMacAddress without opening socket`() = runTest {
        val result = engine.sendWakeOnLan("ZZ:ZZ:ZZ:00:00:00", port = 9)
        assertTrue(result is TesshResult.Failure)
        assertEquals(TesshError.InvalidMacAddress, result.errorOrNull())
    }
}
