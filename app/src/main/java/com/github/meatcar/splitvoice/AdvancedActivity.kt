package com.github.meatcar.splitvoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.util.Locale

class AdvancedActivity : Activity() {
    private lateinit var routes: RouteController
    private lateinit var settings: Settings
    private lateinit var allApps: LinearLayout
    private lateinit var profiles: LinearLayout
    private lateinit var apps: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        routes = (application as SplitVoiceApplication).routes()
        settings = routes.settings()
        Ui.screen(this, getString(R.string.advanced))
        allApps = Ui.section(this, R.string.all_apps, null)
        profiles = Ui.section(this, R.string.profiles, getString(R.string.profiles_hint))
        apps = Ui.section(this, R.string.app_overrides, getString(R.string.app_overrides_hint))
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        allApps.removeAllViews()
        val all = settings.allApps()
        val choice = Ui.row(allApps, routes.label(all), describe(all)) {
            choose(getString(R.string.all_apps), all, false) { settings.setAllApps(checkNotNull(it)) }
        }
        if (all == Settings.AUTO) {
            val toggle = layoutInflater.inflate(R.layout.automatic_recordings, allApps, false) as Switch
            toggle.text = Ui.twoLine(this, getString(R.string.automatic_recordings), getString(R.string.recordings_hint))
            toggle.isChecked = settings.automaticRecordings
            toggle.setOnCheckedChangeListener { _, enabled ->
                settings.automaticRecordings = enabled
                choice.findViewById<TextView>(R.id.row_text).text = Ui.twoLine(this, routes.label(all), describe(all))
            }
            allApps.addView(toggle)
        }

        profiles.removeAllViews()
        for (profile in settings.profiles()) Ui.row(profiles, profile.name, summary(profile)) { open(profile) }
        Ui.action(profiles, R.string.new_profile) { createProfile() }

        apps.removeAllViews()
        val overrides = settings.overrides()
        val listed = overrides.keys + settings.seen()
        for (app in listed) {
            val choice = overrides[app]
            Ui.row(apps, routes.appLabel(app), choice?.let(routes::label) ?: getString(R.string.uses_all_apps)) {
                chooseFor(app)
            }
        }
        Ui.action(apps, R.string.add_app) { addApp(listed) }
    }

    private fun describe(choice: String): String = when (choice) {
        Settings.AUTO -> getString(if (settings.automaticRecordings) R.string.recordings_summary else R.string.auto_summary)
        Settings.OFF -> getString(R.string.off_summary)
        else -> settings.profile(choice)?.let(::summary).orEmpty()
    }

    private fun summary(profile: Profile): String {
        val parts = listOfNotNull(
            profile.mics.takeIf { it.isNotEmpty() }?.let { getString(R.string.profile_in, names(it)) },
            profile.headphones.takeIf { it.isNotEmpty() }?.let { getString(R.string.profile_out, names(it)) },
        )
        return if (parts.isEmpty()) getString(R.string.profile_empty) else parts.joinToString(" ")
    }

    private fun names(devices: List<Device>) = devices.joinToString(getString(R.string.then)) { it.label(this) }

    private fun choose(title: String, current: String?, allowDefault: Boolean, onChosen: (String?) -> Unit) {
        val choices = (if (allowDefault) listOf(null) else listOf()) + routes.choices()
        val labels = choices.map { it?.let(routes::label) ?: getString(R.string.uses_all_apps) }
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(current)) { dialog, index ->
                onChosen(choices[index])
                dialog.dismiss()
                AutoRouteService.sync(this, routes)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseFor(app: String) {
        choose(routes.appLabel(app), settings.overrides()[app], true) { settings.setOverride(app, it) }
    }

    private fun addApp(listed: Set<String>) {
        val launchers = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
        val sorted = launchers.map { it.activityInfo.packageName }
            .filter { it != packageName && it !in listed }
            .distinct()
            .sortedBy { routes.appLabel(it).lowercase(Locale.ROOT) }
        AlertDialog.Builder(this).setTitle(R.string.add_app)
            .setItems(sorted.map(routes::appLabel).toTypedArray()) { _, index -> chooseFor(sorted[index]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun createProfile() {
        Ui.askName(this, R.string.new_profile, "", R.string.create) { name ->
            open(settings.create(name.ifEmpty { getString(R.string.profile_default_name, settings.profiles().size + 1) }))
        }
    }

    private fun open(profile: Profile) {
        startActivity(Intent(this, ProfileActivity::class.java).putExtra(ProfileActivity.ID, profile.id))
    }
}
