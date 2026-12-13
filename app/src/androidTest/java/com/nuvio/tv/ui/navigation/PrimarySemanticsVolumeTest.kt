package com.nuvio.tv.ui.navigation

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * Real-app structural diagnostic, not a performance benchmark. Compose testing can force test
 * accessibility and expose cleared descendants in the unmerged tree. These counts are not the
 * accessibility delegate's pruned-node count or a measurement of normal rendering latency.
 *
 * Requires -e profileName <exact existing unlocked profile>. Only that profile card may be
 * activated. No content/header activation, account setup, data clearing or settings changes.
 * Output and the dedicated cache JSON contain counts only, never labels, URLs or profile IDs.
 */
@RunWith(AndroidJUnit4::class)
class PrimarySemanticsVolumeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private lateinit var requestedProfile: String

    // Validate arguments and the target before ActivityScenario launches the real application.
    private val argumentGuard = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val supplied = InstrumentationRegistry.getArguments().getString("profileName")
                check(!supplied.isNullOrBlank() && supplied == supplied.trim()) {
                    "Supply profileName with an exact existing unlocked profile; no app launched."
                }
                val target = InstrumentationRegistry.getInstrumentation().targetContext.packageName
                check(target == BuildConfig.APPLICATION_ID && target == "app.nuviofork.tv.debug") {
                    "This diagnostic requires the Kinno full debug target; no app launched."
                }
                requestedProfile = supplied
                base.evaluate()
            }
        }
    }

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(argumentGuard).around(compose)

    @Test
    fun countSettledHomeSemanticsWithoutActivatingContent() {
        await("Requested existing profile was not available; no fallback selection.") {
            val manager = compose.activity.profileManager
            manager.activeProfileReady.value &&
                manager.profiles.value.count { it.name == requestedProfile } == 1
        }
        val profile = compose.activity.profileManager.profiles.value.single {
            it.name == requestedProfile
        }
        val profileTag = "profile_card_${profile.id}"

        await("Expected profile picker or selected Home was not available; no navigation sent.") {
            val nodes = fetchNodes(unmerged = true)
            hasTag(nodes, "profile_picker_tiles") || hasTag(nodes, "top_nav_home")
        }
        if (hasTag(fetchNodes(unmerged = true), "profile_picker_tiles")) {
            activateExactProfileCard(profileTag)
        } else {
            requireActiveProfile()
        }

        await("Guarded Home did not settle; no content or fallback control was activated.") {
            homeReady(fetchNodes(unmerged = true))
        }
        // Allow real coroutine/network delivery after the finite cover, not only test-clock time.
        SystemClock.sleep(1_000L)

        val samples = JSONArray()
        repeat(3) {
            val unmerged = fetchNodes(unmerged = true)
            val merged = fetchNodes(unmerged = false)
            val sample = compose.runOnIdle {
                requireActiveProfile()
                check(homeReady(unmerged)) { "Home/profile changed during capture; counts discarded." }
                val decor = compose.activity.window.decorView
                val viewport = Rect(0f, 0f, decor.width.toFloat(), decor.height.toFloat())
                check(nonEmpty(viewport)) { "No valid application viewport; counts discarded." }
                JSONObject()
                    .put("viewportWidthPx", decor.width)
                    .put("viewportHeightPx", decor.height)
                    .put("unmerged", countTree(unmerged, viewport))
                    .put("merged", countTree(merged, viewport))
            }
            samples.put(sample)
            if (it < 2) SystemClock.sleep(500L)
        }
        val result = JSONObject().put("sampleCount", samples.length()).put("samples", samples)
        val json = result.toString()
        // New dedicated diagnostic file; never overwrite production or previous capture data.
        val output = File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "primary-semantics-volume-${SystemClock.elapsedRealtimeNanos()}.json"
        )
        check(output.createNewFile()) { "Diagnostic output already exists; capture not overwritten." }
        output.writeText(json, Charsets.UTF_8)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("stream", "PRIMARY_SEMANTICS_VOLUME $json\n")
        })
    }

    private fun activateExactProfileCard(tag: String) {
        // The exact ID comes from the already-loaded matching profile, not a positional guess.
        val matcher = SemanticsMatcher("exact requested existing profile card") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag) == tag &&
                node.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(requestedProfile)
        }
        val matches = compose.onAllNodes(matcher).fetchSemanticsNodes()
        check(matches.size == 1) { "Exact profile card is unavailable or ambiguous; no activation." }
        val node = matches.single()
        val protectedLabel = compose.activity.getString(R.string.kinno_profile_protected)
        val state = node.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
        check(node.config.contains(SemanticsActions.OnClick) &&
            !node.config.contains(SemanticsProperties.Disabled) &&
            !state.contains(protectedLabel) && nonEmpty(node.boundsInWindow)) {
            "Requested profile is not an enabled visible unlocked card; no activation."
        }
        // Never send a global Center key: only the verified profile's own semantics action runs.
        try {
            compose.onNode(matcher).performSemanticsAction(SemanticsActions.OnClick) { action ->
                check(action()) { "Profile card rejected activation." }
            }
        } catch (_: Exception) {
            // A Compose assertion can contain a semantic label dump; keep failure output private.
            throw AssertionError("Exact profile activation failed; no fallback action attempted.")
        } catch (_: AssertionError) {
            throw AssertionError("Exact profile activation failed; no fallback action attempted.")
        }
    }

    private fun requireActiveProfile() {
        check(compose.activity.profileManager.activeProfile?.name == requestedProfile) {
            "Unexpected active profile; no navigation or capture allowed."
        }
    }

    private fun homeReady(nodes: List<SemanticsNode>): Boolean {
        if (compose.activity.profileManager.activeProfile?.name != requestedProfile) return false
        if (hasTag(nodes, "profile_picker_tiles") || hasTag(nodes, "primary_startup_cover")) return false
        val home = nodes.singleOrNull { tagOf(it) == "top_nav_home" } ?: return false
        if (home.config.getOrNull(SemanticsProperties.Selected) != true ||
            home.config.contains(SemanticsProperties.Disabled) || !nonEmpty(home.boundsInWindow)) return false
        if (!listOf("top_nav_primary", "top_nav_live_tv", "top_nav_sports", "top_nav_profile").all { tag ->
                nodes.any { tagOf(it) == tag && nonEmpty(it.boundsInWindow) }
            }) return false
        val heading = compose.activity.getString(R.string.continue_watching)
        return nodes.any { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == heading } == true &&
                nonEmpty(node.boundsInWindow)
        }
    }

    private fun fetchNodes(unmerged: Boolean): List<SemanticsNode> =
        compose.onAllNodes(SemanticsMatcher("all diagnostic nodes") { true }, useUnmergedTree = unmerged)
            .fetchSemanticsNodes()

    private fun countTree(nodes: List<SemanticsNode>, viewport: Rect): JSONObject {
        var clippedNonEmpty = 0
        var unclippedNonEmpty = 0
        var whollyOffViewport = 0
        var partlyOffViewport = 0
        var invalidBounds = 0
        nodes.forEach { node ->
            val clipped = node.boundsInWindow
            // Public SemanticsNode documentation defines unclipped bounds from position + size.
            val position = node.positionInWindow
            val size = node.size
            val unclipped = Rect(position.x, position.y, position.x + size.width, position.y + size.height)
            if (!finite(clipped) || !finite(unclipped)) invalidBounds++
            if (nonEmpty(clipped)) clippedNonEmpty++
            if (nonEmpty(unclipped)) {
                unclippedNonEmpty++
                if (unclipped.right <= viewport.left || unclipped.bottom <= viewport.top ||
                    unclipped.left >= viewport.right || unclipped.top >= viewport.bottom) {
                    whollyOffViewport++
                } else if (unclipped.left < viewport.left || unclipped.top < viewport.top ||
                    unclipped.right > viewport.right || unclipped.bottom > viewport.bottom) {
                    partlyOffViewport++
                }
            }
        }
        val tags = JSONObject()
        SAFE_TAGS.forEach { tag -> tags.put(tag, nodes.count { tagOf(it) == tag }) }
        return JSONObject().put("nodeCount", nodes.size)
            .put("clippedNonEmpty", clippedNonEmpty)
            .put("unclippedNonEmpty", unclippedNonEmpty)
            .put("whollyOffViewportUnclipped", whollyOffViewport)
            .put("partlyOffViewportUnclipped", partlyOffViewport)
            .put("invalidBounds", invalidBounds)
            .put("staticTagCounts", tags)
    }

    private fun await(failure: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis = 45_000L, condition = condition)
        } catch (_: Exception) {
            throw AssertionError(failure)
        } catch (_: AssertionError) {
            throw AssertionError(failure)
        }
    }

    private fun tagOf(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.TestTag)
    private fun hasTag(nodes: List<SemanticsNode>, tag: String): Boolean = nodes.any { tagOf(it) == tag }
    private fun finite(rect: Rect): Boolean =
        rect.left.isFinite() && rect.top.isFinite() && rect.right.isFinite() && rect.bottom.isFinite()
    private fun nonEmpty(rect: Rect): Boolean = finite(rect) && rect.width > 0f && rect.height > 0f

    private companion object {
        val SAFE_TAGS = listOf(
            "top_nav_dock", "top_nav_brand", "top_nav_primary", "top_nav_utilities",
            "top_nav_home", "top_nav_live_tv", "top_nav_sports", "top_nav_profile",
            "top_nav_search", "top_nav_settings", "primary_startup_cover", "profile_picker_tiles"
        )
    }
}
