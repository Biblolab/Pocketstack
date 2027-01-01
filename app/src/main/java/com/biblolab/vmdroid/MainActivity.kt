package com.biblolab.vmdroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.biblolab.vmdroid.core.AppGraph
import com.biblolab.vmdroid.core.LocalGraph
import com.biblolab.vmdroid.ui.AppRoot
import com.biblolab.vmdroid.ui.theme.VmdroidTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as VmdroidApp).graph
        setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                VmdroidTheme {
                    AppRoot()
                }
            }
        }
    }
}
