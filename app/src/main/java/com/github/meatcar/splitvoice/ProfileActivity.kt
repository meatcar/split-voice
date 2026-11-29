package com.github.meatcar.splitvoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class ProfileActivity : Activity() {
    private lateinit var routes: RouteController
    private lateinit var settings: Settings
    private var id: String? = null
    private lateinit var name: LinearLayout
    private lateinit var mics: LinearLayout
    private lateinit var headphones: LinearLayout
    private val listener = Runnable { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        routes = (application as SplitVoiceApplication).routes()
        settings = routes.settings()
        id = intent.getStringExtra(ID)
        Ui.screen(this, "")
        name = Ui.section(this, R.string.profile_name, null)
        mics = Ui.section(this, R.string.mics, getString(R.string.mics_hint))
        headphones = Ui.section(this, R.string.headphones, getString(R.string.headphones_hint))
        val content = findViewById<LinearLayout>(R.id.content)
        val delete = layoutInflater.inflate(R.layout.delete_button, content, false) as Button
        delete.setOnClickListener { confirmDelete() }
        content.addView(delete)
    }

    override fun onStart() {
        super.onStart()
        routes.observe(listener)
    }

    override fun onStop() {
        routes.removeObserver(listener)
        super.onStop()
    }

    private fun profile() = settings.profile(id)

    private fun render() {
        val profile = profile()
        if (profile == null) {
            finish()
            return
        }
        findViewById<TextView>(R.id.screen_title).text = profile.name
        name.removeAllViews()
        Ui.row(name, profile.name, null) {
            Ui.askName(this, R.string.rename, profile.name, R.string.save) { value ->
                if (value.isNotEmpty()) profile()?.let { settings.save(it.withName(value)) }
                render()
            }
        }
        renderSide(mics, profile, true)
        renderSide(headphones, profile, false)
    }

    private fun renderSide(card: LinearLayout, profile: Profile, input: Boolean) {
        card.removeAllViews()
        val devices = profile.side(input)
        val status = routes.status()
        devices.forEachIndexed { index, device ->
            val label = device.label(this)
            val connected = status?.devices?.any { it.key() == device.key() }
            val row = Ui.row(card, label, connected?.let { getString(if (it) R.string.connected else R.string.not_connected) },
                null)
            show(row, R.id.row_up, getString(R.string.move_up_device, label), index > 0) { move(input, index, index - 1) }
            show(row, R.id.row_down, getString(R.string.move_down_device, label), index < devices.size - 1) {
                move(input, index, index + 1)
            }
            show(row, R.id.row_remove, getString(R.string.remove_device, label), true) {
                update(input) { removeAt(index) }
            }
        }
        Ui.action(card, if (input) R.string.add_mic else R.string.add_headphones) { addDevice(input) }
    }

    private fun move(input: Boolean, from: Int, to: Int) = update(input) { add(to, removeAt(from)) }

    private fun update(input: Boolean, change: MutableList<Device>.() -> Unit) {
        val profile = profile() ?: return
        settings.save(profile.withSide(input, profile.side(input).toMutableList().apply(change)))
        render()
    }

    private fun addDevice(input: Boolean) {
        val status = routes.status()
        if (status == null) {
            AlertDialog.Builder(this).setMessage(R.string.connect_to_add)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val saved = profile()?.side(input).orEmpty().map { it.key() }.toSet()
        val choices = status.devices
            .filter { it.input == input && it.selectable() && it.key() !in saved }
            .distinctBy { it.key() }
        if (choices.isEmpty()) {
            AlertDialog.Builder(this).setMessage(if (input) R.string.no_mics_to_add else R.string.no_headphones_to_add)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(this).setTitle(if (input) R.string.add_mic else R.string.add_headphones)
            .setItems(choices.map { it.label(this) }.toTypedArray()) { _, index ->
                update(input) { add(choices[index].copy(id = 0)) }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun confirmDelete() {
        val profile = profile() ?: return
        AlertDialog.Builder(this).setTitle(getString(R.string.delete_title, profile.name))
            .setMessage(R.string.delete_body)
            .setPositiveButton(R.string.delete) { _, _ ->
                settings.delete(profile.id)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun show(row: View, id: Int, description: String, visible: Boolean, onClick: View.OnClickListener) {
        row.findViewById<View>(id).apply {
            contentDescription = description
            visibility = if (visible) View.VISIBLE else View.INVISIBLE
            setOnClickListener(onClick)
        }
    }

    companion object {
        const val ID = "id"
    }
}
