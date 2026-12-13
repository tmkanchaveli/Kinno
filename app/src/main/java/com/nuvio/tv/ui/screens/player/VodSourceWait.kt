package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One prompt per source. A late callback from the previous player cannot dismiss its replacement. */
internal class VodSourceWait(private val scope: CoroutineScope) {
    private val mutableOffer = MutableStateFlow<Attempt?>(null)
    val offer = mutableOffer.asStateFlow()
    private var current: Attempt? = null
    private var timer: Job? = null

    inner class Attempt {
        fun finish(): Boolean = synchronized(this@VodSourceWait) {
            if (current !== this) return false
            clear()
            true
        }
    }

    @Synchronized fun begin(tryBackup: (() -> Boolean)? = null): Attempt {
        clear()
        val attempt = Attempt()
        current = attempt
        timer = scope.launch {
            delay(8_000L)
            // Startup recovery can release the player. Never hold the transfer callback's
            // monitor while switching sources.
            if (synchronized(this@VodSourceWait) { current !== attempt }) return@launch
            if (tryBackup?.invoke() == true) return@launch
            synchronized(this@VodSourceWait) {
                if (current === attempt) mutableOffer.value = attempt
            }
        }
        return attempt
    }

    @Synchronized fun clear() {
        timer?.cancel()
        timer = null
        current = null
        mutableOffer.value = null
    }
}
