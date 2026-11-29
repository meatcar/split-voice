package com.github.meatcar.splitvoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

// NOTE: keeps the process alive so routing follows every voice chat; audio events wake the controller
class AutoRouteService : Service() {
    private lateinit var routes: RouteController
    private lateinit var watch: AudioWatch
    private val listener = Runnable { update() }
    private var watching = false

    override fun onCreate() {
        super.onCreate()
        routes = (application as SplitVoiceApplication).routes()
        watch = AudioWatch(this, routes::refresh)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,
            getString(R.string.automatic_channel), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (intent?.action == PICK) intent.getStringExtra("choice")?.let(routes::pickForCall)
        if (!wanted(this, routes)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!watching) {
            watching = true
            watch.start()
            routes.observe(listener)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (watching) {
            routes.removeObserver(listener)
            watch.stop()
            watching = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = null

    private fun update() {
        getSystemService(NotificationManager::class.java).notify(ID, notification())
        if (!wanted(this, routes)) stopSelf()
    }

    private fun notification(): Notification {
        val controls = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_split_voice)
            .setContentTitle(routes.headline())
            .setContentText(routes.detail())
            .setContentIntent(controls).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        val status = routes.status()
        if (routes.state() == RouteController.State.CALL && status != null) {
            actions(routes.choices(), status.choice).forEachIndexed { index, choice ->
                val pick = Intent(this, AutoRouteService::class.java).setAction(PICK).putExtra("choice", choice)
                builder.addAction(Notification.Action.Builder(null, routes.label(choice), PendingIntent.getService(
                    this, index + 1, pick, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
            }
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL = "automatic"
        private const val PICK = "com.github.meatcar.splitvoice.PICK"
        private const val ID = 2

        private fun wanted(context: Context, routes: RouteController) =
            Settings(context).anythingOn() || routes.pending()

        @JvmStatic fun sync(context: Context, routes: RouteController) {
            val intent = Intent(context, AutoRouteService::class.java)
            if (wanted(context, routes)) context.startForegroundService(intent) else context.stopService(intent)
        }

        @JvmStatic fun actions(choices: List<String>, current: String): List<String> {
            val others = choices - current
            val off = Settings.OFF in others
            val rest = others - Settings.OFF
            return rest.take(if (off) 2 else 3) + if (off) listOf(Settings.OFF) else listOf()
        }
    }
}
