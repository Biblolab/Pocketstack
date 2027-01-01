package com.biblolab.pocketstack

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.biblolab.pocketstack.core.AppGraph
import com.biblolab.pocketstack.core.LocalGraph
import com.biblolab.pocketstack.ui.AppRoot
import com.biblolab.pocketstack.ui.theme.DockerMobileTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as PocketstackApp).graph
        setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                DockerMobileTheme {
                    AppRoot()
                }
            }
        }
    }
}
