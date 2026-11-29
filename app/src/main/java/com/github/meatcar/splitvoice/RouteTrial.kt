package com.github.meatcar.splitvoice

import android.media.AudioManager
import android.os.Bundle

object RouteTrial {
    interface Backend {
        @Throws(Exception::class) fun mode(): Int
        @Throws(Exception::class) fun sco(): Boolean
        @Throws(Exception::class) fun devices(): List<Device>
        @Throws(Exception::class) fun voiceApp(): String?
        @Throws(Exception::class) fun preferences(input: Boolean): List<Device>
        @Throws(Exception::class) fun prefer(input: Boolean, device: Device?)
    }

    @JvmRecord
    data class Side(val owned: Device?, val actual: List<Device>, val foreign: Boolean, val refused: Boolean)

    @JvmStatic fun inspect(backend: Backend, result: Bundle) {
        result.putParcelableArrayList("devices", Device.bundles(backend.devices()))
        result.putParcelableArrayList("input", Device.bundles(backend.preferences(true)))
        result.putParcelableArrayList("output", Device.bundles(backend.preferences(false)))
        result.putInt("mode", backend.mode())
        result.putBoolean("sco", backend.sco())
        result.putString("app", backend.voiceApp())
    }

    @JvmStatic fun route(backend: Backend, request: Bundle, result: Bundle) {
        for (side in listOf("input", "output")) {
            val outcome = route(backend, side == "input", Device.fromBundles(request, side + "Expected"),
                Device.fromBundle(request.getBundle(side + "Wanted")))
            result.putBundle(side + "Owned", outcome.owned?.toBundle())
            result.putParcelableArrayList(side, Device.bundles(outcome.actual))
            result.putBoolean(side + "Foreign", outcome.foreign)
            result.putBoolean(side + "Refused", outcome.refused)
        }
    }

    // NOTE: compare-and-set; a preference that is neither ours nor empty belongs to another app
    @JvmStatic fun route(backend: Backend, input: Boolean, expected: List<Device>, wanted: Device?): Side {
        val target = wanted.takeIf { backend.mode() == AudioManager.MODE_IN_COMMUNICATION }
        val current = backend.preferences(input)
        val ours = expected.any { holds(current, it) }
        if (holds(current, target)) return Side(if (ours) target else null, current, foreign = false, refused = false)
        if (current.isNotEmpty() && !ours) return Side(null, current, foreign = true, refused = false)
        try {
            backend.prefer(input, target)
        } catch (refused: IllegalStateException) {
            // NOTE: audio policy rejects some devices outright; the readback below decides
        }
        val after = backend.preferences(input)
        val owned = after.singleOrNull()?.takeIf { it.sameEndpoint(target) || expected.any(it::sameEndpoint) }
        return Side(owned, after, foreign = false, refused = !holds(after, target))
    }

    @JvmStatic fun require(condition: Boolean, message: String) = check(condition) { message }

    @JvmStatic fun holds(preferences: List<Device>, device: Device?): Boolean =
        if (device == null) preferences.isEmpty() else preferences.singleOrNull()?.sameEndpoint(device) == true
}
