package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class HomeHeroAction { DETAILS, LIBRARY }

internal data class HomeDetailReturnTarget(
    val rowKey: String,
    val itemKey: String?,
    val itemIndex: Int,
    val tabId: Int? = null,
    val heroAction: HomeHeroAction? = null,
)

/** Content navigation restores its originating control. Switching primary tabs leaves this idle. */
internal class HomeDetailReturnState {
    var requested by mutableStateOf(false)
        private set
    var target by mutableStateOf<HomeDetailReturnTarget?>(null)
        private set
    private var heroAction: HomeHeroAction? = null
    val ready: Boolean get() = requested && target != null

    fun arm(fromHero: HomeHeroAction? = null) {
        if (!requested || target != null) {
            requested = true
            target = null
            heroAction = fromHero
        }
    }

    fun onHidden(snapshot: HomeDetailReturnTarget?) {
        // A second departure before restoration means the user chose another route.
        // Do not replay this old return when Home is later selected from the header.
        if (requested && target != null) {
            consume()
            return
        }
        if (requested && target == null) {
            target = snapshot?.copy(heroAction = heroAction)
                ?: heroAction?.let { HomeDetailReturnTarget("", null, 0, heroAction = it) }
            if (target == null) consume()
        }
    }

    fun fallBackToRow() {
        target = target?.copy(heroAction = null)
    }

    fun consume() {
        requested = false
        target = null
        heroAction = null
    }
}

internal val LocalHomeDetailReturn = compositionLocalOf<HomeDetailReturnState?> { null }
