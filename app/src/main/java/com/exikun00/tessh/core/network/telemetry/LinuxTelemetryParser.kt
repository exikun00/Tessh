package com.exikun00.tessh.core.network.telemetry

import com.exikun00.tessh.domain.model.HostTelemetry
import kotlin.math.roundToInt

/**
 * Parses `/proc/stat` and `/proc/meminfo` output collected over SSH `exec` into [HostTelemetry].
 */
object LinuxTelemetryParser {

    const val MEM_DELIMITER = "---TESSH-MEM---"

    const val TELEMETRY_COMMAND: String =
        "sh -c 'head -n 1 /proc/stat; (sleep 0.25 2>/dev/null || sleep 1); head -n 1 /proc/stat; " +
            "echo \"$MEM_DELIMITER\"; " +
            "grep -E \"^(MemTotal|MemAvailable|MemFree|Buffers|Cached):\" /proc/meminfo'"

    const val SINGLE_SAMPLE_COMMAND: String =
        "sh -c 'head -n 1 /proc/stat; echo \"$MEM_DELIMITER\"; " +
            "grep -E \"^(MemTotal|MemAvailable|MemFree|Buffers|Cached):\" /proc/meminfo'"

    data class CpuSample(
        val total: Long,
        val idle: Long
    )

    fun parseCpuStatLine(line: String): CpuSample? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("cpu")) return null
        val parts = trimmed.split(WHITESPACE_REGEX)
        // Expected: cpu user nice system idle [iowait irq softirq steal ...]
        if (parts.size < 5) return null
        val values = parts.drop(1).mapNotNull { it.toLongOrNull() }
        if (values.size < 4) return null

        val idle = values[3] + (values.getOrNull(4) ?: 0L) // idle + iowait
        val total = values.sum()
        if (total <= 0L) return null
        return CpuSample(total = total, idle = idle)
    }

    fun computeCpuPercent(first: CpuSample, second: CpuSample): Int? {
        val totalDelta = second.total - first.total
        if (totalDelta <= 0L) return null
        val idleDelta = (second.idle - first.idle).coerceAtLeast(0L)
        val activeDelta = (totalDelta - idleDelta).coerceAtLeast(0L)
        return ((activeDelta.toDouble() / totalDelta.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)
    }

    fun parseMemInfo(memInfoOutput: String): Pair<Double, Double>? {
        val valuesKb = HashMap<String, Long>()
        for (rawLine in memInfoOutput.lineSequence()) {
            val colonIdx = rawLine.indexOf(':')
            if (colonIdx <= 0) continue
            val key = rawLine.substring(0, colonIdx).trim()
            val remainder = rawLine.substring(colonIdx + 1).trim()
            val valueToken = remainder.split(WHITESPACE_REGEX).firstOrNull() ?: continue
            val kb = valueToken.toLongOrNull() ?: continue
            valuesKb[key] = kb
        }

        val totalKb = valuesKb["MemTotal"] ?: return null
        if (totalKb <= 0L) return null

        val availableKb = valuesKb["MemAvailable"] ?: run {
            val free = valuesKb["MemFree"] ?: return null
            val buffers = valuesKb["Buffers"] ?: 0L
            val cached = valuesKb["Cached"] ?: 0L
            (free + buffers + cached).coerceAtMost(totalKb)
        }

        val usedKb = (totalKb - availableKb).coerceAtLeast(0L)
        val totalGb = totalKb.toDouble() / KIB_PER_GIB
        val usedGb = usedKb.toDouble() / KIB_PER_GIB
        return usedGb to totalGb
    }

    fun parseCombinedOutput(output: String): HostTelemetry {
        if (output.isBlank()) return HostTelemetry()

        val delimiterIndex = output.indexOf(MEM_DELIMITER)
        val statSection = if (delimiterIndex >= 0) output.substring(0, delimiterIndex) else output
        val memSection = if (delimiterIndex >= 0) {
            output.substring(delimiterIndex + MEM_DELIMITER.length)
        } else {
            ""
        }

        val cpuSamples = statSection
            .lineSequence()
            .mapNotNull { parseCpuStatLine(it) }
            .toList()

        val cpuPercent = if (cpuSamples.size >= 2) {
            computeCpuPercent(cpuSamples[0], cpuSamples[1])
        } else {
            null
        }

        val mem = if (memSection.isNotBlank()) parseMemInfo(memSection) else null

        return HostTelemetry(
            cpuPercent = cpuPercent,
            ramUsedGb = mem?.first,
            ramTotalGb = mem?.second
        )
    }

    /**
     * Parses a zero-sleep single `/proc/stat` + `/proc/meminfo` snapshot using [previousCpuSample]
     * to compute CPU percentage across polling intervals without remote `sleep`.
     */
    fun parseSingleSampleOutput(
        output: String,
        previousCpuSample: CpuSample?
    ): Pair<HostTelemetry, CpuSample?> {
        if (output.isBlank()) return HostTelemetry() to previousCpuSample

        val delimiterIndex = output.indexOf(MEM_DELIMITER)
        val statSection = if (delimiterIndex >= 0) output.substring(0, delimiterIndex) else output
        val memSection = if (delimiterIndex >= 0) {
            output.substring(delimiterIndex + MEM_DELIMITER.length)
        } else {
            ""
        }

        val cpuSamples = statSection
            .lineSequence()
            .mapNotNull { parseCpuStatLine(it) }
            .toList()

        val latestSample = cpuSamples.lastOrNull()
        val cpuPercent = when {
            cpuSamples.size >= 2 -> computeCpuPercent(cpuSamples[0], cpuSamples.last())
            latestSample != null && previousCpuSample != null ->
                computeCpuPercent(previousCpuSample, latestSample)
            else -> null
        }

        val mem = if (memSection.isNotBlank()) parseMemInfo(memSection) else null

        return HostTelemetry(
            cpuPercent = cpuPercent,
            ramUsedGb = mem?.first,
            ramTotalGb = mem?.second
        ) to (latestSample ?: previousCpuSample)
    }

    fun extractLatestCpuSample(output: String): CpuSample? {
        if (output.isBlank()) return null
        val delimiterIndex = output.indexOf(MEM_DELIMITER)
        val statSection = if (delimiterIndex >= 0) output.substring(0, delimiterIndex) else output
        return statSection.lineSequence().mapNotNull { parseCpuStatLine(it) }.lastOrNull()
    }

    private const val KIB_PER_GIB = 1024.0 * 1024.0
    private val WHITESPACE_REGEX = Regex("\\s+")
}
