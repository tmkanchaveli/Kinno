package com.nuvio.tv.ui.screens.home

/** Activity generation prevents a cancelled preview's finally block clearing a resumed same-item request. */
internal class HomePreviewActivity {
    @Volatile var isActive: Boolean = true
        private set
    @Volatile var generation: Long = 0L
        private set

    fun setActive(active: Boolean): Boolean {
        if (isActive == active) return false
        isActive = active
        if (!active) generation++
        return true
    }

    fun owns(requestGeneration: Long): Boolean = isActive && generation == requestGeneration
}
