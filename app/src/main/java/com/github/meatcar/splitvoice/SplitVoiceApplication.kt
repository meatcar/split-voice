package com.github.meatcar.splitvoice

import android.app.Application

class SplitVoiceApplication : Application() {
    private lateinit var routes: RouteController

    override fun onCreate() {
        super.onCreate()
        routes = RouteController(this)
    }

    fun routes() = routes
}
