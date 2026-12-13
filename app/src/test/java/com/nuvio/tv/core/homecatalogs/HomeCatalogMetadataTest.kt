package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.core.tmdb.TmdbApiKeyPersistence
import com.nuvio.tv.core.tmdb.TmdbApiKeyStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.data.remote.api.TmdbGenre
import com.nuvio.tv.domain.model.ContentType
import com.squareup.moshi.Moshi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class HomeCatalogMetadataTest {
    private class Keys(private var value: String?) : TmdbApiKeyPersistence {
        override fun read() = value
        override fun write(value: String?) { this.value = value }
    }

    @Test fun movieHydrationMakesOneDetailsCallAndNeverPresentsTmdbScoreAsImdb() = runTest {
        val api = mockk<TmdbApi>()
        val keys = TmdbApiKeyStore(Keys("a".repeat(32))) // Synthetic in-memory key only.
        val source = TmdbHomeCatalogMetadata(api, keys)
        val reference = HomeCatalogReference(42, "tt1234567", "Source title", ContentType.MOVIE, 2026)
        coEvery { api.getMovieDetails(42, "", "ka-GE") } returns Response.success(TmdbDetailsResponse(
            id = 42, title = "Localized title", posterPath = "/poster.jpg", backdropPath = "/backdrop.jpg",
            voteAverage = 9.1, releaseDate = "2026-01-02", genres = listOf(TmdbGenre(18, "Drama")),
        ))
        val preview = reference.preview(source.get(reference, "ka-GE", source.configuration().revision))
        assertEquals("tt1234567", preview.id)
        assertEquals("Localized title", preview.name)
        assertEquals("https://image.tmdb.org/t/p/w500/poster.jpg", preview.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/backdrop.jpg", preview.background)
        assertEquals(listOf("Drama"), preview.genres)
        assertNull(preview.imdbRating)
        coVerify(exactly = 1) { api.getMovieDetails(42, "", "ka-GE") }
        confirmVerified(api)
    }

    @Test fun showUsesTvDetailsAndRejectsForeignImageUrlsAndMismatchedIdentity() = runTest {
        val api = mockk<TmdbApi>()
        val source = TmdbHomeCatalogMetadata(api, TmdbApiKeyStore(Keys("a".repeat(32))))
        val reference = HomeCatalogReference(7, null, "Show", ContentType.SERIES, null)
        coEvery { api.getTvDetails(7, "", "en-US") } returns Response.success(TmdbDetailsResponse(
            id = 7, name = "Show", posterPath = "https://outside.invalid/p.jpg", backdropPath = "/valid.jpg",
        ))
        val details = source.get(reference, "en-US", source.configuration().revision)
        assertNotNull(details)
        assertNull(details!!.poster)
        assertEquals("https://image.tmdb.org/t/p/w1280/valid.jpg", details.background)
        coEvery { api.getTvDetails(7, "", "en-US") } returns Response.success(TmdbDetailsResponse(id = 8))
        assertNull(source.get(reference, "en-US", source.configuration().revision))
        coVerify(exactly = 2) { api.getTvDetails(7, "", "en-US") }
        confirmVerified(api)
    }

    @Test fun missingKeyNeverMakesARequest() = runTest {
        val api = mockk<TmdbApi>()
        val source = TmdbHomeCatalogMetadata(api, TmdbApiKeyStore(Keys(null)))
        val config = source.configuration()
        assertFalse(config.configured)
        assertNull(source.get(HomeCatalogReference(1, null, "Source", ContentType.MOVIE, null), "en-US", config.revision))
        confirmVerified(api)
    }

    @Test fun hydrationCannotChangeStubIdentityEvenWhenRawDetailsSupplyAnotherImdbId() = runTest {
        val api = mockk<TmdbApi>()
        val source = TmdbHomeCatalogMetadata(api, TmdbApiKeyStore(Keys("a".repeat(32))))
        // The real details DTO intentionally does not promote this raw IMDb field into the shelf identity.
        val details = Moshi.Builder().build().adapter(TmdbDetailsResponse::class.java).fromJson(
            """{"id":42,"title":"Hydrated title","poster_path":"/poster.jpg","imdb_id":"tt9999999"}""",
        )!!
        coEvery { api.getMovieDetails(42, "", "en-US") } returns Response.success(details)
        val references = listOf(
            HomeCatalogReference(42, null, "Source title", ContentType.MOVIE, 2026),
            HomeCatalogReference(42, "tt1234567", "Source title", ContentType.MOVIE, 2026),
        )
        for (reference in references) {
            val stub = reference.preview()
            val hydrated = reference.preview(source.get(reference, "en-US", source.configuration().revision))
            assertEquals(stub.id, hydrated.id)
            assertEquals(stub.type, hydrated.type)
            assertEquals(stub.imdbId, hydrated.imdbId)
            assertEquals("Hydrated title", hydrated.name)
        }
        assertEquals("tmdb:42", references.first().preview().id)
    }
}
