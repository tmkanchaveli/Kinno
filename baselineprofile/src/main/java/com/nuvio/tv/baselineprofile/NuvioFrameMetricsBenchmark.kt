package com.nuvio.tv.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame timing guard rails for the TV UI.
 *
 * Every journey is measured twice: once with the baseline profile applied
 * (`CompilationMode.Partial`) and once without any compilation (`CompilationMode.None`), so the
 * effect of the profile on frame duration can be compared.
 *
 * The metrics are written by androidx.benchmark into the additional test output directory of
 * the module; see `scripts/perf_baseline.sh metrics` for the extraction step.
 *
 * A journey that reports a degraded outcome (no title to open, no playable surface, an
 * unreachable drawer entry) fails the test, because the numbers of a degraded journey do not
 * describe the guard rail. The `degradedAllowed` runner argument opts a journey out of that
 * assertion, see `degradedAllowed(journey)`.
 */
@RunWith(AndroidJUnit4::class)
class NuvioFrameMetricsBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun homeScrollWithBaselineProfile() = measure(Journey.HOME_SCROLL, WITH_PROFILE)

    @Test
    fun homeScrollWithoutCompilation() = measure(Journey.HOME_SCROLL, WITHOUT_COMPILATION)

    @Test
    fun homeCardsWithBaselineProfile() = measure(Journey.HOME_CARDS, WITH_PROFILE)

    @Test
    fun homeCardsWithoutCompilation() = measure(Journey.HOME_CARDS, WITHOUT_COMPILATION)

    @Test
    fun fastScrollWithBaselineProfile() = measure(Journey.FAST_SCROLL, WITH_PROFILE)

    @Test
    fun fastScrollWithoutCompilation() = measure(Journey.FAST_SCROLL, WITHOUT_COMPILATION)

    @Test
    fun navigationWithBaselineProfile() = measure(Journey.NAVIGATION, WITH_PROFILE)

    @Test
    fun navigationWithoutCompilation() = measure(Journey.NAVIGATION, WITHOUT_COMPILATION)

    @Test
    fun playerWithBaselineProfile() = measure(Journey.PLAYER, WITH_PROFILE)

    @Test
    fun playerWithoutCompilation() = measure(Journey.PLAYER, WITHOUT_COMPILATION)

    @Test
    fun settingsLibraryWithBaselineProfile() = measure(Journey.SETTINGS_LIBRARY, WITH_PROFILE)

    @Test
    fun settingsLibraryWithoutCompilation() = measure(Journey.SETTINGS_LIBRARY, WITHOUT_COMPILATION)

    private fun measure(journey: Journey, compilationMode: CompilationMode) {
        check(journey in setOf(Journey.HOME_SCROLL, Journey.HOME_CARDS, Journey.FAST_SCROLL)) {
            "Only Kinno Home card/row timing journeys are adapted; legacy detail/player/drawer metrics are not qualified"
        }
        val device = uiDevice()
        val packageName = resolveTargetPackage(device, BENCHMARK_TARGET_PACKAGE)
        // The journey outcome is collected from inside the measured block: a degraded journey
        // is still measured, but the test fails afterwards so the numbers are never taken from
        // a journey that did not reach its target.
        var degraded: JourneyResult? = null
        var verifyPrevious = false
        // Labels are English; require that existing test configuration without writing locale.
        device.withEnglishLocale {
            benchmarkRule.measureRepeated(
                packageName = packageName,
                metrics = listOf(FrameTimingMetric()),
                compilationMode = compilationMode,
                iterations = ITERATIONS,
                setupBlock = {
                    // Macrobenchmark setup is outside the trace/metric capture. Validate the
                    // previous iteration before resetting it; the final one is checked below.
                    if (verifyPrevious) {
                        device.verifyJourneyEndpoint(journey)
                        verifyPrevious = false
                    }
                    pressHome()
                    startActivityAndWait()
                    device.prepareForJourney(packageName)
                },
                measureBlock = {
                    val result = device.performJourney(journey)
                    verifyPrevious = true
                    if (result.degraded && degraded == null) {
                        degraded = result
                    }
                }
            )
            if (verifyPrevious) device.verifyJourneyEndpoint(journey)
        }
        val outcome = degraded
        if (outcome != null && !degradedAllowed(journey)) {
            throw IllegalStateException(
                "Journey '${outcome.journey.key}' was degraded during the benchmark: " +
                    (outcome.note.ifBlank { "no detail" })
            )
        }
    }

    /**
     * True when the `degradedAllowed` runner argument opts this journey out of the
     * degraded-journey assertion.
     *
     * The argument holds a comma separated list of journey keys, for example
     * `-Pandroid.testInstrumentationRunnerArguments.degradedAllowed=player`. The player
     * journey is the usual one on an emulator without stream sources: the detail screen
     * trailer is not reachable there, so the journey degrades by design.
     */
    private fun degradedAllowed(journey: Journey): Boolean =
        instrumentationArg("degradedAllowed")
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.contains(journey.key) == true

    private companion object {
        /**
         * Number of iterations per test method.
         *
         * Three iterations do not resolve the effect sizes of the follow-up PRs on a 4K AVD, so
         * the guard rail uses five.
         */
        const val ITERATIONS = 5

        /** Require and apply the packaged baseline profile; absence fails the test. */
        val WITH_PROFILE = CompilationMode.Partial(BaselineProfileMode.Require)

        /** No compilation at all, the cold guard rail. */
        val WITHOUT_COMPILATION = CompilationMode.None()
    }
}
