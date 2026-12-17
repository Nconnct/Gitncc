package com.example.ai

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufInspectionResult(
    val isValidGguf: Boolean,
    val version: Int = 0,
    val tensorCount: Long = 0L,
    val metadataCount: Long = 0L,
    val architecture: String = "unknown",
    val modelName: String = "",
    val quantization: String = "unknown",
    val contextLength: Int = 4096,
    val fileSizeBytes: Long = 0L,
)

data class DeviceMemorySummary(
    val totalRamMb: Long,
    val availableRamMb: Long,
) {
    val totalRamGb: Double get() = totalRamMb / 1024.0
    val availableRamGb: Double get() = availableRamMb / 1024.0
}

/**
 * Inspects real GGUF binary headers (magic bytes, version, tensor/KV counts, and metadata)
 * and evaluates Android device RAM headroom for local model guidance.
 */
object GgufParser {

    fun inspectFile(file: File): GgufInspectionResult {
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return GgufInspectionResult(isValidGguf = false, fileSizeBytes = file.length())
        }

        val quantHint = inferQuantFromFilename(file.name)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(24)
                raf.readFully(header)
                val magic = String(header, 0, 4, Charsets.US_ASCII)
                if (magic != "GGUF") {
                    return GgufInspectionResult(
                        isValidGguf = false,
                        quantization = quantHint,
                        fileSizeBytes = file.length(),
                    )
                }

                val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                buf.position(4)
                val version = buf.int
                val tensorCount = buf.long
                val kvCount = buf.long

                var arch = "unknown"
                var modelName = ""
                var contextLength = 4096

                val maxKvToScan = minOf(kvCount, 48L).toInt()
                for (i in 0 until maxKvToScan) {
                    if (raf.filePointer + 12 >= raf.length()) break
                    val key = readGgufString(raf) ?: break
                    val valueType = readUInt32LE(raf)
                    when (valueType) {
                        8 -> { // GGUF_TYPE_STRING
                            val strVal = readGgufString(raf) ?: break
                            if (key == "general.architecture") arch = strVal
                            if (key == "general.name") modelName = strVal
                        }
                        4 -> { // UINT32
                            val v = readUInt32LE(raf)
                            if (key.endsWith(".context_length")) contextLength = v
                        }
                        5 -> { // INT32
                            val v = readUInt32LE(raf)
                            if (key.endsWith(".context_length")) contextLength = v
                        }
                        0, 1, 7 -> raf.skipBytes(1) // UINT8, INT8, BOOL
                        2, 3 -> raf.skipBytes(2) // UINT16, INT16
                        6 -> raf.skipBytes(4) // FLOAT32
                        10, 11, 12 -> raf.skipBytes(8) // UINT64, INT64, FLOAT64
                        else -> break // Stop cleanly on array/complex nested values
                    }
                }

                GgufInspectionResult(
                    isValidGguf = version in 1..4,
                    version = version,
                    tensorCount = tensorCount,
                    metadataCount = kvCount,
                    architecture = arch,
                    modelName = modelName.ifBlank { file.nameWithoutExtension },
                    quantization = quantHint,
                    contextLength = contextLength.coerceIn(512, 131072),
                    fileSizeBytes = file.length(),
                )
            }
        }.getOrElse {
            GgufInspectionResult(
                isValidGguf = false,
                quantization = quantHint,
                fileSizeBytes = file.length(),
            )
        }
    }

    fun getDeviceMemory(context: Context): DeviceMemorySummary {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalMb = (info.totalMem / (1024L * 1024L)).coerceAtLeast(1024L)
        val availMb = (info.availMem / (1024L * 1024L)).coerceAtLeast(512L)
        return DeviceMemorySummary(totalRamMb = totalMb, availableRamMb = availMb)
    }

    fun evaluateMemoryGuidance(modelSizeBytes: Long, memory: DeviceMemorySummary): String {
        val modelMb = modelSizeBytes / (1024L * 1024L)
        val estimatedFootprintMb = (modelMb * 1.25).toLong()
        return when {
            estimatedFootprintMb > memory.availableRamMb ->
                "High memory risk: ~${estimatedFootprintMb} MB needed vs ${memory.availableRamMb} MB currently free. Choose a smaller quantization (Q4_K_M / 1B-3B)."
            estimatedFootprintMb > (memory.totalRamMb * 0.55).toLong() ->
                "Moderate load: uses ~${estimatedFootprintMb} MB of ${memory.totalRamMb} MB total RAM. Close heavy background apps before running."
            else ->
                "Good fit: ~${estimatedFootprintMb} MB estimated footprint within ${memory.availableRamMb} MB available RAM."
        }
    }

    private fun inferQuantFromFilename(name: String): String {
        val upper = name.uppercase()
        val known = listOf("Q2_K", "Q3_K_M", "Q4_0", "Q4_K_S", "Q4_K_M", "Q5_K_M", "Q6_K", "Q8_0", "F16")
        return known.firstOrNull { upper.contains(it) } ?: "GGUF"
    }

    private fun readUInt32LE(raf: RandomAccessFile): Int {
        val b = ByteArray(4)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readUInt64LE(raf: RandomAccessFile): Long {
        val b = ByteArray(8)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readGgufString(raf: RandomAccessFile): String? {
        val len = readUInt64LE(raf)
        if (len < 0L || len > 4096L || raf.filePointer + len > raf.length()) return null
        val bytes = ByteArray(len.toInt())
        raf.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
