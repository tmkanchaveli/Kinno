package com.nuvio.tv.ui.screens.sports

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.livetv.LiveTvRepository
import com.nuvio.tv.core.livetv.LiveTvState
import com.nuvio.tv.core.sports.SportsKind
import com.nuvio.tv.core.sports.SportsPreferences
import com.nuvio.tv.core.sports.SportsPreferencesStore
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SportsRetainedSubscriptionTest {
    @get:Rule val main = MainDispatcherRule()
    @Test fun inactivePageStopsUpstreamImmediatelyRetainsFeedAndResumesCurrentPreferences() = runTest(main.dispatcher) {
        val repository = mockk<LiveTvRepository>()
        val store = mockk<SportsPreferencesStore>()
        val live = MutableStateFlow(LiveTvState(profileId = 1))
        val prefs = MutableStateFlow(SportsPreferences(sports = setOf(SportsKind.Soccer)))
        var subscribers = 0
        every { repository.state } returns live
        every { store.observe(1) } returns prefs.onStart { subscribers++ }.onCompletion { subscribers-- }
        val model = SportsViewModel(repository, store)
        try {
            val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            runCurrent()
            assertEquals(1, subscribers)
            assertEquals(prefs.value, model.state.value.preferences)
            val retained = model.state.value
            collector.cancel()
            runCurrent() // No five-second grace or clock advance is required.
            assertEquals(0, subscribers)
            assertEquals(retained, model.state.value)
            prefs.value = SportsPreferences(sports = setOf(SportsKind.UFC))
            assertEquals(retained, model.state.value)
            val resumed = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
            runCurrent()
            assertEquals(1, subscribers)
            assertEquals(prefs.value, model.state.value.preferences)
            resumed.cancel()
        } finally { model.viewModelScope.cancel() }
    }
}
