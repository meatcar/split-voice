package com.github.meatcar.splitvoice

import org.json.JSONArray
import org.json.JSONObject

@JvmRecord
data class Profile(val id: String, val name: String, val mics: List<Device>, val headphones: List<Device>) {
    fun side(input: Boolean): List<Device> = if (input) mics else headphones

    fun withName(value: String) = copy(name = value)

    fun withSide(input: Boolean, devices: List<Device>) = if (input) copy(mics = devices) else copy(headphones = devices)

    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("name", name).put("mics", json(mics)).put("headphones", json(headphones))

    companion object {
        fun fromJson(json: JSONObject) = Profile(json.optString("id"), json.optString("name"),
            devices(json.optJSONArray("mics")), devices(json.optJSONArray("headphones")))

        private fun json(devices: List<Device>) = JSONArray(devices.map { it.toJson() })

        private fun devices(array: JSONArray?): List<Device> = array?.let { devices ->
            (0 until devices.length()).mapNotNull { devices.optJSONObject(it)?.let(Device::fromJson) }
        }.orEmpty()
    }
}
