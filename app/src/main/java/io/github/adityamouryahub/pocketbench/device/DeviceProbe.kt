package io.github.adityamouryahub.pocketbench.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import io.github.adityamouryahub.pocketbench.core.Clock
import io.github.adityamouryahub.pocketbench.core.Condition
import io.github.adityamouryahub.pocketbench.core.DeviceInfo
import io.github.adityamouryahub.pocketbench.core.HeadroomGate
import io.github.adityamouryahub.pocketbench.core.ProcStatus
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.ThermalReading
import io.github.adityamouryahub.pocketbench.core.ThermalSource
import java.io.File

/** A condition with what a person needs to act on it. */
data class Check(
    val condition: Condition,
    val title: String,
    val advice: String,
    /** Blocking checks must pass or be overridden. The others are only noted. */
    val blocking: Boolean,
)

/** Everything the app reads from the phone. No root and no special permissions. */
class DeviceProbe(private val context: Context, private val clock: Clock) : ThermalSource {
    private val power = context.getSystemService(PowerManager::class.java)
    private val activities = context.getSystemService(ActivityManager::class.java)
    private val headroom = HeadroomGate(clock) { power.getThermalHeadroom(0) }
    private val cores = Runtime.getRuntime().availableProcessors()
    private val clockFiles = List(cores) { File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }

    fun info(): DeviceInfo {
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        val soc =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it != Build.UNKNOWN }.joinToString(" ")
            } else {
                ""
            }
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            soc = soc.ifBlank { Build.HARDWARE },
            androidSdk = Build.VERSION.SDK_INT,
            cores = cores,
            ramBytes = memory.totalMem,
            // The engine's own rule: online cores minus two, between one and eight.
            threadsInferred = (cores - 2).coerceIn(1, 8),
        )
    }

    override fun read(): ThermalReading = ThermalReading(headroom.read(), power.currentThermalStatus, batteryTemperature())

    fun sample(): Record.Sample {
        val memory = runCatching { ProcStatus.parse(File("/proc/self/status").readText()) }.getOrNull()
        val thermal = read()
        return Record.Sample(
            atNanos = clock.nanos(),
            residentKb = memory?.residentKb,
            fileKb = memory?.fileKb,
            privateKb = memory?.privateKb,
            cpuMhz = clockFiles.map { file -> runCatching { (file.readText().trim().toInt() / 1000).takeIf { it > 0 } }.getOrNull() }.takeIf { all -> all.any { it != null } },
            headroom = thermal.headroom,
            thermalStatus = thermal.status,
            batteryTempC = thermal.batteryTempC,
        )
    }

    fun checks(modelBytes: Long?): List<Check> {
        val battery = batteryIntent()
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val level = battery?.let { 100 * it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) } ?: 0
        val thermal = read()
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        val airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val freeMb = context.filesDir.usableSpace / 1_000_000
        val cool = thermal.status == 0 && (thermal.headroom ?: 0f) < MAX_START_HEADROOM
        return listOf(
            Check(
                Condition("charging", !plugged, if (plugged) "plugged in" else "on battery"),
                "Unplugged", "Charging heats the phone. Unplug it, or use wireless debugging.", blocking = true,
            ),
            Check(
                Condition("battery", level >= MIN_BATTERY, "$level%"),
                "Battery at $level%", "Charge above $MIN_BATTERY%. Phones slow down when the battery is low.", blocking = true,
            ),
            Check(
                Condition("power_saver", !power.isPowerSaveMode, if (power.isPowerSaveMode) "on" else "off"),
                "Battery saver off", "Battery saver limits the processor. Turn it off.", blocking = true,
            ),
            Check(
                Condition("temperature", cool, "headroom ${thermal.headroom ?: "unknown"}, status ${thermal.status}"),
                "Phone is cool", "The phone is already warm. Let it rest for a few minutes.", blocking = true,
            ),
            Check(
                Condition("memory", modelBytes == null || memory.availMem > modelBytes * MEMORY_MARGIN, "${memory.availMem / 1_000_000} MB free"),
                "Enough free memory", "This model may not fit. Close other apps.", blocking = true,
            ),
            Check(
                Condition("storage", freeMb >= MIN_FREE_MB, "$freeMb MB free"),
                "Enough storage", "Free at least $MIN_FREE_MB MB.", blocking = true,
            ),
            Check(
                Condition("airplane_mode", airplane, if (airplane) "on" else "off"),
                "Airplane mode", "Recommended, so background traffic cannot disturb the run.", blocking = false,
            ),
        )
    }

    private fun batteryIntent(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun batteryTemperature(): Float? =
        batteryIntent()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { it / 10f }

    private companion object {
        const val MIN_BATTERY = 30
        const val MIN_FREE_MB = 200L
        const val MEMORY_MARGIN = 1.2
        const val MAX_START_HEADROOM = 0.75f
    }
}
