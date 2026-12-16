package com.github.meatcar.splitvoice

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder.AudioSource
import android.os.Build
import rikka.shizuku.Shizuku
import java.util.Locale

// NOTE: bug-report summary; must never include device addresses, names or identifiers
object Diagnostics {
    private val TYPES = mapOf(
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE to "built-in earpiece",
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "built-in speaker",
        AudioDeviceInfo.TYPE_WIRED_HEADSET to "wired headset",
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES to "wired headphones",
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "bluetooth SCO",
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to "bluetooth A2DP",
        AudioDeviceInfo.TYPE_USB_DEVICE to "USB device",
        AudioDeviceInfo.TYPE_USB_ACCESSORY to "USB accessory",
        AudioDeviceInfo.TYPE_USB_HEADSET to "USB headset",
        AudioDeviceInfo.TYPE_BUILTIN_MIC to "built-in mic",
        AudioDeviceInfo.TYPE_HEARING_AID to "hearing aid",
        AudioDeviceInfo.TYPE_BLE_HEADSET to "LE headset",
        AudioDeviceInfo.TYPE_BLE_SPEAKER to "LE speaker",
        AudioDeviceInfo.TYPE_BLE_BROADCAST to "LE broadcast",
    )

    private val MODES = mapOf(
        AudioManager.MODE_NORMAL to "MODE_NORMAL",
        AudioManager.MODE_RINGTONE to "MODE_RINGTONE",
        AudioManager.MODE_IN_CALL to "MODE_IN_CALL",
        AudioManager.MODE_IN_COMMUNICATION to "MODE_IN_COMMUNICATION",
        AudioManager.MODE_CALL_SCREENING to "MODE_CALL_SCREENING",
        AudioManager.MODE_CALL_REDIRECT to "MODE_CALL_REDIRECT",
        AudioManager.MODE_COMMUNICATION_REDIRECT to "MODE_COMMUNICATION_REDIRECT",
    )

    private val SOURCES = mapOf(
        AudioSource.DEFAULT to "DEFAULT",
        AudioSource.MIC to "MIC",
        AudioSource.VOICE_UPLINK to "VOICE_UPLINK",
        AudioSource.VOICE_DOWNLINK to "VOICE_DOWNLINK",
        AudioSource.VOICE_CALL to "VOICE_CALL",
        AudioSource.CAMCORDER to "CAMCORDER",
        AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
        AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
        AudioSource.REMOTE_SUBMIX to "REMOTE_SUBMIX",
        AudioSource.UNPROCESSED to "UNPROCESSED",
        AudioSource.VOICE_PERFORMANCE to "VOICE_PERFORMANCE",
    )

    fun recording(input: RouteTrial.Recording): String {
        val source = SOURCES[input.source] ?: "source ${input.source}"
        val device = input.type?.let(::type) ?: "unknown input"
        return "$source, $device" + if (input.silenced) ", silenced" else ", not silenced"
    }

    fun report(context: Context, routes: RouteController): String = buildString {
        fun add(name: String, value: String) = append(name).append(": ").append(value).append('\n')
        append("Split Voice diagnostics\n")
        add("App", version(context))
        add("Android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        add("Phone", "${Build.MANUFACTURER} ${Build.MODEL}")
        add("Build", Build.DISPLAY)
        add("Shizuku", shizuku())
        add("State", "${routes.headline()}: ${routes.message().orEmpty()}")
        add("Recovery pending", routes.pending().toString())
        val state = routes.state()
        if (state !is RouteController.State.Inspected) {
            add("Routes", "not inspected")
        } else {
            val status = state.status
            add("Audio mode", MODES[status.mode] ?: "mode ${status.mode}")
            add("Recording sources", status.sources.joinToString { SOURCES[it] ?: "source $it" }.ifEmpty { "none" })
            add("Voice chat", (state is RouteController.State.Call).toString())
            add("Voice app", if (status.app == null) "unknown" else "detected")
            add("Using", routes.label(status.choice) + if (status.picked) " (this call)" else "")
            add("Mic", side(status.mic))
            if (status.presets.isNotEmpty()) {
                for ((target, preference) in status.presets) {
                    add(SOURCES.getValue(checkNotNull(target.preset)), preference?.let(::side) ?: "unavailable")
                }
                add("Last recording", status.lastRecording ?: "none observed")
            }
            add("Headphones", side(status.headphones))
            add("Refused", types(status.refused))
            add("Inputs", types(status.devices.filter { it.input }))
            add("Outputs", types(status.devices.filter { !it.input }))
        }
    }

    private fun side(side: RouteController.Side): String {
        val actual = types(side.actual)
        val wanted = side.wanted
        return when {
            side.foreign -> "another app chose $actual"
            wanted == null -> "Android's choice" + if (side.actual.isEmpty()) "" else ", set to $actual"
            !RouteTrial.holds(side.actual, wanted) -> "not kept: " + type(wanted.type)
            side.split() -> "set to " + type(wanted.type)
            else -> "set to " + type(wanted.type) + ", call uses " + types(side.use?.devices.orEmpty())
        }
    }

    fun type(value: Int): String = TYPES[value] ?: "type $value"

    fun types(devices: List<Device>): String =
        if (devices.isEmpty()) "none" else devices.joinToString(", ") { type(it.type) }

    private fun version(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    } catch (e: PackageManager.NameNotFoundException) {
        "unknown"
    }

    private fun shizuku(): String = try {
        if (!Shizuku.pingBinder()) "not running"
        else String.format(Locale.ROOT, "running, version %d, uid %d, permission %s", Shizuku.getVersion(),
            Shizuku.getUid(),
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) "granted" else "not granted")
    } catch (e: Exception) {
        "unreadable (${e.javaClass.simpleName})"
    }
}
