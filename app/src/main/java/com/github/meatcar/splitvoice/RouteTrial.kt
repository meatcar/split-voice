package com.github.meatcar.splitvoice

import android.media.AudioManager
import android.media.MediaRecorder.AudioSource
import android.os.Bundle

object RouteTrial {
    enum class Target(val key: String, val preset: Int?) {
        VOICE("input", AudioSource.VOICE_COMMUNICATION),
        OUTPUT("output", null),
        MIC("mic", AudioSource.MIC),
        RECOGNITION("recognition", AudioSource.VOICE_RECOGNITION),
        CAMERA("camera", AudioSource.CAMCORDER),
        RAW("raw", AudioSource.UNPROCESSED),
        PERFORMANCE("performance", AudioSource.VOICE_PERFORMANCE);

        val extra get() = this != VOICE && this != OUTPUT
    }

    interface Backend {
        @Throws(Exception::class) fun mode(): Int
        @Throws(Exception::class) fun sco(): Boolean
        @Throws(Exception::class) fun devices(): List<Device>
        @Throws(Exception::class) fun voice(includeInputs: Boolean): Voice
        @Throws(Exception::class) fun playing(): Use?
        @Throws(Exception::class) fun preferences(target: Target): List<Device>
        @Throws(Exception::class) fun prefer(target: Target, device: Device?)
    }

    @JvmRecord
    data class Side(val owned: Device?, val actual: List<Device>, val foreign: Boolean, val refused: Boolean)

    /** The devices voice chat records from or plays to now, and whether Android silences or mutes it. */
    @JvmRecord
    data class Use(val devices: List<Device>, val muted: Boolean) {
        fun toBundle(): Bundle = Bundle().apply {
            putParcelableArrayList("devices", Device.bundles(devices))
            putBoolean("muted", muted)
        }

        companion object {
            @JvmStatic fun fromBundle(bundle: Bundle?): Use? =
                bundle?.let { Use(Device.fromBundles(it, "devices"), it.getBoolean("muted")) }
        }
    }

    @JvmRecord
    data class Recording(val source: Int, val type: Int?, val silenced: Boolean)

    @JvmRecord
    data class Voice(val app: String?, val mic: Use?, val recordings: List<Recording>)

    @JvmStatic fun inspect(backend: Backend, result: Bundle, recordings: Boolean) {
        result.putParcelableArrayList("devices", Device.bundles(backend.devices()))
        for (target in Target.entries) {
            if (target.extra && !recordings) continue
            try {
                result.putParcelableArrayList(target.key, Device.bundles(backend.preferences(target)))
            } catch (unsupported: IllegalStateException) {
                if (!target.extra) throw unsupported
                // NOTE: omit unreadable presets so the controller keeps their recovery records.
            }
        }
        val mode = backend.mode()
        result.putInt("mode", mode)
        result.putBoolean("sco", backend.sco())
        val voice = backend.voice(recordings)
        result.putString("app", voice.app)
        result.putIntegerArrayList("sources", voice.recordings.mapTo(ArrayList()) { it.source })
        if (recordings && voice.recordings.isNotEmpty()) {
            result.putString("recording", voice.recordings.joinToString("; ", transform = Diagnostics::recording))
        }
        if (mode != AudioManager.MODE_IN_COMMUNICATION) return
        result.putBundle("inputUse", voice.mic?.toBundle())
        try {
            result.putBundle("outputUse", backend.playing()?.toBundle())
        } catch (unknown: Exception) {
            // NOTE: call activity is for display only; routing must go on when a phone hides it
            result.putBoolean("outputUnknown", true)
        }
    }

    @JvmStatic fun route(backend: Backend, request: Bundle, result: Bundle) {
        val connected = if (request.getBoolean("recordings")) backend.devices() else null
        for (target in Target.entries) {
            val side = target.key
            if (!request.containsKey(side + "Expected")) continue
            val wanted = Device.fromBundle(request.getBundle(side + "Wanted"))
            val outcome = try {
                route(backend, target, Device.fromBundles(request, side + "Expected"), wanted, connected)
            } catch (unsupported: IllegalStateException) {
                if (!target.extra) throw unsupported
                continue
            }
            result.putBundle(side + "Owned", outcome.owned?.toBundle())
            result.putParcelableArrayList(side, Device.bundles(outcome.actual))
            result.putBoolean(side + "Foreign", outcome.foreign)
            result.putBoolean(side + "Refused", outcome.refused)
        }
    }

    // NOTE: compare-and-set; a preference that is neither ours nor empty belongs to another app
    @JvmStatic @JvmOverloads fun route(backend: Backend, route: Target, expected: List<Device>, wanted: Device?,
                                       recordingDevices: List<Device>? = null): Side {
        val target = wanted?.takeIf {
            when {
                recordingDevices == null -> !route.extra && backend.mode() == AudioManager.MODE_IN_COMMUNICATION
                !Routing.hasBluetooth(recordingDevices) || recordingDevices.none(it::sameEndpoint) -> false
                route == Target.OUTPUT -> backend.mode() == AudioManager.MODE_IN_COMMUNICATION &&
                    recordingDevices.any { device -> device.input && device.type in Device.EXTERNAL_MICS }
                else -> it.input && it.type in Device.EXTERNAL_MICS
            }
        }
        val current = backend.preferences(route)
        val ours = expected.any { holds(current, it) }
        if (holds(current, target)) return Side(if (ours) target else null, current, foreign = false, refused = false)
        if (current.isNotEmpty() && !ours) return Side(null, current, foreign = true, refused = false)
        try {
            backend.prefer(route, target)
        } catch (refused: IllegalStateException) {
            // NOTE: audio policy rejects some devices outright; the readback below decides
        }
        val after = backend.preferences(route)
        val owned = after.singleOrNull()?.takeIf { it.sameEndpoint(target) || expected.any(it::sameEndpoint) }
        return Side(owned, after, foreign = false, refused = !holds(after, target))
    }

    @JvmStatic fun require(condition: Boolean, message: String) = check(condition) { message }

    @JvmStatic fun holds(preferences: List<Device>, device: Device?): Boolean =
        if (device == null) preferences.isEmpty() else preferences.singleOrNull()?.sameEndpoint(device) == true
}
