package com.biblolab.vmdroid

import android.app.Application
import com.biblolab.vmdroid.core.AppGraph

/**
 * Application entry point. Owns the single [AppGraph] (tiny hand-rolled DI
 * container) for the whole process lifetime.
 */
class VmdroidApp : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
