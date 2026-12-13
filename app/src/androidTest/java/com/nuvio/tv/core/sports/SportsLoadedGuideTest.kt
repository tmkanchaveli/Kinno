package com.nuvio.tv.core.sports

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.core.livetv.*
import com.nuvio.tv.data.local.ProfileDataStore
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in read-only inspection. Never exports source URLs, headers, IDs or credentials. */
@RunWith(AndroidJUnit4::class)
class SportsLoadedGuideTest {
    @Test fun inspectConfiguredGuide() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("inspectSportsGuide") == "true")
        val context = instrumentation.targetContext
        val profile = ProfileDataStore(context, Moshi.Builder().build()).activeProfileId.first()
        val store = LiveTvStore(context)
        val settings = store.read(profile)
        val snapshot = store.readSnapshot(profile, liveTvSnapshotSignature(settings.sources, settings.epgSources),
            store.resetVersion.value, System.currentTimeMillis())
        assertNotNull("Configured guide snapshot unavailable", snapshot)
        val cached = checkNotNull(snapshot)
        val report = buildString {
            appendLine("channels=${cached.channels.size}; guideChannels=${cached.programs.size}; programmes=${cached.programs.values.sumOf { it.size }}")
            for (channel in cached.channels) {
                val programmes = cached.programs[channel.id].orEmpty()
                val relevant = programmes.filter { Regex("nations|england|spain|portugal|france|germany|scotland|georgia", RegexOption.IGNORE_CASE).containsMatchIn(it.title + " " + it.description.orEmpty()) }
                if (relevant.isNotEmpty()) {
                    appendLine("CHANNEL ${channel.name}")
                    relevant.take(12).forEach { appendLine("  ${it.startMillis}: ${it.title} | ${it.description.orEmpty().take(250)}") }
                }
            }
        }
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", report) })
    }
}
