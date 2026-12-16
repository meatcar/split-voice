package com.github.meatcar.splitvoice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.IBinder
import java.lang.reflect.InvocationTargetException

// NOTE: hidden IAudioService API; AudioServiceContractTest checks it on each emulator in the Instrumented workflow
@SuppressLint("PrivateApi")
class AudioServiceBackend : RouteTrial.Backend {
    private val api: Class<*> = Class.forName("android.media.IAudioService")
    private val audio: Any? = Class.forName("android.media.IAudioService\$Stub")
        .getMethod("asInterface", IBinder::class.java)
        .invoke(null, Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "audio"))
    private val voiceStrategy = voiceStrategy()

    // NOTE: strategy IDs come from the device audio policy; emulators use 0 or 15, not 1
    private fun voiceStrategy(): Int {
        val voice = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build()
        for (strategy in strategies()) {
            val type = strategy.javaClass
            if (type.getMethod("supportsAudioAttributes", AudioAttributes::class.java).invoke(strategy, voice) as Boolean) {
                return type.getMethod("getId").invoke(strategy) as Int
            }
        }
        throw IllegalStateException("No audio strategy serves voice chat on this phone.")
    }

    // NOTE: Android 17 adds filterInternal; true matches the public SDK
    private fun strategies(): List<Any> {
        val strategies = try {
            call("getAudioProductStrategies", arrayOf(Boolean::class.java), true)
        } catch (e: NoSuchMethodException) {
            call("getAudioProductStrategies", NONE)
        }
        return (strategies as List<*>).filterNotNull()
    }

    override fun mode() = call("getMode", NONE) as Int
    override fun sco() = call("isBluetoothScoOn", NONE) as Boolean

    override fun devices(): List<Device> =
        (AudioManager::class.java.getMethod("getDevicesStatic", Int::class.java)
            .invoke(null, AudioManager.GET_DEVICES_ALL) as Array<*>).map { Device.of(it as AudioDeviceInfo) }

    // NOTE: hidden getter; callers without MODIFY_AUDIO_ROUTING get empty names
    override fun voice(includeInputs: Boolean): RouteTrial.Voice {
        val recordings = (call("getActiveRecordingConfigurations", NONE) as List<*>)
            .filterIsInstance<AudioRecordingConfiguration>()
        val voice = recordings.filter { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION }
        val getter = AudioRecordingConfiguration::class.java.getMethod("getClientPackageName")
        val app = (voice + recordings).firstNotNullOfOrNull { (getter.invoke(it) as String?)?.ifEmpty { null } }
        val mic = voice.firstOrNull()?.let {
            RouteTrial.Use(listOfNotNull(it.audioDevice?.let(Device::of)), it.isClientSilenced)
        }
        return RouteTrial.Voice(app, mic, recordings.map {
            RouteTrial.Recording(it.clientAudioSource, if (includeInputs) it.audioDevice?.type else null, it.isClientSilenced)
        })
    }

    // NOTE: the headphones preference covers every voice chat player; callers without MODIFY_AUDIO_ROUTING get no devices
    override fun playing(): RouteTrial.Use? {
        val type = AudioPlaybackConfiguration::class.java
        val players = (call("getActivePlaybackConfigurations", NONE) as List<*>)
            .filterIsInstance<AudioPlaybackConfiguration>().filter {
                it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION &&
                    type.getMethod("getPlayerState").invoke(it) as Int == PLAYER_STATE_STARTED
            }
        if (players.isEmpty()) return null
        val devices = players.flatMap { player ->
            (type.getMethod("getAudioDeviceInfos").invoke(player) as List<*>).map { Device.of(it as AudioDeviceInfo) }
        }.distinct()
        return RouteTrial.Use(devices, players.all { type.getMethod("getMutedBy").invoke(it) as Int != 0 })
    }

    private fun call(method: String, types: Array<Class<*>>, vararg args: Any): Any? = try {
        api.getMethod(method, *types).invoke(audio, *args)
    } catch (e: InvocationTargetException) {
        throw IllegalStateException("AudioService rejected $method", e.cause)
    }

    override fun preferences(target: RouteTrial.Target): List<Device> =
        (call(if (target.preset != null) "getPreferredDevicesForCapturePreset" else "getPreferredDevicesForStrategy",
            TARGET, target.preset ?: voiceStrategy) as List<*>).filterNotNull().map { device ->
            val type = device.javaClass
            Device(0, type.getMethod("getRole").invoke(device) as Int == ROLE_INPUT,
                type.getMethod("getType").invoke(device) as Int,
                (type.getMethod("getAddress").invoke(device) as String?).orEmpty(), "")
        }

    override fun prefer(target: RouteTrial.Target, device: Device?) {
        val input = target.preset != null
        val id = target.preset ?: voiceStrategy
        val method: String
        val result: Int
        if (device == null) {
            if (preferences(target).isEmpty()) return
            method = if (input) "clearPreferredDevicesForCapturePreset" else "removePreferredDevicesForStrategy"
            result = call(method, TARGET, id) as Int
        } else {
            val attributes = Class.forName("android.media.AudioDeviceAttributes")
                .getConstructor(Int::class.java, Int::class.java, String::class.java)
                .newInstance(if (input) ROLE_INPUT else ROLE_OUTPUT, device.type, device.address)
            method = if (input) "setPreferredDevicesForCapturePreset" else "setPreferredDevicesForStrategy"
            result = call(method, TARGET_DEVICES, id, listOf(attributes)) as Int
        }
        check(result == 0) { "$method returned $result" }
    }

    private companion object {
        const val ROLE_INPUT = 1
        const val ROLE_OUTPUT = 2
        const val PLAYER_STATE_STARTED = 2
        val NONE = arrayOf<Class<*>>()
        val TARGET = arrayOf<Class<*>>(Int::class.java)
        val TARGET_DEVICES = arrayOf(Int::class.java, List::class.java)
    }
}
