package com.biblolab.vmdroid.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.biblolab.vmdroid.ui.screens.VmScreen
import com.biblolab.vmdroid.ui.theme.AppTheme

@Composable
fun AppRoot() {
    Surface(color = AppTheme.colors.base) {
        VmScreen()
    }
}
