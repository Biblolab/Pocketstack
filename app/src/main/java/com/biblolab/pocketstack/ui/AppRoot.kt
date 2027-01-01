package com.biblolab.pocketstack.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.biblolab.pocketstack.ui.screens.VmScreen
import com.biblolab.pocketstack.ui.theme.AppTheme

@Composable
fun AppRoot() {
    Surface(color = AppTheme.colors.base) {
        VmScreen()
    }
}
