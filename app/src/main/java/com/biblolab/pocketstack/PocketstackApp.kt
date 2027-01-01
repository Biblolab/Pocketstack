package com.biblolab.pocketstack

import android.app.Application
import com.biblolab.pocketstack.core.AppGraph

/**
 * Application entry point. Owns the single [AppGraph] (tiny hand-rolled DI
 * container) for the whole process lifetime.
 */
class PocketstackApp : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
