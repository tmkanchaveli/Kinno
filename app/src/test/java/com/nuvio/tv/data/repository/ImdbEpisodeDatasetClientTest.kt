package com.nuvio.tv.data.repository

import com.squareup.moshi.Moshi
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

class ImdbEpisodeDatasetClientTest {
    private val server = MockWebServer()
    private lateinit var client: ImdbEpisodeDatasetClient
    @Before fun setUp() {
        server.start()
        client = ImdbEpisodeDatasetClient(OkHttpClient(), Moshi.Builder().build(), server.url("/shows/"))
    }
    @After fun tearDown() { server.shutdown() }
    private fun body(id: String = "tt26598805", entries: String = "\"1\":{\"r\":7.5,\"v\":979}") =
        """{"id":"$id","seasons":{"1":{$entries}}}"""

    @Test fun usesParentShardAndGenuineEpisodeScore() {
        server.enqueue(MockResponse().setBody(body()))
        assertEquals(mapOf((1 to 1) to 7.5), client.fetch("tt26598805"))
        assertEquals("/shows/tt26598805.json", server.takeRequest().path)
    }
    @Test fun rejectsForeignParentRatherThanShowingAnotherSeries() {
        server.enqueue(MockResponse().setBody(body("tt0903747")))
        assertTrue(client.fetch("tt26598805").isEmpty())
    }
    @Test fun validatesVotesRangeEpisodeNumberAndMissingValues() {
        server.enqueue(MockResponse().setBody(body(entries = """
            "1":{"r":7.5,"v":10},"2":{"r":8.0,"v":9},"3":{"r":11.0,"v":99},
            "4":{"r":0.0,"v":99},"5":{"v":99},"0":{"r":9.0,"v":99},"x":{"r":8.0,"v":99}
        """)))
        assertEquals(mapOf((1 to 1) to 7.5), client.fetch("tt26598805"))
    }
    @Test fun missingShardIsHonestAbsence() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(client.fetch("tt26598805").isEmpty())
    }
    @Test(expected = IOException::class) fun capsUnknownLengthResponseBeforeParsing() {
        server.enqueue(MockResponse().setChunkedBody(" ".repeat(512 * 1024 + 1), 8192))
        client.fetch("tt26598805")
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsArbitraryPathsBeforeNetwork() {
        client.fetch("../tt26598805")
    }
}
