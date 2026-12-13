package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.MainActivity
import com.nuvio.tv.data.mediaserver.AndroidServerPersistence
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.HomeLayout
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit setup for the disposable emulator. Never opens personal provider configurations. */
@RunWith(AndroidJUnit4::class)
class LocalVodFixtureSeedTest {
    @Test
    fun installLoopbackSourcesInDisposableEmulator() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("kinnoLocalVodFixture") == "1")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "app.nuviofork.tv.debug")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        seed(ctx, "http://10.0.2.2:18995")
    }

    @Test
    fun installLoopbackSourcesInSeparateHardwareLabPackage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("kinnoHardwareVodLab") == "1")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "app.nuviofork.tv.vodlab")
        seed(ctx, "http://127.0.0.1:18995")
    }

    private fun seed(ctx: Context, base: String) {
        val connection = """{"connections":[{"id":"benchconn","providerId":"jellyfin","name":"Fixture Resolver","address":"$base","remoteServerId":"benchserver","remoteUserId":"benchuser","userName":"fixture","credentialRef":"fixture","libraries":[{"id":"benchlibrary","name":"Fixture","kind":"MOVIE"}]}],"tokens":{"fixture":"fixture-only"}}"""
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var app: MainActivity
            scenario.onActivity { app = it }
            check(!app.authManager.isAuthenticated && app.profileManager.activeProfileId.value == 1)
            val storage = AndroidServerPersistence(ctx)
            val existing = storage.read(1)
            check(existing.isNullOrBlank() || existing == connection || existing.contains("\"connections\":[]"))
            storage.write(1, connection)
            runBlocking {
                app.addonPreferences.addAddon("$base/fixture/manifest.json")
                app.layoutPreferenceDataStore.setLayout(HomeLayout.MODERN)
                app.experienceModeDataStore.setMode(ExperienceMode.ADVANCED)
                app.experienceModeDataStore.setAddonSetupSkipped(true)
                app.appOnboardingDataStore.setHasSeenAuthQrOnFirstLaunch(true)
            }
        }
    }
}
