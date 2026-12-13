package com.nuvio.tv.baselineprofile

import android.util.Log
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/**
 * Text labels rendered by the app on the TV surfaces the journeys walk through.
 * Kept in one place so a copy change only needs a single edit.
 *
 * The labels are matched **exactly** (see [awaitExactText] and [awaitExactDesc]): a substring
 * match made `Play` select the `Play trailer` button and made the `Sources`/`Subtitles`
 * headings of the settings screen look like the player overlay.
 */
internal object Labels {
    const val ONBOARDING_SKIP = "Continue without account"
    const val ONBOARDING_ADVANCED = "Advanced"
    const val ONBOARDING_ESSENTIAL = "Essential"
    const val ONBOARDING_CONTINUE = "Continue"
    const val PROFILE_FIRST = "Profile 1"
    const val PROFILE_SCREEN = "watching?"
    const val PLAY = "Play"
    const val PLAY_TRAILER = "Play trailer"
    const val EPISODES = "Episodes"
    const val LIBRARY = "Library"
    const val SETTINGS = "Settings"

    /** Exact texts that identify the detail screen. */
    val DETAIL_MARKERS = listOf(
        "Add to library",
        "Mark as watched",
        "Play trailer",
        "Playback unavailable"
    )

    /** Exact texts of the player overlay (the transport bar of the trailer player). */
    val PLAYER_TEXT_MARKERS = listOf(
        "Press back to exit trailer"
    )

    /**
     * Exact content descriptions of the player overlay.
     *
     * These are matched as content descriptions only: the settings screens carry the same words
     * as plain text, so a text match would report the player on a screen that has no player.
     */
    val PLAYER_DESC_MARKERS = listOf(
        "Pause",
        "Sources",
        "Subtitles"
    )

    /** Title of the stream picker, which the player opens when a source has to be picked. */
    const val SOURCES_TITLE = "Sources"
    const val HOME = "Home"
    const val LIVE_TV = "Live TV"
    const val SPORTS = "Sports"
    const val CONTINUE_WATCHING = "Continue Watching"
    const val NETWORKS = "On your networks"
    const val GENRES = "Browse by genre"
    const val BROWSE_NETWORK = "Browse network"
}

/** Application id of the release build of the app, the app under test of the profile collection. */
internal const val DEFAULT_TARGET_PACKAGE = "app.nuviofork.tv"

/** Application id of the benchmark build of the app, it carries the `.debug` suffix. */
internal const val BENCHMARK_TARGET_PACKAGE = "app.nuviofork.tv.debug"

internal const val PROFILE_NAME_ARGUMENT = "kinnoProfileName"
private val KINNO_PACKAGES = setOf(DEFAULT_TARGET_PACKAGE, BENCHMARK_TARGET_PACKAGE,
    "app.nuviofork.tv.store", "app.nuviofork.tv.store.debug")
private var resolvedKinnoPackage: String? = null

/** Application id of this test module, never a valid app-under-test package. */
internal const val TEST_MODULE_PACKAGE = "com.nuvio.tv.baselineprofile"

/**
 * Runner argument the baseline profile gradle plugin fills with the application id of the
 * tested APK. It is the authoritative source of the package under test.
 */
internal const val TARGET_PACKAGE_ARGUMENT = "androidx.benchmark.targetPackageName"

private const val LOG_TAG = "NuvioBaselineProfile"

/** Default time budget for a single UI expectation before a journey gives up. */
internal const val UI_TIMEOUT_MS = 8_000L

/** Longer budget used while waiting for remote catalog content to land. */
internal const val CONTENT_TIMEOUT_MS = 20_000L

/** The device the instrumentation runs on. */
internal fun uiDevice(): UiDevice =
    UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

/** Reads an instrumentation argument, falling back to [default] when it was not supplied. */
internal fun instrumentationArg(name: String, default: String? = null): String? =
    InstrumentationRegistry.getArguments().getString(name)?.takeIf { it.isNotBlank() } ?: default

/**
 * Resolves the package id of the app under test.
 *
 * The instrumentation of this module is *self-instrumenting*: the target context of the
 * instrumentation is the benchmark APK itself (`com.nuvio.tv.baselineprofile`), never the app
 * under test. The target context is therefore only usable when it names a real app.
 *
 * The explicit runner argument wins; otherwise the caller's exact variant is required.
 * Missing or foreign packages fail before navigation. Neither the instrumentation context
 * nor another installed Nuvio app is a fallback.
 *
 * @param expected the package id the caller knows the app under test has.
 */
internal fun resolveTargetPackage(device: UiDevice, expected: String): String {
    resolvedKinnoPackage = null
    val pluginTarget = instrumentationArg(TARGET_PACKAGE_ARGUMENT)
    val installed = runCatching {
        device.executeShellCommand("pm list packages app.nuviofork.tv")
            .lineSequence().map { it.trim() }.filter { it.startsWith("package:") }
            .map { it.removePrefix("package:") }.toSet()
    }.getOrElse { throw IllegalStateException("Cannot inspect installed Kinno target; no navigation sent", it) }
    val resolved = selectKinnoTargetPackage(pluginTarget, expected, installed)
    resolvedKinnoPackage = resolved
    Log.i(LOG_TAG, "Verified installed Kinno target: $resolved")
    return resolved
}

/** Pure target policy, tested without navigating the installed app. */
internal fun selectKinnoTargetPackage(requested: String?, expected: String, installed: Set<String>): String {
    val selected = requested ?: expected
    require(selected in KINNO_PACKAGES) { "Unsupported benchmark target; pass the exact Kinno application id" }
    check(selected in installed) { "Kinno target '$selected' is not installed; no fallback or navigation allowed" }
    return selected
}

internal fun benchmarkTargetPackage(): String = checkNotNull(resolvedKinnoPackage) {
    "Resolve the exact installed Kinno target before a journey"
}

internal fun benchmarkProfileName(): String = checkNotNull(instrumentationArg(PROFILE_NAME_ARGUMENT)) {
    "Supply $PROFILE_NAME_ARGUMENT for an existing, unlocked profile; automatic setup is disabled"
}

internal fun UiDevice.assertKinnoForeground(packageName: String = benchmarkTargetPackage()) {
    check(currentPackageName == packageName && hasObject(By.pkg(packageName))) {
        "Expected Kinno '$packageName' in the foreground; no activation sent"
    }
}

/** Waits for a node whose text or content description contains [text]. */
internal fun UiDevice.awaitText(text: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        val found = runCatching {
            findObject(By.textContains(text)) != null || findObject(By.descContains(text)) != null
        }.getOrDefault(false)
        if (found) return true
        Thread.sleep(150)
    }
    return false
}

/** Waits for a node whose text or content description contains one of [texts]. */
internal fun UiDevice.awaitAnyText(vararg texts: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (texts.any { awaitText(it, timeoutMs = 500L) }) return true
    }
    return false
}

/**
 * Waits for a node whose text is exactly [text].
 *
 * An exact match is what keeps `Play` from selecting `Play trailer` or `Playback unavailable`.
 */
internal fun UiDevice.awaitExactText(text: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        val found = runCatching { findObject(By.text(text)) != null }.getOrDefault(false)
        if (found) return true
        Thread.sleep(150)
    }
    return false
}

/** Waits for a node whose content description is exactly [desc]. */
internal fun UiDevice.awaitExactDesc(desc: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        val found = runCatching { findObject(By.desc(desc)) != null }.getOrDefault(false)
        if (found) return true
        Thread.sleep(150)
    }
    return false
}

/** Waits for a node whose text is exactly one of [texts]. */
internal fun UiDevice.awaitAnyExactText(vararg texts: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        val found = runCatching {
            texts.any { findObject(By.text(it)) != null }
        }.getOrDefault(false)
        if (found) return true
        Thread.sleep(150)
    }
    return false
}

/** Waits for a node whose content description is exactly one of [descs]. */
internal fun UiDevice.awaitAnyExactDesc(vararg descs: String, timeoutMs: Long = UI_TIMEOUT_MS): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        val found = runCatching {
            descs.any { findObject(By.desc(it)) != null }
        }.getOrDefault(false)
        if (found) return true
        Thread.sleep(150)
    }
    return false
}

/**
 * All nodes carrying [label] as text or as content description.
 *
 * Only exact matches are returned: a substring match is what made the journeys select the
 * wrong control (for example `Play` on `Play trailer`).
 */
private fun UiDevice.nodesFor(label: String): List<androidx.test.uiautomator.UiObject2> =
    runCatching {
        val pkg = benchmarkTargetPackage()
        findObjects(By.pkg(pkg).text(label)) + findObjects(By.pkg(pkg).desc(label))
    }.getOrDefault(emptyList())

/** True when a node carrying [label] currently owns the focus. */
internal fun UiDevice.isFocusedLabel(label: String, pattern: Pattern): Boolean {
    return try {
        val focused = findObject(By.pkg(benchmarkTargetPackage()).focused(true)) ?: return false
        if (focused.text?.equals(label, ignoreCase = true) == true) return true
        if (focused.contentDescription?.equals(label, ignoreCase = true) == true) return true
        // Require the focused node to be the clickable control itself so a large parent
        // container is not mistaken for the button.
        focused.isClickable && focused.findObject(By.text(pattern)) != null
    } catch (e: StaleObjectException) {
        false
    }
}

/**
 * True when the focused element is the control that carries [label].
 *
 * Compose can put the label in a child of the focused control. Match that subtree,
 * not a nearby label whose bounds happen to be contained by a large parent.
 */
internal fun UiDevice.isFocusOn(label: String): Boolean {
    return try {
        val focused = findObject(By.pkg(benchmarkTargetPackage()).focused(true)) ?: return false
        focused.text == label || focused.contentDescription == label ||
            focused.findObject(By.text(label)) != null || focused.findObject(By.desc(label)) != null
    } catch (e: StaleObjectException) {
        false
    }
}

/**
 * Moves D-pad focus until the control carrying [label] is focused and then selects it.
 * TV devices have no touch input, so every journey has to drive the focus engine.
 *
 * The label is matched exactly, so `Play` never selects the `Play trailer` button.
 *
 * Failure to focus the exact control is a failure. There is no touch/click fallback.
 */
internal fun UiDevice.focusAndSelect(label: String, maxSteps: Int = 24, requireGone: Boolean = true): Boolean {
    if (!awaitExactText(label, timeoutMs = 10_000) &&
        !awaitExactDesc(label, timeoutMs = 1_000)
    ) {
        return false
    }
    var selected = false
    repeat(maxSteps) { step ->
        assertKinnoForeground()
        if (isFocusOn(label) || isFocusedLabel(label, Pattern.compile(Pattern.quote(label)))) {
            assertKinnoForeground()
            pressDPadCenter()
            waitForIdle()
            Thread.sleep(1_200)
            selected = true
            // Treat the step as done only once the label is gone, so a mis-selection keeps searching.
            if (!requireGone) return true
            if (wait(Until.gone(By.text(label)), 4_000) == true) return true
        }
        // Alternate directions so both vertical lists and side-by-side cards are reachable.
        if (step % 2 == 0) pressDPadDown() else pressDPadRight()
        waitForIdle()
        Thread.sleep(220)
    }
    return selected
}

/** Presses a D-pad direction [steps] times, pausing long enough for the UI to settle. */
internal fun UiDevice.dpad(direction: String, steps: Int, delayMs: Long = 140L) {
    repeat(steps) {
        when (direction) {
            "right" -> pressDPadRight()
            "left" -> pressDPadLeft()
            "down" -> pressDPadDown()
            "up" -> pressDPadUp()
            else -> error("Unsupported direction '$direction'; no activation sent")
        }
        waitForIdle()
        Thread.sleep(delayMs)
    }
}

/** Retains the current English test configuration; never changes device locale/settings. */
internal fun UiDevice.withEnglishLocale(block: () -> Unit) {
    val language = InstrumentationRegistry.getInstrumentation().context.resources.configuration.locales[0].language
    check(language == "en") { "Use a preconfigured English test device; benchmark will not change its locale" }
    block()
}

private fun UiDevice.hasHeaderLabel(label: String): Boolean = nodesFor(label).any {
    val bounds = it.visibleBounds
    !bounds.isEmpty && bounds.bottom <= displayHeight / 5
}

internal fun UiDevice.isKinnoHomeVisible(): Boolean =
    currentPackageName == benchmarkTargetPackage() &&
        listOf(Labels.HOME, Labels.LIVE_TV, Labels.SPORTS).all { hasHeaderLabel(it) } &&
        listOf(Labels.NETWORKS, Labels.GENRES).any { nodesFor(it).isNotEmpty() }

internal fun UiDevice.assertKinnoHome(profileName: String = benchmarkProfileName()) {
    assertKinnoForeground()
    check(isKinnoHomeVisible()) { "Modern Kinno Home rows and horizontal header are not verified" }
    check(hasHeaderLabel(profileName)) { "Expected profile is not observable in Kinno's header; no activation sent" }
}

private fun UiDevice.isHomeHeaderFocused(): Boolean {
    return try {
        val focused = findObject(By.pkg(benchmarkTargetPackage()).focused(true)) ?: return false
        // Compose 1.11.2 marks selected Role.Tab nodes accessibility-clickable=false
        // (AndroidComposeViewAccessibilityDelegateCompat:825-833). This does not
        // remove NavigationTab's remote-key activation. Verify the actual focus,
        // enabled/focusable state, exact label subtree and unchanged header bounds.
        focused.isEnabled && focused.isFocusable && focused.isFocused &&
            focused.visibleBounds.bottom <= displayHeight / 5 &&
            (focused.text == Labels.HOME || focused.contentDescription == Labels.HOME ||
                focused.findObject(By.text(Labels.HOME)) != null ||
                focused.findObject(By.desc(Labels.HOME)) != null)
    } catch (e: StaleObjectException) {
        false
    }
}

/** Existing data only: no onboarding, addon installation, PIN entry or profile creation. */
internal fun UiDevice.prepareHome(packageName: String) {
    check(packageName == benchmarkTargetPackage()) { "Preparation target differs from the verified package" }
    check(instrumentationArg("addonManifestUrl") == null) {
        "Configure benchmark sources before running; current-device preparation never installs addons"
    }
    val profile = benchmarkProfileName()
    assertKinnoForeground(packageName)
    if (hasObject(By.pkg(packageName).text("Who's watching?"))) {
        val matches = nodesFor(profile).map { node ->
            var control = node
            var depth = 0
            while (!control.isFocusable && depth++ < 6) {
                control = control.parent ?: break
            }
            control.visibleBounds.flattenToString()
        }.distinct()
        check(matches.size == 1) { "Expected one visible profile named by $PROFILE_NAME_ARGUMENT; no profile activated" }
        var selected = false
        repeat(12) {
            if (!selected) {
                assertKinnoForeground(packageName)
                check(hasObject(By.pkg(packageName).text("Who's watching?"))) { "Profile picker changed before verified selection" }
                if (isFocusOn(profile)) {
                    pressDPadCenter()
                    selected = true
                } else {
                    val target = nodesFor(profile).firstOrNull()?.visibleBounds ?: error("Expected profile is no longer visible")
                    val current = findObject(By.pkg(packageName).focused(true))?.visibleBounds
                        ?: error("Profile picker has no verified focus")
                    when {
                        target.centerY() < current.top -> pressDPadUp()
                        target.centerY() > current.bottom -> pressDPadDown()
                        target.centerX() < current.centerX() -> pressDPadLeft()
                        else -> pressDPadRight()
                    }
                    waitForIdle()
                }
            }
        }
        check(selected) { "Could not focus the requested profile; no fallback activation" }
        // Untimed setup only. The existing startup cover has a 3s abort timeout;
        // do not abort it with the first navigation key or call this a readiness measurement.
        Thread.sleep(3_500)
    }
    val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
    while (SystemClock.uptimeMillis() < deadline && !hasHeaderLabel(profile)) Thread.sleep(100)
    check(hasHeaderLabel(profile)) { "Expected profile/header unavailable; finish setup or unlock manually" }
    // Directional-only approach to the header. Center is sent solely to its verified Home tab.
    repeat(20) {
        assertKinnoForeground(packageName)
        if (isHomeHeaderFocused()) {
            pressDPadCenter()
            val homeDeadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
            while (SystemClock.uptimeMillis() < homeDeadline && !isKinnoHomeVisible()) Thread.sleep(100)
            assertKinnoHome(profile)
            waitForIdle()
            return
        }
        val focused = findObject(By.pkg(packageName).focused(true))
        if (focused == null) {
            // Instrumentation/accessibility attach can leave a confirmed Home
            // without a focused node. Directional recovery never activates content.
            assertKinnoHome(profile)
            check(pressDPadUp()) { "Could not send directional focus recovery" }
            waitForIdle()
            return@repeat
        }
        if (focused.visibleBounds.bottom <= displayHeight / 5) pressDPadLeft() else pressDPadUp()
        waitForIdle()
    }
    error("Could not focus Kinno's Home header; no content activated")
}

/** Verify the first CW card from its row heading, without using a title tied to account data. */
internal fun UiDevice.assertKinnoCwCard() {
    assertKinnoHome()
    val focused = findObject(By.pkg(benchmarkTargetPackage()).focused(true)) ?: error("No focused CW control")
    val headingBottom = nodesFor(Labels.CONTINUE_WATCHING).maxOfOrNull { it.visibleBounds.bottom }
        ?: error("Continue Watching row is unavailable")
    val bounds = focused.visibleBounds
    check(focused.isClickable && bounds.top >= headingBottom && bounds.top <= headingBottom + displayHeight / 10 &&
        bounds.left <= displayWidth / 8 && bounds.width() < displayWidth / 2 && bounds.height() > displayHeight / 10) {
        "Expected first CW card, not header/hero/tab; no content activated"
    }
}

internal fun UiDevice.focusKinnoHomeCards() {
    check(isHomeHeaderFocused()) { "Home entry must start with its verified header focused" }
    pressDPadDown()
    waitForIdle()
    assertKinnoCwCard()
}

/** Read only; called outside measured frame windows. */
internal fun UiDevice.assertKinnoHomeRowEndpoint() {
    assertKinnoHome()
    val focused = findObject(By.pkg(benchmarkTargetPackage()).focused(true)) ?: error("No Home row focus")
    check(isFocusOn(Labels.BROWSE_NETWORK) && focused.visibleBounds.top > displayHeight / 5) {
        "Expected Browse network after the narrow vertical route"
    }
}

/** Presses back and waits for the app to settle. */
internal fun UiDevice.goBack(steps: Int = 1) {
    repeat(steps) {
        assertKinnoForeground()
        if (isKinnoHomeVisible()) return
        pressBack()
        waitForIdle()
        Thread.sleep(700)
    }
}
