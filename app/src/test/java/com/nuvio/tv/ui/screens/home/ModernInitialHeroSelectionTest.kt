package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernInitialHeroSelectionTest {
    @Test fun `same next-up episode picks up a late backdrop and keeps its first successful picture`() {
        val initial = episodeCard(6, backdrop = null)
        val updated = episodeCard(6, backdrop = "full series artwork")
        val focus = HomeFocusedArtwork().apply { focus(initial) }

        val refreshed = focus.item!!.latestIn(presentationOf(updated))
        assertSame(updated, refreshed)
        assertEquals(emptyList<String>(), initial.heroPreview.sharpArtworkSources())
        focus.focus(refreshed)
        val displayed = sceneFor(refreshed)
        focus.shown(displayed)

        val later = episodeCard(6, backdrop = "alternate full artwork")
        focus.focus(refreshed.latestIn(presentationOf(later)))
        val retained = focus.retainShot(sceneFor(later))
        assertEquals("full series artwork", retained.heroBackdrop)
        assertEquals(later.payload, retained.actionTarget)
    }

    @Test fun `a reused shuffle position cannot supply a different episode's artwork`() {
        val six = episodeCard(6, "episode six").copy(key = "shuffle")
        val seven = episodeCard(7, "episode seven").copy(key = "shuffle")
        assertSame(six, six.latestIn(presentationOf(seven)))
        val focus = HomeFocusedArtwork().apply { focus(six); shown(sceneFor(six)) }
        assertSame(seven.heroPreview, focus.retainShot(sceneFor(seven)).preview)
        assertEquals("episode seven", focus.retainShot(sceneFor(seven)).heroBackdrop)
    }

    @Test fun `covered launch waits for a known CW snapshot to reach its real first shelf`() {
        val netflix = row(HOME_NETWORK_ROW_KEY, item("network title"))
        assertFalse(homeStartupShelfReady(netflix, expectsContinueWatching = true, terminalOrHeroOnly = false))
        assertTrue(homeStartupShelfReady(row(MODERN_CONTINUE_WATCHING_ROW_KEY, item("episode")),
            expectsContinueWatching = true, terminalOrHeroOnly = false))
        assertTrue(homeStartupShelfReady(netflix, expectsContinueWatching = false, terminalOrHeroOnly = false))
    }

    @Test fun `cold loading shells wait but terminal first shelves and hero only Home can open`() {
        assertFalse(homeStartupShelfReady(row(HOME_NETWORK_ROW_KEY), false, false))
        assertFalse(homeStartupShelfReady(row("curated", item("__placeholder_0")), false, false))
        assertFalse(homeStartupShelfReady(null, false, false))
        assertTrue(homeStartupShelfReady(row(HOME_NETWORK_ROW_KEY), false, true))
        assertTrue(homeStartupShelfReady(null, false, true))
    }

    @Test fun `empty network setup can be followed by a real initial scene`() {
        val setup = row("networks")
        val waiting = reconcileInitialModernHeroItem(null, listOf(setup))
        assertNull(waiting)
        val synced = item("synced")
        assertSame(synced, reconcileInitialModernHeroItem(waiting, listOf(row("continue", synced), setup)))
    }

    @Test fun `loading placeholders do not prevent late real content from seeding the scene`() {
        val placeholder = item("__placeholder_0")
        assertNull(reconcileInitialModernHeroItem(null, listOf(row("loading", placeholder))))
        val loaded = item("loaded")
        assertSame(loaded, reconcileInitialModernHeroItem(null,
            listOf(row("loading", placeholder), row("loaded", loaded))))
    }

    @Test fun `data refresh and new first row do not replace an existing selection`() {
        val selected = item("selected")
        val refreshed = selected.copy(title = "refreshed")
        assertSame(selected, reconcileInitialModernHeroItem(selected,
            listOf(row("new-first", item("new")), row("selected", refreshed))))
        assertSame(selected, reconcileInitialModernHeroItem(selected, emptyList()))
    }

    private fun row(key: String, vararg items: ModernCarouselItem) =
        HeroCarouselRow(key, key, 0, items.toList().asStable())

    private fun presentationOf(card: ModernCarouselItem): ModernHomePresentationState {
        val rows = listOf(row(MODERN_CONTINUE_WATCHING_ROW_KEY, card))
        return ModernHomePresentationState(rows.asStable(), buildCarouselRowLookups(rows))
    }

    private fun episodeCard(episode: Int, backdrop: String?): ModernCarouselItem {
        val info = NextUpInfo("series-one", "series", "Series", null, backdrop, null,
            "series-one:2:$episode", 2, episode, null, thumbnail = "small thumbnail", hasAired = false,
            lastWatched = 0L, sortTimestamp = 0L)
        val next = ContinueWatchingItem.NextUp(info)
        val card = item(continueWatchingItemKey(next))
        return card.copy(heroPreview = card.heroPreview.copy(backdrop = backdrop, poster = null, imageUrl = info.thumbnail),
            payload = ModernPayload.ContinueWatching(next))
    }

    private fun sceneFor(card: ModernCarouselItem) = ModernHeroSceneState(card.heroPreview.backdrop,
        card.heroPreview, false, false, false, null, null, null, true, true, actionTarget = card.payload)

    private fun item(id: String) = ModernCarouselItem(
        key = id, title = id, subtitle = null, imageUrl = "$id-art",
        heroPreview = HeroPreview(title = id, logo = null, description = null,
            contentTypeText = "Series", yearText = null, imdbText = null,
            genres = StableList(), poster = "$id-poster", backdrop = "$id-art", imageUrl = "$id-art"),
        payload = ModernPayload.Catalog(id, id, "series", "", id, null, "series"),
    )
}
