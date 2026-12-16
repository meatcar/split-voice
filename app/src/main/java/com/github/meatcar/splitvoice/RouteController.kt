package com.github.meatcar.splitvoice

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import com.github.meatcar.splitvoice.RouteTrial.Target
import org.json.JSONArray
import org.json.JSONException
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class RouteController(context: Context) {
    sealed interface State {
        data object Setup : State
        data object Working : State
        data object Recovery : State
        data object Error : State
        sealed interface Inspected : State { val status: Status }
        data class Ready(override val status: Status) : Inspected
        data class Call(override val status: Status) : Inspected
    }

    /** One side of the routing; [use] is what the call uses now, and [unknown] means Android did not say. */
    data class Side(
        val wanted: Device?, val actual: List<Device>, val foreign: Boolean,
        val use: RouteTrial.Use?, val unknown: Boolean,
    ) {
        /** Android holds the wanted device, and the call uses it or does not say which device it uses. */
        fun split() = wanted != null && RouteTrial.holds(actual, wanted) &&
            use?.devices.let { it.isNullOrEmpty() || it.any(wanted::sameEndpoint) }
    }

    @JvmRecord
    data class Status(
        val devices: List<Device>, val app: String?, val choice: String, val picked: Boolean,
        val mic: Side, val headphones: Side, val refused: List<Device>,
        val mode: Int, val sources: List<Int>, val presets: Map<Target, Side?>, val lastRecording: String?,
    ) {
        fun side(input: Boolean) = if (input) mic else headphones
        fun split() = mic.split() || headphones.split()
        fun named(device: Device) = devices.firstOrNull { it.sameEndpoint(device) } ?: device
    }

    enum class Health { ACTIVE, IDLE, PROBLEM }

    /** What the call does with a row's device now: a short summary and a longer explanation. */
    data class Check(val health: Health, val summary: String, val help: String)

    data class Line(val device: String, val why: String?, val check: Check)

    private val context: Context = context.applicationContext
    private val settings = Settings(this.context)
    private val journal = this.context.getSharedPreferences("routing-recovery", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val listeners = mutableListOf<Runnable>()
    private val settingsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private val connectionTimeout = Runnable { connectionTimedOut() }
    private val arguments = Shizuku.UserServiceArgs(
        ComponentName("com.github.meatcar.splitvoice", RouteService::class.java.name))
        .daemon(false).processNameSuffix("routes").debuggable(false).version(4)
    private var service: IRouteService? = null
    private var busy = false
    private var dirty = false
    private var binding = false
    private var inspected: State.Inspected? = null
    private var message: String? = string(R.string.start_shizuku)
    @Volatile private var pick: String? = null
    private val refused = linkedMapOf<String, Device>()
    private var app: String? = null
    private var lastRecording: String? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            main.post {
                main.removeCallbacks(connectionTimeout)
                binding = false
                service = IRouteService.Stub.asInterface(binder)
                message = null
                refresh()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            main.post { disconnected() }
        }
    }

    init {
        migrateJournal()
        this.context.getSharedPreferences(Settings.NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(settingsChanged)
        Shizuku.addBinderReceivedListenerSticky { main.post { refresh() } }
        Shizuku.addBinderDeadListener { main.post { disconnected() } }
        Shizuku.addRequestPermissionResultListener { request, result ->
            if (request == 1) main.post {
                if (result == PackageManager.PERMISSION_GRANTED) connect(false)
                else show(string(R.string.permission_denied))
            }
        }
    }

    private fun disconnected() {
        main.removeCallbacks(connectionTimeout)
        service = null
        binding = false
        inspected = null
        show(string(if (pending()) R.string.start_shizuku_restore else R.string.start_shizuku))
    }

    fun connect(allowPermissionPrompt: Boolean) {
        if (binding || service != null) return
        try {
            when {
                !Shizuku.pingBinder() ->
                    show(string(if (pending()) R.string.start_shizuku_restore else R.string.start_shizuku))
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                    if (allowPermissionPrompt) Shizuku.requestPermission(1) else show(string(R.string.allow_shizuku))
                Shizuku.getUid() != RouteService.SHELL_UID -> show(string(R.string.not_root))
                else -> {
                    binding = true
                    Shizuku.bindUserService(arguments, connection)
                    show(string(R.string.connecting))
                    main.postDelayed(connectionTimeout, 15000)
                }
            }
        } catch (e: Exception) {
            main.removeCallbacks(connectionTimeout)
            binding = false
            show(string(R.string.cannot_connect, e.javaClass.simpleName))
        }
    }

    private fun connectionTimedOut() {
        if (!binding) return
        try {
            Shizuku.unbindUserService(arguments, connection, false)
        } catch (ignored: Exception) {
            // NOTE: A stopped binder cannot be unbound.
        }
        disconnected()
        show(string(R.string.timed_out))
    }

    fun refresh() {
        if (service == null) connect(false) else reconcile()
    }

    fun pickForCall(choice: String) {
        val status = status()
        pick = if (status != null && choice == settings.choiceFor(status.app)) null else choice
        refresh()
    }

    private fun reconcile() {
        val remote = service
        if (binding || remote == null) return
        if (busy) {
            dirty = true
            return
        }
        busy = true
        dirty = false
        if (inspected == null) notifyListeners()
        worker.execute {
            var result: State.Inspected? = null
            var failure: String? = null
            var lost = false
            try {
                result = reconcile(remote)
            } catch (e: RemoteException) {
                lost = true
            } catch (e: IllegalStateException) {
                failure = e.message
            } catch (e: Exception) {
                failure = string(R.string.connection_failed)
            }
            main.post {
                busy = false
                if (remote !== service) return@post
                if (lost) {
                    disconnected()
                    return@post
                }
                if (result is State.Ready) pick = null
                inspected = result
                message = failure
                notifyListeners()
                if (dirty) reconcile()
            }
        }
    }

    private fun reconcile(remote: IRouteService): State.Inspected {
        val experiment = settings.automaticRecordings && settings.allApps() == Settings.AUTO
        val inspected = require(remote.inspect(experiment || Target.entries.any { it.extra && journal.contains(it.key) }))
        val mode = inspected.getInt("mode")
        val call = mode == AudioManager.MODE_IN_COMMUNICATION
        val devices = Device.fromBundles(inspected, "devices")
        val picked = if (call) pick else null
        if (!call) {
            refused.clear()
            app = null
        } else inspected.getString("app")?.let {
            app = it
            settings.markSeen(it)
        }
        val choice = when {
            !call && experiment -> Settings.AUTO
            !call -> Settings.OFF
            picked != null && settings.valid(picked) -> picked
            else -> settings.choiceFor(app)
        }
        val recordings = experiment && choice == Settings.AUTO
        lastRecording = if (recordings) inspected.getString("recording") ?: lastRecording else null
        val recordingMic = if (recordings) Routing.recordings(devices, false, emptySet()).mic else null
        var preferences = inspected
        while (true) {
            val plan = if (recordings) Routing.recordings(devices, call, refused.keys)
                else Routing.plan(choice, settings.profile(choice), devices, refused.keys)
            val routed = applyRoutes(remote, preferences, plan, recordings, recordingMic)
            var retry = false
            for (input in listOf(true, false)) {
                val wanted = plan.side(input)
                if (wanted != null && routed.getBoolean((if (input) "input" else "output") + "Refused")) {
                    refused[wanted.key()] = wanted
                    retry = true
                }
            }
            if (retry) {
                preferences = routed
                continue
            }
            val presets = if (!recordings) emptyMap() else Target.entries.filter { it.preset != null }.associateWith {
                if (routed.containsKey(it.key)) side(recordingMic, routed, inspected, it.key) else null
            }
            val status = Status(devices, app, choice, picked == choice, side(plan.mic, routed, inspected, "input"),
                side(plan.headphones, routed, inspected, "output"), refused.values.toList(),
                mode, inspected.getIntegerArrayList("sources").orEmpty(), presets, lastRecording)
            return if (call) State.Call(status) else State.Ready(status)
        }
    }

    private fun applyRoutes(remote: IRouteService, inspected: Bundle, plan: Routing.Plan,
                            recordings: Boolean, recordingMic: Device?): Bundle {
        fun wantedFor(target: Target) = when (target) {
            Target.VOICE -> plan.mic
            Target.OUTPUT -> plan.headphones
            else -> recordingMic
        }
        val request = Bundle().apply { putBoolean("recordings", recordings) }
        val before = journal.edit()
        for (target in Target.entries) {
            val key = target.key
            if (!inspected.containsKey(key)) continue
            val expected = recorded(key)
            request.putParcelableArrayList(key + "Expected", Device.bundles(expected))
            val wanted = wantedFor(target) ?: continue
            val current = Device.fromBundles(inspected, key)
            if (current.isNotEmpty() && expected.none { RouteTrial.holds(current, it) }) continue
            before.putString(key, json(including(expected, wanted)))
            request.putBundle(key + "Wanted", wanted.toBundle())
        }
        record(before)
        val routed = require(remote.route(request))
        val after = journal.edit()
        for (target in Target.entries) {
            val key = target.key
            if (!routed.containsKey(key)) continue
            val owned = Device.fromBundle(routed.getBundle(key + "Owned"))
            if (owned == null) after.remove(key) else after.putString(key, json(listOf(owned)))
        }
        record(after)
        check(Target.entries.none { wantedFor(it) == null && journal.contains(it.key) }) {
            string(R.string.restore_failed)
        }
        return routed
    }

    private fun recorded(side: String): List<Device> {
        val result = mutableListOf<Device>()
        try {
            val array = JSONArray(journal.getString(side, null) ?: "[]")
            for (i in 0 until array.length()) result.add(Device.fromJson(array.getJSONObject(i)))
        } catch (e: JSONException) {
            // NOTE: unreadable record; the next route call rewrites it
        }
        return result
    }

    private fun record(editor: SharedPreferences.Editor) {
        check(editor.commit()) {
            string(R.string.cannot_save_recovery)
        }
    }

    // NOTE: 0.1.35 and earlier recorded one USB receiver and one LE Audio headset
    private fun migrateJournal() {
        if (!journal.getBoolean("pending", false)) return
        val receiver = journal.getString("receiver", null)
        val earbuds = journal.getString("earbuds", null)
        val editor = journal.edit().clear()
        if (receiver != null) {
            editor.putString("input", json(listOf(Device(0, true, AudioDeviceInfo.TYPE_USB_DEVICE, receiver, ""))))
        }
        if (earbuds != null) {
            editor.putString("output", json(listOf(Device(0, false, AudioDeviceInfo.TYPE_BLE_HEADSET, earbuds, ""))))
        }
        editor.apply()
    }

    private fun require(result: Bundle?): Bundle {
        checkNotNull(result) { string(R.string.no_result) }
        check(result.getBoolean("ok")) { result.getString("message", string(R.string.check_failed)) }
        return result
    }

    private fun string(id: Int, vararg args: Any): String = context.getString(id, *args)

    fun state(): State = when {
        binding || (service != null && inspected == null && busy) -> State.Working
        service == null -> if (pending()) State.Recovery else State.Setup
        else -> inspected ?: State.Error
    }

    fun choices(): List<String> = listOf(Settings.AUTO) + settings.profiles().map { it.id } + Settings.OFF

    fun nextChoice(): String {
        val choices = choices()
        val status = status()
        val index = choices.indexOf(status?.choice ?: Settings.AUTO)
        for (step in 1..choices.size) {
            val choice = choices[(index + step) % choices.size]
            val profile = settings.profile(choice)
            if (profile == null || status == null) return choice
            val plan = Routing.plan(choice, profile, status.devices, setOf())
            if (plan.mic != null || plan.headphones != null) return choice
        }
        return Settings.OFF
    }

    fun headline(): String = string(when (val state = state()) {
        State.Setup -> R.string.title_setup
        State.Working -> R.string.title_working
        State.Recovery -> R.string.title_recovery
        State.Error -> R.string.title_error
        is State.Ready -> if (settings.anythingOn()) R.string.title_ready else R.string.title_off
        is State.Call -> when {
            state.status.choice == Settings.OFF -> R.string.title_off
            state.status.split() -> R.string.title_split
            else -> R.string.title_not_split
        }
    })

    fun detail(): String {
        val state = state()
        if (state is State.Call) {
            val detail = string(R.string.call_detail, appLabel(state.status.app), label(state.status.choice))
            return if (state.status.picked) string(R.string.call_detail_picked, detail) else detail
        }
        message?.let { return it }
        if (state is State.Ready && state.status.presets.isNotEmpty()) {
            val presets = state.status.presets.values
            val mic = presets.firstNotNullOfOrNull { it?.wanted } ?: return string(R.string.recordings_waiting)
            val kept = presets.count { it != null && RouteTrial.holds(it.actual, mic) }
            return if (kept == presets.size) string(R.string.recordings_ready, mic.label(context))
                else string(R.string.recordings_partial, mic.label(context), kept, presets.size)
        }
        if (state is State.Ready) return string(if (settings.anythingOn()) R.string.ready_detail else R.string.off_detail)
        return ""
    }

    fun line(status: Status, input: Boolean): Line {
        val side = status.side(input)
        val refusedHere = status.refused.filter { it.input == input }.map { it.label(context) }
        if (side.foreign) {
            val chosen = side.actual.firstOrNull()?.let { status.named(it) }
            return Line(chosen?.label(context) ?: string(R.string.android_choice), string(R.string.why_foreign),
                check(status, input, chosen))
        }
        side.wanted?.let { return Line(it.label(context), refused(refusedHere), check(status, input, it)) }
        val why = when {
            refusedHere.isNotEmpty() -> refused(refusedHere)
            status.choice == Settings.AUTO -> when {
                input && status.presets.isNotEmpty() && !Routing.hasBluetooth(status.devices) -> string(R.string.why_no_bluetooth)
                input -> string(R.string.why_no_external_mic)
                status.mic.wanted != null -> string(R.string.why_no_headphones)
                else -> null
            }
            settings.profile(status.choice)?.side(input).isNullOrEmpty() -> null
            else -> string(if (input) R.string.why_no_profile_mic else R.string.why_no_profile_headphones)
        }
        return Line(string(R.string.android_choice), why, check(status, input, null))
    }

    // NOTE: expected is the device the row names; null means any device is right
    private fun check(status: Status, input: Boolean, expected: Device?): Check {
        val app = appLabel(status.app)
        val side = status.side(input)
        val use = side.use
        val actual = use?.devices?.let { devices -> devices.firstOrNull { it.sameEndpoint(expected) } ?: devices.firstOrNull() }
        fun name(device: Device) = status.named(device).label(context)
        fun of(health: Health, summary: Int, help: Int, vararg args: Any) =
            Check(health, string(summary, *args), string(help, *args))
        return when {
            side.unknown -> of(Health.IDLE, R.string.check_unknown, R.string.check_unknown_help)
            use == null && input -> of(Health.IDLE, R.string.check_not_recording, R.string.check_not_recording_help)
            use == null -> of(Health.IDLE, R.string.check_not_playing, R.string.check_not_playing_help)
            use.muted && input -> of(Health.PROBLEM, R.string.check_silenced, R.string.check_silenced_help, app)
            use.muted -> of(Health.PROBLEM, R.string.check_muted, R.string.check_muted_help)
            actual == null -> of(Health.ACTIVE, R.string.check_in_use, R.string.check_in_use_help)
            expected != null && !actual.sameEndpoint(expected) && input -> of(Health.PROBLEM, R.string.check_recording,
                R.string.check_other_mic_help, name(actual), app, name(expected))
            expected != null && !actual.sameEndpoint(expected) -> of(Health.PROBLEM, R.string.check_playing,
                R.string.check_other_output_help, name(actual), name(expected), app)
            input -> of(Health.ACTIVE, R.string.check_recording, R.string.check_recording_help, name(actual), app)
            else -> of(Health.ACTIVE, R.string.check_playing, R.string.check_playing_help, name(actual))
        }
    }

    private fun refused(devices: List<String>) =
        if (devices.isEmpty()) null else string(R.string.why_refused, devices.joinToString(", "))

    fun label(choice: String): String {
        if (choice == Settings.AUTO) return string(R.string.choice_auto)
        return settings.profile(choice)?.name ?: string(R.string.choice_off)
    }

    fun appLabel(packageName: String?): String {
        if (packageName == null) return string(R.string.unknown_app)
        val packages = context.packageManager
        return try {
            packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    fun settings() = settings
    fun shizukuRunning() = Shizuku.pingBinder()
    fun pending() = Target.entries.any { recorded(it.key).isNotEmpty() }
    fun busy() = busy || binding
    fun connected() = service != null
    fun message() = message
    fun status() = inspected?.status

    fun observe(listener: Runnable) {
        listeners.add(listener)
        listener.run()
    }

    fun removeObserver(listener: Runnable) {
        listeners.remove(listener)
    }

    private fun show(value: String) {
        message = value
        notifyListeners()
    }

    private fun notifyListeners() = listeners.toList().forEach { it.run() }

    companion object {
        private fun side(wanted: Device?, routed: Bundle, inspected: Bundle, key: String) =
            Side(wanted, Device.fromBundles(routed, key), routed.getBoolean(key + "Foreign"),
                RouteTrial.Use.fromBundle(inspected.getBundle(key + "Use")), inspected.getBoolean(key + "Unknown"))

        private fun including(devices: List<Device>, device: Device?) =
            if (device == null || devices.any(device::sameEndpoint)) devices else devices + device

        private fun json(devices: List<Device>) = JSONArray(devices.map { it.toJson() }).toString()
    }
}
