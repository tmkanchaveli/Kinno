package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.ui.util.StableList
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Test

internal object FeaturedTestData {
    fun addon(url: String = "https://provider.invalid", id: String = "provider") = Addon(
        id = id, name = id, version = "1", description = null, logo = null, baseUrl = url,
        catalogs = listOf(CatalogDescriptor(ContentType.MOVIE, id = "featured", name = "Movies"),
            CatalogDescriptor(ContentType.SERIES, id = "featured", name = "Shows")),
        types = listOf(ContentType.MOVIE, ContentType.SERIES), resources = emptyList())
    fun source(genre: String? = null) = AddonCatalogCollectionSource("provider", "movie", "featured", genre)
    fun collection() = Collection("featured", "Featured", folders = listOf(
        CollectionFolder("a", "Audience favourites", sources = listOf(source())),
        CollectionFolder("b", "Award winners", sources = listOf(source("Drama"))),
        CollectionFolder("c", "Independent", sources = listOf(source("Comedy"))),
        CollectionFolder("d", "New releases", sources = listOf(source("Action")))))
    fun meta(id: String, type: ContentType = ContentType.MOVIE, release: String? = "2020") = MetaPreview(
        id, type, name = "Title $id", poster = "https://art.invalid/$id.jpg", posterShape = PosterShape.POSTER,
        background = "https://art.invalid/$id-wide.jpg", logo = null, description = "Actual source $id",
        releaseInfo = release, imdbRating = 7.5f, genres = emptyList())
    fun row(items: List<MetaPreview>, url: String = "https://provider.invalid") = CatalogRow(
        "provider", "Provider", url, "featured", "Titles", ContentType.MOVIE, items = items, hasMore = false)
    fun entry(id: String, type: ContentType = ContentType.MOVIE) = HomeFeaturedEntry(meta(id, type), row(emptyList()))
    fun result(folder: String) = HomeFeaturedLoadResult(listOf(entry("$folder-0"), entry("$folder-1")))
    fun context(profile: Int = 1) = HomeFeaturedContext(profile, addons = listOf(addon()), ready = true)
    fun base(collection: Collection = collection()) = HeroCarouselRow("collection_${collection.id}", collection.title,
        5, collection.folders.map { buildCollectionFolderItem(collection, it, 0) }.asStable())
    fun state() = HomeFeaturedRailState(1, collection(), collection().folders.mapIndexed { i, f -> HomeFeaturedChoice(i + 1, f) },
        HomeFeaturedChoice(1, collection().folders[0]), HomeNetworkPhase.READY, listOf(entry("7"), entry("7", ContentType.SERIES)))
}

class HomeFeaturedPresentationTest {
    @Test fun onlyExactFeaturedCollectionWithValidFolderRoutesIsAdapted() {
        val actual = FeaturedTestData.collection()
        assertSame(actual, featuredCollection(listOf(actual.copy(title = "Services"), actual)))
        assertNotNull(featuredCollection(listOf(actual.copy(title = " fEaTuReD "))))
        assertNull(featuredCollection(listOf(actual.copy(title = "Featured series"))))
        assertNull(featuredCollection(listOf(actual.copy(folders = listOf(actual.folders[0], actual.folders[0])))))
        assertNull(featuredCollection(listOf(actual.copy(folders = emptyList()))))
    }

    @Test fun actualPosterModelReplacesOnlyTheFeaturedRowBeforeLookups() {
        val original = FeaturedTestData.base(); val services = HeroCarouselRow("services", "Services", 1, StableList())
        val base = ModernHomePresentationState(listOf(services, original).asStable())
        val posters = buildHomeFeaturedRow(original, FeaturedTestData.state(), false, true, "")
        val result = assembleAddedHomePresentation(base, null, null, null, posters)
        assertSame(services, result.rows[0]); assertSame(posters, result.lookups.rowByKey[original.key])
        assertEquals(original.key, posters.key); assertEquals(original.globalRowIndex, posters.globalRowIndex)
        assertTrue(posters.items.all { it.payload is ModernPayload.Catalog })
        assertEquals(listOf("movie:7", "series:7"), result.lookups.itemIdentitiesByRow.getValue(original.key).list)
        assertEquals(setOf("7"), result.lookups.activeCatalogItemIds.set)
    }

    @Test fun providersTypesAndFolderIdentityRemainRealAndDisjoint() {
        val state = FeaturedTestData.state(); val base = FeaturedTestData.base()
        val first = buildHomeFeaturedRow(base, state, false, true, "")
        first.items.forEachIndexed { index, item ->
            val payload = item.payload as ModernPayload.Catalog
            assertEquals("7", payload.itemId)
            assertEquals(if (index == 0) "movie" else "series", payload.itemType)
            assertEquals("https://provider.invalid", payload.addonBaseUrl)
            assertSame(state.entries[index].preview, item.metaPreview)
        }
        assertNotEquals(first.items[0].key, first.items[1].key)
        val second = buildHomeFeaturedRow(base, state.copy(selected = state.choices[1]), false, true, "")
        assertNotEquals(first.items[0].key, second.items[0].key)
        assertNotEquals((first.items[0].payload as ModernPayload.Catalog).focusKey,
            (second.items[0].payload as ModernPayload.Catalog).focusKey)
    }

    @Test fun emptyOrLoadingFolderCannotLeaveOldFolderPayloadsInTheLookups() {
        val base = FeaturedTestData.base()
        val state = FeaturedTestData.state().copy(entries = emptyList(), phase = HomeNetworkPhase.LOADING)
        val row = buildHomeFeaturedRow(base, state, false, false, "")
        val result = assembleAddedHomePresentation(ModernHomePresentationState(listOf(base).asStable()), null, null, null, row)
        assertTrue(row.items.isEmpty()); assertTrue(result.lookups.activeCatalogItemIds.isEmpty())
        assertTrue(result.lookups.itemIdentitiesByRow.getValue(base.key).isEmpty())
    }

    @Test fun artworkChangesDoNotChangeProviderOrContentIdentity() {
        val state = FeaturedTestData.state(); val base = FeaturedTestData.base()
        val plain = buildHomeFeaturedRow(base, state, true, true, "")
        val changed = buildHomeFeaturedRow(base, state, true, true, "https://custom.invalid/{type}/{id}/{shape}.webp")
        assertEquals(plain.items[0].key, changed.items[0].key)
        assertEquals(plain.items[0].payload, changed.items[0].payload)
        assertEquals("https://custom.invalid/movie/7/landscape.webp", changed.items[0].imageUrl)
        assertEquals(state.entries[0].preview.description, changed.items[0].heroPreview.description)
    }

    @Test fun otherCollectionsAndTheExistingNoFeaturedPathRemainUnchanged() {
        val services = FeaturedTestData.base(FeaturedTestData.collection().copy(id = "services", title = "Services"))
        assertSame(services, buildHomeFeaturedRow(services, FeaturedTestData.state(), false, true, ""))
        val base = ModernHomePresentationState(listOf(services).asStable())
        assertSame(base, assembleAddedHomePresentation(base, null, null, null))
    }
}
