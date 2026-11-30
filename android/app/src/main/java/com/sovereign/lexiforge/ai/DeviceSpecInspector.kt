package com.sovereign.lexiforge.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File
import kotlin.math.roundToInt

data class DeviceSpec(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val freeStorageMb: Long,
    val abis: List<String>,
    val cpuCores: Int,
    val cpuFeatures: List<String>,
    val tier: GgufTier,
) {
    val recommendedNctx: Int get() = tier.nCtx
    val safeThreads: Int get() = DeviceSpecInspector.safeThreadsFor(cpuCores)
}

/** Reads real memory, storage and CPU data and maps it to a GGUF tier. */
class DeviceSpecInspector(private val context: Context) {
    fun inspect(): DeviceSpec {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val stats = StatFs(context.filesDir.path)
        val cpuInfo = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
        val features = buildList {
            if (cpuInfo.contains("asimddp", ignoreCase = true)) add("asimddp")
            if (cpuInfo.contains("fphp", ignoreCase = true)) add("fphp")
        }
        val totalMb = memory.totalMem / MB
        return DeviceSpec(
            totalRamMb = totalMb,
            availableRamMb = memory.availMem / MB,
            freeStorageMb = (stats.availableBytes / MB),
            abis = Build.SUPPORTED_ABIS.toList(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            cpuFeatures = features,
            tier = tierForRamMb(totalMb),
        )
    }

    companion object {
        private const val MB = 1024L * 1024L

        /** Pure tier mapping so it can be unit-tested without an Android device. */
        fun tierForRamMb(totalRamMb: Long): GgufTier = when {
            totalRamMb <= 4096L -> GgufTier.LITE
            totalRamMb <= 7168L -> GgufTier.BALANCED
            else -> GgufTier.PRO
        }

        fun safeThreadsFor(cores: Int): Int = (cores / 2).coerceIn(2, 4)

        fun freeStorageMb(path: File): Long = StatFs(path.path).availableBytes / MB

        fun formatMb(mb: Long): String = if (mb >= 1024) {
            "${(mb / 1024f).roundToInt()} GB"
        } else {
            "$mb MB"
        }
    }
}
