package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Only the latest selection in the panel can commit a resolved stream. */
internal class PlayerStreamResolution {
    private var pending: Job? = null

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    fun <T> start(
        scope: CoroutineScope,
        selection: T,
        resolve: suspend () -> Stream?,
        onResolved: (T, Stream?) -> Unit,
    ) {
        cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val stream = resolve()
            ensureActive()
            pending = null
            onResolved(selection, stream)
        }
        pending = job
        job.start()
    }
}
