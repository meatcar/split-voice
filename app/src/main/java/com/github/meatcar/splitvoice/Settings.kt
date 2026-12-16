package com.github.meatcar.splitvoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun profiles(): List<Profile> = array("profiles").let { profiles ->
        (0 until profiles.length()).mapNotNull { profiles.optJSONObject(it)?.let(Profile::fromJson) }
    }

    fun profile(id: String?): Profile? = profiles().firstOrNull { it.id == id }

    fun valid(choice: String?): Boolean = choice == AUTO || choice == OFF || profile(choice) != null

    fun allApps(): String = prefs.getString("all", AUTO)?.takeIf(::valid) ?: AUTO

    fun setAllApps(choice: String) = prefs.edit().putString("all", choice).apply()

    var automaticRecordings: Boolean
        get() = prefs.getBoolean("automaticRecordings", false)
        set(value) = prefs.edit().putBoolean("automaticRecordings", value).apply()

    fun overrides(): Map<String, String> {
        val json = obj("overrides")
        return json.keys().asSequence().map { it to json.optString(it) }.filter { valid(it.second) }.toMap()
    }

    fun setOverride(app: String, choice: String?) {
        val json = obj("overrides")
        if (choice == null) json.remove(app) else json.put(app, choice)
        prefs.edit().putString("overrides", json.toString()).apply()
    }

    fun choiceFor(app: String?): String = app?.let { overrides()[it] } ?: allApps()

    fun anythingOn(): Boolean = allApps() != OFF || overrides().values.any { it != OFF }

    fun seen(): List<String> = array("seen").let { seen -> List(seen.length()) { seen.optString(it) } }

    fun markSeen(app: String?) {
        if (app == null || app in seen()) return
        prefs.edit().putString("seen", array("seen").put(app).toString()).apply()
    }

    fun create(name: String) = Profile(UUID.randomUUID().toString(), name, listOf(), listOf()).also(::save)

    fun save(profile: Profile) {
        val profiles = profiles()
        write(if (profiles.none { it.id == profile.id }) profiles + profile
            else profiles.map { if (it.id == profile.id) profile else it })
    }

    fun delete(id: String) {
        write(profiles().filter { it.id != id })
        val overrides = obj("overrides")
        overrides.keys().asSequence().filter { overrides.optString(it) == id }.toList().forEach(overrides::remove)
        val editor = prefs.edit().putString("overrides", overrides.toString())
        if (prefs.getString("all", AUTO) == id) editor.remove("all")
        editor.apply()
    }

    private fun write(profiles: List<Profile>) =
        prefs.edit().putString("profiles", JSONArray(profiles.map { it.toJson() }).toString()).apply()

    private fun array(key: String) =
        try { JSONArray(prefs.getString(key, null) ?: "[]") } catch (e: JSONException) { JSONArray() }

    private fun obj(key: String) =
        try { JSONObject(prefs.getString(key, null) ?: "{}") } catch (e: JSONException) { JSONObject() }

    companion object {
        const val AUTO = "auto"
        const val OFF = "off"
        const val NAME = "settings"
    }
}
