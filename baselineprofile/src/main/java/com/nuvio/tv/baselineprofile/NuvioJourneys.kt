package com.nuvio.tv.baselineprofile

import android.util.Log
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice

private const val LOG_TAG = "NuvioJourneys"

/** The user journeys that are compiled into the baseline profile and measured by the benchmark. */
internal enum class Journey(val key: String) {
    /** Modern Home: 3 Down/3 Up twice, from first CW card to Browse network. */
    HOME_SCROLL("home-scroll"),

    /** Modern Home: 4 Right/4 Left three times, from the first CW card. */
    HOME_CARDS("home-cards"),

    /** Home screen: rapid focus fling used as the fast-scroll guard rail. */
    FAST_SCROLL("fast-scroll"),

    /** Home to detail to episodes and back. */
    NAVIGATION("navigation"),

    /** Detail screen to player, including the overlay show/hide cycle. */
    PLAYER("player"),

    /** Drawer walk over the library and the settings screens. */
    SETTINGS_LIBRARY("settings-library")
}

/** Outcome of a journey, used to report how much of the journey was actually reachable. */
internal data class JourneyResult(
    val journey: Journey,
    val reachedDetail: Boolean = false,
    val reachedPlayer: Boolean = false,
    val degraded: Boolean = false,
    val note: String = ""
)

/**
 * Runs [journey] on the device, preparation included.
 *
 * Every journey is tolerant: a missing catalog, an absent player or an empty row only marks
 * the journey as degraded instead of throwing, so one slow screen never fails the whole run.
 */
internal fun UiDevice.runJourney(journey: Journey, packageName: String): JourneyResult {
    return try {
        prepareForJourney(packageName)
        performJourney(journey).also { if (!it.degraded) verifyJourneyEndpoint(journey) }
    } catch (e: Exception) {
        JourneyResult(journey, degraded = true, note = "exception: ${e.message}")
    }
}

/**
 * Verifies the explicitly named existing profile and parks focus on the first CW card.
 * Existing sources and account configuration are retained; incomplete setup fails safely.
 */
internal fun UiDevice.prepareForJourney(packageName: String) {
    prepareHome(packageName)
    focusKinnoHomeCards()
}

/**
 * Runs the measured part of [journey]. The device is expected to be on the home screen with
 * the focus inside the content grid.
 */
internal fun UiDevice.performJourney(journey: Journey): JourneyResult {
    return when (journey) {
        Journey.HOME_SCROLL -> homeScrollJourney()
        Journey.HOME_CARDS -> homeCardsJourney()
        Journey.FAST_SCROLL -> fastScrollJourney()
        Journey.NAVIGATION -> navigationJourney()
        Journey.PLAYER -> playerJourney()
        Journey.SETTINGS_LIBRARY -> settingsLibraryJourney()
    }
}

/** Measured directional input only; scene assertions are made outside the capture. */
private fun UiDevice.homeScrollJourney(): JourneyResult {
    repeat(2) { kinnoKeys(vertical = true, count = 3, delayMs = 250) }
    Thread.sleep(1_000)
    return JourneyResult(Journey.HOME_SCROLL, note = "kinno-narrow-v2:3D3U*2;UiAutomation-DPAD;250ms post-call")
}

private fun UiDevice.homeCardsJourney(): JourneyResult {
    repeat(3) { kinnoKeys(vertical = false, count = 4, delayMs = 250) }
    Thread.sleep(1_000)
    return JourneyResult(Journey.HOME_CARDS, note = "kinno-narrow-v2:4R4L*3;UiAutomation-DPAD;250ms post-call")
}

private fun UiDevice.kinnoKeys(vertical: Boolean, count: Int, delayMs: Long) {
    // UiDevice.pressDPad* calls waitForIdle internally in 2.3.0. These measured
    // taps use direct DPAD injection; no hierarchy query/idle wait is hidden here.
    repeat(count) { injectKinnoDirection(if (vertical) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT); Thread.sleep(delayMs) }
    repeat(count) { injectKinnoDirection(if (vertical) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_LEFT); Thread.sleep(delayMs) }
}

private fun injectKinnoDirection(keyCode: Int) {
    require(keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT))
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val downTime = SystemClock.uptimeMillis()
    val down = KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD)
    var downAccepted = false
    var upAccepted = false
    try {
        downAccepted = automation.injectInputEvent(down, true)
    } finally {
        // Always release the key, including a rejected/throwing Down injection.
        val up = KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD)
        upAccepted = automation.injectInputEvent(up, true)
    }
    check(downAccepted && upAccepted) { "Directional key injection failed; discard this journey" }
}

internal fun UiDevice.verifyJourneyEndpoint(journey: Journey) {
    when (journey) {
        Journey.HOME_SCROLL -> assertKinnoHomeRowEndpoint()
        Journey.HOME_CARDS, Journey.FAST_SCROLL -> assertKinnoCwCard()
        else -> assertKinnoForeground()
    }
}

/**
 * Fast scroll: the same horizontal travel without waiting for the UI to settle between the
 * D-pad events, which is the closest equivalent of a fast drag on a touch device.
 *
 * The journey is D-pad only: a TV user has no touch screen, and a touch fling would leave the
 * window in touch mode, which changes the focus behaviour of the D-pad navigation.
 */
private fun UiDevice.fastScrollJourney(): JourneyResult {
    repeat(3) { kinnoKeys(vertical = false, count = 4, delayMs = 40) }
    Thread.sleep(1_000)
    return JourneyResult(Journey.FAST_SCROLL, note = "kinno-narrow-v2:4R4L*3;UiAutomation-DPAD;40ms post-call")
}

/**
 * Navigation: home to a detail screen, into the episodes list and back to home.
 */
private fun UiDevice.navigationJourney(): JourneyResult {
    val opened = openDetail()
    if (!opened) {
        return JourneyResult(Journey.NAVIGATION, degraded = true, note = "no title could be opened")
    }

    // Walk the detail screen horizontally to reach the episodes section.
    dpad("right", steps = 4, delayMs = 200L)
    if (awaitExactText(Labels.EPISODES, timeoutMs = 4_000)) {
        focusAndSelect(Labels.EPISODES)
        Thread.sleep(1_500)
    }
    dpad("down", steps = 3, delayMs = 200L)
    dpad("up", steps = 2, delayMs = 200L)

    goBack(steps = 2)
    return JourneyResult(Journey.NAVIGATION, reachedDetail = true)
}

/**
 * Player: opens the detail screen and starts playback.
 *
 * The full stream sources are not available in every environment, so the trailer of the
 * detail screen is used as the playback surface. When neither is reachable the journey
 * degrades: no D-pad press is sent, because a press on whatever happens to be focused would
 * toggle the library or the playback state and the measured frames would not be player frames.
 */
private fun UiDevice.playerJourney(): JourneyResult {
    if (instrumentationArg("kinnoAllowPlayback") != "true") return JourneyResult(Journey.PLAYER,
        degraded = true, note = "Playback journey requires explicit kinnoAllowPlayback=true")
    if (!openDetail()) {
        return JourneyResult(Journey.PLAYER, degraded = true, note = "no title could be opened")
    }

    var inPlayer = false
    // Prefer the real playback button, fall back to the trailer player. Both buttons carry
    // their label as content-desc on the emulator (no text node), so both accessors are checked.
    if (awaitExactText(Labels.PLAY, timeoutMs = 2_000) || awaitExactDesc(Labels.PLAY, timeoutMs = 1_500)) {
        focusAndSelect(Labels.PLAY, maxSteps = 8, requireGone = false)
        inPlayer = awaitPlayerSurface()
    }
    if (!inPlayer && (awaitExactText(Labels.PLAY_TRAILER, timeoutMs = 2_000) || awaitExactDesc(Labels.PLAY_TRAILER, timeoutMs = 1_500))) {
        focusAndSelect(Labels.PLAY_TRAILER, maxSteps = 12, requireGone = false)
        inPlayer = awaitPlayerSurface()
    }

    if (inPlayer) {
        // Let the surface play for a few seconds.
        Thread.sleep(5_000)
        toggleOverlay()
        // Leave the player again.
        goBack(steps = 1)
        return JourneyResult(Journey.PLAYER, reachedDetail = true, reachedPlayer = true)
    }

    // Degraded path: no playable surface. No D-pad press is sent here on purpose.
    // DEBUG: dump what the journey actually saw, so the degradation is diagnosable.
    runCatching {
        val hasPlayDesc = findObject(By.desc("Play")) != null
        val hasPlayText = findObject(By.text("Play")) != null
        val hasUnavailable = findObject(By.textContains("navailable")) != null
        Log.w(LOG_TAG, "Player diag: playDesc=$hasPlayDesc playText=$hasPlayText unavailable=$hasUnavailable")
    }
    return JourneyResult(
        journey = Journey.PLAYER,
        reachedDetail = true,
        degraded = true,
        note = "no playable surface, player journey not measurable"
    )
}

/**
 * Waits for the player surface.
 *
 * The detail screen carries a transport-like button row of its own (Seek bar, Subtitles,
 * Audio tracks, Chapters, Sources, Watch party) as content descriptions, so the player is
 * recognised only by markers that cannot exist on the detail screen:
 * - the `Pause` content description, which exists only while media is actually playing;
 * - the trailer overlay's `Press back to exit trailer` text;
 * - the stream picker's `Sources` **title**, which is a text node - the detail screen's
 *   `Sources` is a content description on a button.
 */
private fun UiDevice.awaitPlayerSurface(timeoutMs: Long = 20_000): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (awaitExactDesc("Pause", timeoutMs = 500L)) return true
        if (awaitExactText("Press back to exit trailer", timeoutMs = 500L)) return true
        if (awaitExactText(Labels.SOURCES_TITLE, timeoutMs = 500L)) return true
    }
    return false
}

/** Shows the player overlay and hides it again. */
private fun UiDevice.toggleOverlay() {
    // Center shows the transport controls.
    runCatching { pressDPadCenter() }
    waitForIdle()
    Thread.sleep(1_500)
    // Center again hides them again.
    runCatching { pressDPadCenter() }
    waitForIdle()
    Thread.sleep(1_000)
}

/**
 * Settings and library walk over the drawer entries.
 */
private fun UiDevice.settingsLibraryJourney(): JourneyResult {
    // Kinno's horizontal primary header has no Library entry. The legacy drawer
    // walk would drive unrelated controls; report it unsupported before sending keys.
    if (isKinnoHomeVisible()) return JourneyResult(Journey.SETTINGS_LIBRARY, degraded = true,
        note = "Legacy Library/drawer journey is not supported by this Kinno header")
    val libraryOpened = openDrawerItem(Labels.LIBRARY)
    if (libraryOpened) {
        Thread.sleep(2_000)
        dpad("down", steps = 3, delayMs = 200L)
        goBack(steps = 1)
    }

    val settingsOpened = openDrawerItem(Labels.SETTINGS)
    if (settingsOpened) {
        Thread.sleep(2_000)
        dpad("down", steps = 3, delayMs = 200L)
        goBack(steps = 1)
    }

    return JourneyResult(
        journey = Journey.SETTINGS_LIBRARY,
        degraded = !(libraryOpened && settingsOpened),
        note = "library=$libraryOpened settings=$settingsOpened"
    )
}

/**
 * Opens a detail screen by activating the focused poster.
 * Returns false when the home screen has no title to open.
 */
internal fun UiDevice.openDetail(): Boolean {
    assertKinnoCwCard()
    // A CW activation can resume playback. Enter the network poster row instead.
    repeat(2) { pressDPadDown(); waitForIdle() }
    assertKinnoHome()
    val pkg = benchmarkTargetPackage()
    val focused = findObject(By.pkg(pkg).focused(true)) ?: return false
    val networkHeader = findObject(By.pkg(pkg).text(Labels.NETWORKS))?.visibleBounds ?: return false
    val genreHeader = findObject(By.pkg(pkg).text(Labels.GENRES))?.visibleBounds ?: return false
    val bounds = focused.visibleBounds
    if (!focused.isClickable || bounds.height() <= displayHeight / 10 ||
        bounds.top <= networkHeader.bottom || bounds.bottom >= genreHeader.top) return false
    assertKinnoForeground()
    pressDPadCenter()
    waitForIdle()
    return awaitAnyExactText(*Labels.DETAIL_MARKERS.toTypedArray(), timeoutMs = 12_000)
}

/**
 * Opens a drawer entry by label.
 *
 * The drawer sits on the left edge, so the focus is first pushed left and then walked down
 * until the requested entry owns the focus.
 */
private fun UiDevice.openDrawerItem(label: String): Boolean {
    for (step in 0 until 6) {
        pressDPadLeft()
        waitForIdle()
        Thread.sleep(150)
        if (isFocusOnSidebar()) break
    }
    repeat(10) {
        if (focusedTextEquals(label)) {
            pressDPadCenter()
            waitForIdle()
            Thread.sleep(2_000)
            return true
        }
        pressDPadDown()
        waitForIdle()
        Thread.sleep(200)
    }
    // Fall back to the generic search when the drawer could not be focused directly.
    val selected = focusAndSelect(label, maxSteps = 12)
    if (selected) Thread.sleep(2_000)
    return selected
}

/** True when the focus currently sits on one of the drawer entries. */
private fun UiDevice.isFocusOnSidebar(): Boolean =
    isFocusOn("Home") || isFocusOn("Search") || isFocusOn("Library") || isFocusOn("Settings")

/** True when the currently focused node carries [label] as its text. */
private fun UiDevice.focusedTextEquals(label: String): Boolean = isFocusOn(label)

/**
 * Logs the outcome of a journey, so a degraded journey is visible in the test log even when
 * the collection itself succeeds.
 */
internal fun logJourneyOutcome(result: JourneyResult) {
    if (result.degraded) {
        Log.w(LOG_TAG, "Journey ${result.journey.key} degraded: ${result.note}")
    } else {
        Log.i(LOG_TAG, "Journey ${result.journey.key} ok: ${result.note}")
    }
}
