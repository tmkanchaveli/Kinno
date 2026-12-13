package com.nuvio.tv.data.local

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryDataStoreTest {
    @Test fun confirmedSearchesKeepDistinctPrefixesAndStayInTheirOwnProfile() = runTest {
        val active = MutableStateFlow(1)
        val manager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val stores = mapOf(1 to TestPreferencesStore(), 2 to TestPreferencesStore())
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), "search_history") } answers { stores.getValue(firstArg()) }
        }
        val history = SearchHistoryDataStore(factory, manager)
        active.value = 2
        val titles = listOf("Dune", "Dune: Part Two", "Arrival")
        titles.map { title -> launch { history.saveRecentSearch(title, 8, 1) } }.forEach { it.join() }
        history.saveRecentSearch("Anora", 8, 2)
        assertEquals(listOf("Anora"), history.recentSearches.first())
        active.value = 1
        assertEquals(titles.toSet(), history.recentSearches.first().toSet())
        history.saveRecentSearch(" DUNE ", 2, 1)
        assertEquals(listOf("DUNE", "Arrival"), history.recentSearches.first())
    }
}
