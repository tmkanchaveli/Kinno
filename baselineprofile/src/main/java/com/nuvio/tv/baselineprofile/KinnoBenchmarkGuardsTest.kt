package com.nuvio.tv.baselineprofile

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Policy tests do not resolve UiDevice, launch apps, reset compilation or read accounts. */
@RunWith(AndroidJUnit4::class)
class KinnoBenchmarkGuardsTest {
    @Test fun requestedKinnoVariantWinsOnlyWhenExactlyInstalled() {
        val installed = setOf(DEFAULT_TARGET_PACKAGE, BENCHMARK_TARGET_PACKAGE, "com.nuvio.tv.debug")
        assertEquals(BENCHMARK_TARGET_PACKAGE,
            selectKinnoTargetPackage(BENCHMARK_TARGET_PACKAGE, DEFAULT_TARGET_PACKAGE, installed))
    }

    @Test fun absentRequestedVariantCannotFallBackToAnotherInstalledApp() {
        assertThrows(IllegalStateException::class.java) {
            selectKinnoTargetPackage(BENCHMARK_TARGET_PACKAGE, DEFAULT_TARGET_PACKAGE,
                setOf(DEFAULT_TARGET_PACKAGE, "com.nuvio.tv.debug"))
        }
    }

    @Test fun absentArgumentRequiresTheCallersExactVariant() {
        assertEquals(DEFAULT_TARGET_PACKAGE,
            selectKinnoTargetPackage(null, DEFAULT_TARGET_PACKAGE, setOf(DEFAULT_TARGET_PACKAGE)))
        assertThrows(IllegalStateException::class.java) {
            selectKinnoTargetPackage(null, DEFAULT_TARGET_PACKAGE, setOf(BENCHMARK_TARGET_PACKAGE))
        }
    }

    @Test fun foreignLookalikeAndSelfInstrumentingPackagesAreRejectedEvenIfInstalled() {
        for (candidate in listOf("com.nuvio.tv.debug", TEST_MODULE_PACKAGE,
            "app.nuviofork.tv.debug.evil", "app.nuviofork.tv.debug; input keyevent 23")) {
            assertThrows(IllegalArgumentException::class.java) {
                selectKinnoTargetPackage(candidate, BENCHMARK_TARGET_PACKAGE, setOf(candidate))
            }
        }
    }

    @Test fun explicitlyInstalledStoreVariantsAreSupportedWithoutPrefixMatching() {
        for (candidate in listOf("app.nuviofork.tv.store", "app.nuviofork.tv.store.debug")) {
            assertEquals(candidate, selectKinnoTargetPackage(candidate, DEFAULT_TARGET_PACKAGE, setOf(candidate)))
        }
    }
}

/** Explicit selector only: read-only setup/navigation smoke, never a performance number. */
@RunWith(AndroidJUnit4::class)
class KinnoHomeJourneySmokeTest {
    @Test fun namedProfileAndHorizontalHomeJourneysHaveVerifiedEndpoints() {
        val device = uiDevice()
        val pkg = resolveTargetPackage(device, BENCHMARK_TARGET_PACKAGE)
        device.withEnglishLocale {
            for (journey in listOf(Journey.HOME_CARDS, Journey.FAST_SCROLL, Journey.HOME_SCROLL)) {
                device.prepareForJourney(pkg)
                val result = device.performJourney(journey)
                check(!result.degraded)
                device.verifyJourneyEndpoint(journey)
                logJourneyOutcome(result)
            }
        }
    }
}
