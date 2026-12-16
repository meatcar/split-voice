package com.github.meatcar.splitvoice

import android.media.AudioDeviceInfo

object Routing {
    data class Plan(val mic: Device?, val headphones: Device?) {
        fun side(input: Boolean) = if (input) mic else headphones

        companion object {
            @JvmField val NONE = Plan(null, null)
        }
    }

    // NOTE: Android uses every preferred device at once, or none; so pick exactly one per side
    @JvmStatic fun plan(choice: String, profile: Profile?, connected: List<Device>, refused: Set<String>): Plan = when {
        choice == Settings.AUTO -> automatic(connected, refused)
        profile == null -> Plan.NONE
        else -> Plan(first(profile.mics, connected, refused), first(profile.headphones, connected, refused))
    }

    private fun automatic(connected: List<Device>, refused: Set<String>): Plan {
        val mic = newest(connected, refused, true, Device.EXTERNAL_MICS) ?: return Plan.NONE
        return Plan(mic, newest(connected, refused, false, Device.HEADPHONES))
    }

    private val bluetooth = setOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID)

    fun hasBluetooth(connected: List<Device>) = connected.any { !it.input && it.type in bluetooth }

    fun recordings(connected: List<Device>, call: Boolean, refused: Set<String>): Plan {
        if (!hasBluetooth(connected)) return Plan.NONE
        val mic = newest(connected, refused, true, Device.EXTERNAL_MICS) ?: return Plan.NONE
        val headphones = if (call) newest(connected, refused, false, bluetooth intersect Device.HEADPHONES) else null
        return Plan(mic, headphones)
    }

    private fun newest(connected: List<Device>, refused: Set<String>, input: Boolean, types: Set<Int>) =
        connected.filter { it.input == input && it.type in types && it.key() !in refused }.maxByOrNull { it.id }

    private fun first(wanted: List<Device>, connected: List<Device>, refused: Set<String>) = wanted
        .filter { it.key() !in refused }
        .firstNotNullOfOrNull { candidate -> connected.firstOrNull { it.key() == candidate.key() } }
}
