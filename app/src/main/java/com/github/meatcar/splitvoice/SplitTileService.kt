package com.github.meatcar.splitvoice

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class SplitTileService : TileService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var routes: RouteController
    private var listening = false
    private val listener = Runnable { update() }
    private val poll = object : Runnable {
        override fun run() {
            if (!listening) return
            routes.refresh()
            main.postDelayed(this, 3000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        routes = (application as SplitVoiceApplication).routes()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        setAdded(this, true)
    }

    override fun onTileRemoved() {
        setAdded(this, false)
        super.onTileRemoved()
    }

    override fun onStartListening() {
        super.onStartListening()
        if (listening) return
        listening = true
        setAdded(this, true)
        poll.run()
        routes.observe(listener)
    }

    override fun onStopListening() {
        listening = false
        main.removeCallbacks(poll)
        routes.removeObserver(listener)
        super.onStopListening()
    }

    override fun onDestroy() {
        onStopListening()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { act() } else act()
    }

    private fun act() {
        if (routes.state() == RouteController.State.CALL) routes.pickForCall(routes.nextChoice()) else openApp()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    }

    private fun update() {
        if (!listening) return
        val tile = qsTile ?: return
        val state = routes.state()
        val status = routes.status()
        val split = state == RouteController.State.CALL && status != null && status.split()
        tile.state = when {
            split -> Tile.STATE_ACTIVE
            state == RouteController.State.WORKING -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        val subtitle = when {
            split -> routes.label(status.choice)
            state == RouteController.State.SETUP -> getString(R.string.tile_state_setup)
            state == RouteController.State.ERROR -> getString(R.string.tile_state_blocked)
            else -> routes.headline()
        }
        tile.label = getString(R.string.app_name)
        tile.subtitle = subtitle
        tile.stateDescription = "$subtitle. ${routes.detail()}"
        tile.updateTile()
    }

    companion object {
        @JvmStatic fun added(context: Context) =
            context.getSharedPreferences(Settings.NAME, Context.MODE_PRIVATE).getBoolean("tile", false)

        @JvmStatic fun setAdded(context: Context, added: Boolean) =
            context.getSharedPreferences(Settings.NAME, Context.MODE_PRIVATE).edit().putBoolean("tile", added).apply()
    }
}
