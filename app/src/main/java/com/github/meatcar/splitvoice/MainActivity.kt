package com.github.meatcar.splitvoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var routes: RouteController
    private lateinit var watch: AudioWatch
    private var settled: RouteController.State = RouteController.State.Setup
    private var headline = ""
    private var chipChoices = listOf<String>()
    private var check: AlertDialog? = null
    private var checkRow = 0
    private val listener = Runnable { render() }

    public override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        routes = (application as SplitVoiceApplication).routes()
        watch = AudioWatch(this, true, routes::refresh)
        setContentView(R.layout.main)
        Ui.edgeToEdge(this)

        step(R.id.step_install, 1, R.string.setup_install, R.string.setup_install_body,
            R.string.setup_install_action) { open(R.string.url_shizuku_download) }
        step(R.id.step_start, 2, R.string.setup_start, R.string.setup_start_body,
            R.string.setup_start_action) { openShizuku() }
        step(R.id.step_connect, 3, R.string.setup_connect, R.string.setup_connect_body,
            R.string.setup_connect) { routes.connect(true) }
        findViewById<View>(R.id.route_mic).findViewById<ImageView>(R.id.route_icon).setImageResource(R.drawable.ic_mic)
        findViewById<View>(R.id.route_headphones).findViewById<ImageView>(R.id.route_icon)
            .setImageResource(R.drawable.ic_headphones)
        findViewById<View>(R.id.allow_notifications).setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION)
        }
        findViewById<View>(R.id.advanced).setOnClickListener { startActivity(Intent(this, AdvancedActivity::class.java)) }
        findViewById<View>(R.id.add_tile).setOnClickListener { addTile() }

        link(R.id.how_it_works, R.string.how_it_works, R.string.how_it_works_summary) { open(R.string.url_how_it_works) }
        link(R.id.troubleshooting, R.string.troubleshooting, R.string.troubleshooting_summary) {
            open(R.string.url_troubleshooting)
        }
        link(R.id.diagnostics, R.string.diagnostics, R.string.diagnostics_summary) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText(getString(R.string.diagnostics), Diagnostics.report(this, routes)))
            Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
        }
        link(R.id.report_problem, R.string.report_problem, R.string.report_problem_summary) {
            open(R.string.url_report_problem)
        }
    }

    override fun onStart() {
        super.onStart()
        routes.observe(listener)
        routes.refresh()
        watch.start()
        AutoRouteService.sync(this, routes)
    }

    override fun onStop() {
        watch.stop()
        routes.removeObserver(listener)
        super.onStop()
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        if (request != NOTIFICATION_PERMISSION) return
        AutoRouteService.sync(this, routes)
        render()
    }

    private fun render() {
        val state = routes.state()
        val working = state == RouteController.State.Working
        if (!working) settled = state
        val call = state as? RouteController.State.Call
        val split = call?.status?.split() == true

        renderStatus(settled, split, working)
        if (!working || headline.isEmpty()) headline = routes.headline()
        findViewById<TextView>(R.id.status_title).text = headline
        findViewById<TextView>(R.id.status).text = routes.detail()
        findViewById<View>(R.id.setup).visibility = if (routes.connected()) View.GONE else View.VISIBLE
        if (!routes.connected()) renderSetup()
        findViewById<View>(R.id.routes).visibility = if (call != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.chips_scroll).visibility = if (call != null) View.VISIBLE else View.GONE
        if (call != null) {
            renderRoute(R.id.route_mic, routes.line(call.status, true), R.string.route_mic)
            renderRoute(R.id.route_headphones, routes.line(call.status, false), R.string.route_headphones)
            renderChips(call.status.choice)
        } else check?.dismiss()

        val notifications = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        findViewById<TextView>(R.id.notifications_text).text = Ui.twoLine(this, getString(R.string.notifications),
            getString(if (notifications) R.string.notifications_allowed else R.string.notifications_summary))
        findViewById<View>(R.id.allow_notifications).visibility = if (notifications) View.GONE else View.VISIBLE
        val tileAdded = SplitTileService.added(this)
        findViewById<TextView>(R.id.tile_text).text = Ui.twoLine(this, getString(R.string.tile),
            getString(if (tileAdded) R.string.tile_summary_added else R.string.tile_summary))
        findViewById<View>(R.id.add_tile).visibility = if (tileAdded) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.advanced).text = Ui.twoLine(this, getString(R.string.advanced), advancedSummary())
    }

    private fun advancedSummary(): String {
        val settings = routes.settings()
        val profiles = settings.profiles().size
        val overrides = settings.overrides().size
        if (profiles == 0 && overrides == 0 && settings.allApps() == Settings.AUTO) {
            return getString(R.string.advanced_summary)
        }
        return getString(R.string.advanced_counts, routes.label(settings.allApps()),
            resources.getQuantityString(R.plurals.profiles, profiles, profiles),
            resources.getQuantityString(R.plurals.overrides, overrides, overrides))
    }

    private fun renderRoute(row: Int, line: RouteController.Line, kind: Int) {
        val root = findViewById<View>(row)
        root.findViewById<TextView>(R.id.route_device).text = line.device
        root.findViewById<TextView>(R.id.route_why).apply {
            text = line.why
            visibility = if (line.why == null) View.GONE else View.VISIBLE
        }
        root.findViewById<TextView>(R.id.route_check).apply {
            text = line.check.summary
            compoundDrawableTintList = getColorStateList(when (line.check.health) {
                RouteController.Health.ACTIVE -> R.color.primary
                RouteController.Health.IDLE -> R.color.outline
                RouteController.Health.PROBLEM -> R.color.error
            })
        }
        root.contentDescription = getString(kind) + ": " + line.device + (line.why?.let { ". $it" } ?: "") +
            ". " + line.check.summary
        if (checkRow == row) check?.setMessage(line.check.help)
        root.setOnClickListener {
            checkRow = row
            check = AlertDialog.Builder(this).setTitle(kind).setMessage(line.check.help)
                .setPositiveButton(android.R.string.ok, null).setOnDismissListener { check = null; checkRow = 0 }.show()
        }
    }

    private fun renderChips(current: String) {
        val group = findViewById<RadioGroup>(R.id.chips)
        val choices = routes.choices()
        if (choices != chipChoices) {
            chipChoices = choices
            group.removeAllViews()
            for (choice in choices) {
                val chip = layoutInflater.inflate(R.layout.chip, group, false) as RadioButton
                chip.id = View.generateViewId()
                chip.tag = choice
                chip.setOnClickListener { routes.pickForCall(choice) }
                group.addView(chip)
            }
        }
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as RadioButton
            val choice = chip.tag as String
            chip.text = routes.label(choice)
            if (choice == current) group.check(chip.id)
        }
    }

    private fun renderStatus(state: RouteController.State, split: Boolean, working: Boolean) {
        var container = R.color.surface_container
        var content = R.color.on_surface
        var iconBackground = R.color.secondary_container
        var iconTint = R.color.on_secondary_container
        var icon = R.drawable.ic_split_voice
        if (split) {
            container = R.color.primary_container; content = R.color.on_primary_container
            iconBackground = R.color.primary; iconTint = R.color.on_primary; icon = R.drawable.ic_check
        } else if (state == RouteController.State.Recovery) {
            container = R.color.error_container; content = R.color.on_error_container
            iconBackground = R.color.error; iconTint = R.color.error_container; icon = R.drawable.ic_error
        } else if (state == RouteController.State.Error) {
            icon = R.drawable.ic_info
        }
        findViewById<View>(R.id.status_card).backgroundTintList = getColorStateList(container)
        findViewById<ImageView>(R.id.status_icon).apply {
            setImageResource(icon)
            backgroundTintList = getColorStateList(iconBackground)
            imageTintList = getColorStateList(iconTint)
            visibility = if (working) View.INVISIBLE else View.VISIBLE
        }
        findViewById<View>(R.id.status_progress).visibility = if (working) View.VISIBLE else View.GONE
        for (id in intArrayOf(R.id.status_title, R.id.status)) findViewById<TextView>(id).setTextColor(getColor(content))
        for (row in intArrayOf(R.id.route_mic, R.id.route_headphones)) {
            val root = findViewById<View>(row)
            root.findViewById<TextView>(R.id.route_device).setTextColor(getColor(content))
            root.findViewById<TextView>(R.id.route_why).setTextColor(getColor(content))
            root.findViewById<TextView>(R.id.route_check).setTextColor(getColor(content))
            root.findViewById<ImageView>(R.id.route_icon).imageTintList = getColorStateList(content)
            root.findViewById<ImageView>(R.id.route_more).imageTintList = getColorStateList(content)
        }
    }

    private fun renderSetup() {
        val installed = packageManager.getLaunchIntentForPackage(SHIZUKU) != null
        val running = routes.shizukuRunning()
        renderStep(R.id.step_install, installed, !installed)
        renderStep(R.id.step_start, running, installed && !running)
        renderStep(R.id.step_connect, false, running)
        findViewById<View>(R.id.step_connect).findViewById<View>(R.id.step_action).isEnabled = !routes.busy()
    }

    private fun renderStep(step: Int, done: Boolean, current: Boolean) {
        val root = findViewById<View>(step)
        root.findViewById<TextView>(R.id.step_number).apply {
            setBackgroundResource(if (current) R.drawable.circle else R.drawable.step_pending)
            backgroundTintList = if (current) getColorStateList(R.color.primary) else null
            setTextColor(getColor(if (current) R.color.on_primary else R.color.on_surface_variant))
            visibility = if (done) View.INVISIBLE else View.VISIBLE
        }
        root.findViewById<View>(R.id.step_done).visibility = if (done) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.step_body).visibility = if (done) View.GONE else View.VISIBLE
        root.findViewById<View>(R.id.step_action).visibility = if (current) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.step_title).stateDescription =
            getString(if (done) R.string.step_done else R.string.step_todo)
    }

    private fun step(step: Int, number: Int, title: Int, body: Int, action: Int, onClick: View.OnClickListener) {
        val root = findViewById<View>(step)
        root.findViewById<TextView>(R.id.step_number).text = String.format(Locale.getDefault(), "%d", number)
        root.findViewById<TextView>(R.id.step_title).setText(title)
        root.findViewById<TextView>(R.id.step_body).setText(body)
        root.findViewById<Button>(R.id.step_action).apply {
            setText(action)
            setOnClickListener(onClick)
        }
    }

    private fun link(id: Int, title: Int, summary: Int, onClick: View.OnClickListener) {
        findViewById<TextView>(id).apply {
            text = Ui.twoLine(this@MainActivity, getString(title), getString(summary))
            setOnClickListener(onClick)
        }
    }

    private fun open(url: Int) = start(Intent(Intent.ACTION_VIEW, Uri.parse(getString(url))))

    private fun openShizuku() {
        val intent = packageManager.getLaunchIntentForPackage(SHIZUKU)
        if (intent != null) start(intent) else open(R.string.url_shizuku_download)
    }

    private fun start(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_LONG).show()
        }
    }

    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, SplitTileService::class.java), getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_split_voice), mainExecutor) { result ->
            val added = result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            if (added) SplitTileService.setAdded(this, true)
            Toast.makeText(this, if (added) R.string.tile_added else R.string.tile_declined, Toast.LENGTH_LONG).show()
            render()
        }
    }

    private companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"
        const val NOTIFICATION_PERMISSION = 1
    }
}
