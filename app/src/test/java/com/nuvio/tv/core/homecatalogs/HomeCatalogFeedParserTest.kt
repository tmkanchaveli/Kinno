package com.nuvio.tv.core.homecatalogs

import com.nuvio.tv.domain.model.ContentType
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class HomeCatalogFeedParserTest {
    private val movies = HOME_CATALOGS.first()

    @Test fun sourceOrderAndFirstTypedIdentityArePreservedWithoutSortingRankWeights() {
        val parsed = parseHomeCatalogFeed("""[
          {"id":2,"title":"First","mediatype":"movie","rank":9000,"adult":false},
          {"id":1,"title":"Second","mediatype":"movie","rank":1000,"adult":0},
          {"id":2,"title":"Duplicate","mediatype":"movie","rank":1,"adult":false}
        ]""", movies)
        assertEquals(listOf(2, 1), parsed.map { it.tmdbId })
        assertEquals(listOf("First", "Second"), parsed.map { it.title })
    }

    @Test fun invalidAdultAndWrongTypeEntriesAreFilteredBeforeTopTenLimit() {
        val invalid = listOf(
            """{"id":100,"title":"Adult","mediatype":"movie","adult":true}""",
            """{"id":101,"title":"Adult text","mediatype":"movie","adult":"TRUE"}""",
            """{"id":102,"title":"Unknown policy","mediatype":"movie","adult":null}""",
            """{"id":103,"title":"Wrong type","mediatype":"show","adult":false}""",
            """{"id":-1,"title":"Bad ID","mediatype":"movie","adult":false}""",
            """{"id":104,"title":true,"mediatype":"movie","adult":false}""",
            "null",
        )
        val valid = (1..15).map { """{"id":$it,"title":"Film $it","mediatype":"movie","adult":false}""" }
        val input = (invalid + valid.take(2) + valid.first() + valid.drop(2)).joinToString(",", "[", "]")
        val result = parseHomeCatalogFeed(input, HOME_CATALOGS.first { it.id == "top10_movies" })
        assertEquals((1..10).toList(), result.map { it.tmdbId })
    }

    @Test fun showsUseSeriesIdentityAndOptionalFieldsNeverInventMetadata() {
        val definition = HOME_CATALOGS.first { it.id == "trending_shows" }
        val result = parseHomeCatalogFeed("""[
          {"id":123,"title":"Real title","mediatype":"show","imdb_id":"tt1234567","release_year":2026},
          {"id":124,"title":"Only source title","mediatype":"show","imdb_id":"unsafe","release_year":"unknown"}
        ]""", definition)
        assertEquals(ContentType.SERIES, result.first().type)
        assertEquals("tt1234567", result.first().preview().id)
        val fallback = result.last().preview()
        assertEquals("tmdb:124", fallback.id)
        assertEquals("Only source title", fallback.name)
        assertNull(fallback.poster)
        assertNull(fallback.imdbRating)
        assertNull(fallback.releaseInfo)
    }

    @Test fun malformedRootIsFailureButValidEmptyListIsAuthoritative() {
        listOf("{", "{}", "null", "{\"items\":[]}").forEach { body ->
            assertTrue(runCatching { parseHomeCatalogFeed(body, movies) }.exceptionOrNull() is HomeCatalogException)
        }
        assertTrue(parseHomeCatalogFeed("[]", movies).isEmpty())
    }

    @Test fun parserNeverSearchesBeyondTwoHundredFiftySourceReferences() {
        val bad = List(250) { "null" }
        val extra = """{"id":1,"title":"Beyond cap","mediatype":"movie"}"""
        assertTrue(parseHomeCatalogFeed((bad + extra).joinToString(",", "[", "]"), movies).isEmpty())
    }

    @Test fun bodyReaderRejectsOversizeInvalidUtf8AndCancellation() {
        assertTrue(runCatching { readHomeCatalogBody(ByteArrayInputStream(ByteArray(HOME_CATALOG_MAX_BYTES + 1))) }
            .exceptionOrNull() is HomeCatalogException)
        assertTrue(runCatching { readHomeCatalogBody(ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28))) }
            .exceptionOrNull() is HomeCatalogException)
        var reads = 0
        val input = object : ByteArrayInputStream("[]".toByteArray()) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int { reads++; return super.read(bytes, offset, length) }
        }
        assertTrue(runCatching { readHomeCatalogBody(input) { false } }.exceptionOrNull() is HomeCatalogException)
        assertEquals(0, reads)
        assertEquals("[]", readHomeCatalogBody(ByteArrayInputStream("[]".toByteArray())))
    }

    @Test fun utf8ByteCapAppliesEvenWhenCharacterCountFits() {
        val body = "\"" + "ა".repeat(HOME_CATALOG_MAX_BYTES / 2) + "\""
        assertTrue(runCatching { parseHomeCatalogFeed(body, movies) }.exceptionOrNull() is HomeCatalogException)
    }

    @Test fun shippedSourcesRetainNineUniqueAnonymousAllowlistedEndpointsAndGenuineCaps() {
        assertEquals(9, HOME_CATALOGS.size)
        assertEquals(9, HOME_CATALOGS.map { it.id }.distinct().size)
        assertEquals(9, HOME_CATALOGS.map { it.url }.distinct().size)
        assertTrue(HOME_CATALOGS.all { it.url.startsWith("https://mdblist.com/lists/") && it.url.endsWith("/json") && '?' !in it.url })
        assertEquals(listOf("top10_movies", "top10_shows"), HOME_CATALOGS.filter { it.maxItems == 10 }.map { it.id })
        assertTrue(HOME_CATALOGS.first { it.id == "just_added" }.url.endsWith("/latest-movies-digital-release/json"))
    }
}
