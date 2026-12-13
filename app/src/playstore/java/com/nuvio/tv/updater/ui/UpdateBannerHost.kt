package com.nuvio.tv.updater.ui

import androidx.compose.runtime.Composable
import androidx.activity.ComponentActivity

@Composable
fun UpdateBannerHost(
    owner: ComponentActivity,
    hideBanner: Boolean,
    content: @Composable () -> Unit
) {
    content()
}
