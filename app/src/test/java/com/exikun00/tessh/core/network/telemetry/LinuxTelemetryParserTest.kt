package com.exikun00.tessh.core.network.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxTelemetryParserTest {

    @Test
    fun `parses proc stat delta into accurate CPU percentage`() {
        val sample1 = LinuxTelemetryParser.parseCpuStatLine("cpu  1000 0 500 8500 0 0 0 0 0 0")
        val sample2 = LinuxTelemetryParser.parseCpuStatLine("cpu  1200 0 600 9200 0 0 0 0 0 0")
        assertNotNull(sample1)
        assertNotNull(sample2)

        // totalDelta = (1200+600+9200) - (1000+500+8500) = 11000 - 10000 = 1000
        // idleDelta = 9200 - 8500 = 700 -> active = 300 -> 30%
        val cpu = LinuxTelemetryParser.computeCpuPercent(sample1!!, sample2!!)
        assertEquals(30, cpu)
    }

    @Test
    fun `returns null CPU percent when total delta is zero`() {
        val s1 = LinuxTelemetryParser.parseCpuStatLine("cpu  100 0 50 850 0 0 0 0")!!
        val s2 = LinuxTelemetryParser.parseCpuStatLine("cpu  100 0 50 850 0 0 0 0")!!
        assertNull(LinuxTelemetryParser.computeCpuPercent(s1, s2))
    }

    @Test
    fun `parses proc meminfo using MemAvailable`() {
        val memInfo = """
            MemTotal:       16777216 kB
            MemFree:         2097152 kB
            MemAvailable:   10485760 kB
            Buffers:          524288 kB
            Cached:          6291456 kB
        """.trimIndent()

        val result = LinuxTelemetryParser.parseMemInfo(memInfo)
        assertNotNull(result)
        val (usedGb, totalGb) = result!!
        // Total = 16 GiB, Available = 10 GiB -> Used = 6 GiB
        assertEquals(16.0, totalGb, 0.01)
        assertEquals(6.0, usedGb, 0.01)
    }

    @Test
    fun `parses proc meminfo fallback when MemAvailable is absent`() {
        val memInfo = """
            MemTotal:        8388608 kB
            MemFree:         1048576 kB
            Buffers:         1048576 kB
            Cached:          2097152 kB
        """.trimIndent()

        val result = LinuxTelemetryParser.parseMemInfo(memInfo)
        assertNotNull(result)
        val (usedGb, totalGb) = result!!
        // Total = 8 GiB, Free+Buf+Cache = 4 GiB -> Used = 4 GiB
        assertEquals(8.0, totalGb, 0.01)
        assertEquals(4.0, usedGb, 0.01)
    }

    @Test
    fun `parses combined ssh telemetry command output`() {
        val combined = """
            cpu  2000 0 1000 7000 0 0 0 0 0 0
            cpu  2400 0 1100 7500 0 0 0 0 0 0
            ${LinuxTelemetryParser.MEM_DELIMITER}
            MemTotal:        4194304 kB
            MemAvailable:    2097152 kB
        """.trimIndent()

        val telemetry = LinuxTelemetryParser.parseCombinedOutput(combined)
        assertTrue(telemetry.hasMetrics)
        // totalDelta = 1000, idleDelta = 500 -> 50%
        assertEquals(50, telemetry.cpuPercent)
        assertEquals(2.0, telemetry.ramUsedGb!!, 0.01)
        assertEquals(4.0, telemetry.ramTotalGb!!, 0.01)
    }

    @Test
    fun `degrades cleanly to null metrics on non-Linux or empty output`() {
        val empty = LinuxTelemetryParser.parseCombinedOutput("")
        assertFalse(empty.hasMetrics)
        assertNull(empty.cpuPercent)
        assertNull(empty.ramUsedGb)
        assertNull(empty.ramTotalGb)

        val windowsErr = LinuxTelemetryParser.parseCombinedOutput("'head' is not recognized as an internal command")
        assertFalse(windowsErr.hasMetrics)
        assertNull(windowsErr.cpuPercent)
        assertNull(windowsErr.ramUsedGb)
    }

    @Test
    fun `parses zero-sleep single sample output using previous CPU sample delta`() {
        val firstRaw = """
            cpu  1000 0 500 8500 0 0 0 0 0 0
            ${LinuxTelemetryParser.MEM_DELIMITER}
            MemTotal:        8388608 kB
            MemAvailable:    4194304 kB
        """.trimIndent()

        val (firstTelemetry, sample1) = LinuxTelemetryParser.parseSingleSampleOutput(firstRaw, null)
        assertNotNull(sample1)
        assertNull(firstTelemetry.cpuPercent) // First single sample has no prior baseline yet
        assertEquals(4.0, firstTelemetry.ramUsedGb!!, 0.01)
        assertEquals(8.0, firstTelemetry.ramTotalGb!!, 0.01)

        val secondRaw = """
            cpu  1200 0 600 9200 0 0 0 0 0 0
            ${LinuxTelemetryParser.MEM_DELIMITER}
            MemTotal:        8388608 kB
            MemAvailable:    3145728 kB
        """.trimIndent()

        val (secondTelemetry, sample2) = LinuxTelemetryParser.parseSingleSampleOutput(secondRaw, sample1)
        assertNotNull(sample2)
        assertEquals(30, secondTelemetry.cpuPercent)
        assertEquals(5.0, secondTelemetry.ramUsedGb!!, 0.01)
        assertEquals(8.0, secondTelemetry.ramTotalGb!!, 0.01)

        assertTrue(LinuxTelemetryParser.TELEMETRY_COMMAND.startsWith("sh -c "))
        assertTrue(LinuxTelemetryParser.SINGLE_SAMPLE_COMMAND.startsWith("sh -c "))
    }
}
