@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.asStable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises retained expanded text and initial-hidden focus readiness, with synthetic metadata only. */
@RunWith(AndroidJUnit4::class)
class HomeHeroObservationTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var inputMode: InputModeManager

    private fun preview(title: String) = HeroPreview(
        title=title, logo=null, description="A complete programme description.",
        contentTypeText="Movie", yearText="2026", runtimeText="1h 20m", imdbText="7.1",
        genres=listOf("Drama").asStable(), poster=null, backdrop=null, imageUrl=null,
    )

    private fun render(provider: State<() -> HeroPreview?>, prepared: State<Boolean>? = null,
        details: FocusRequester? = null, onDetails: () -> Unit = {}) {
        compose.setContent {
            inputMode=LocalInputModeManager.current
            NuvioTheme {
                HeroTitleBlock(previewProvider=provider.value, portraitMode=false,
                    showImdbRatings=true, plainTitle=true,
                    actions={
                        if (details != null && prepared?.value != false) {
                            ModernHeroActions(onResume=null, onDetails=onDetails, onEnterContent={},
                                detailsFocusRequester=details)
                        }
                    },
                    modifier=Modifier.width(420.dp).height(260.dp).graphicsLayer {
                        alpha=if (prepared?.value != false) 1f else 0f
                    })
            }
        }
    }

    @Test fun replacingProviderRetainsItsLatestPreviewWhenTemporarilyUnavailable() {
        val first=preview("First programme")
        val latest=preview("Latest programme")
        val provider=mutableStateOf<() -> HeroPreview?>({first})
        render(provider)
        compose.onNodeWithText(first.title).assertIsDisplayed()
        compose.runOnIdle {provider.value={latest}}
        compose.onNodeWithText(latest.title).assertIsDisplayed()
        compose.runOnIdle {provider.value={null}}
        compose.onNodeWithText(latest.title).assertIsDisplayed()
        compose.onNodeWithText(first.title).assertDoesNotExist()
    }

    @Test fun hiddenPreviewChangesDoNotReadOrReplaceExpandedMetadata() {
        val prepared=mutableStateOf(true)
        val first=preview("First programme")
        val latest=preview("Latest programme")
        val incoming=mutableStateOf(first)
        var reads=0
        val provider=mutableStateOf<() -> HeroPreview?>({
            if (prepared.value) {reads++; incoming.value} else null
        })
        render(provider,prepared)
        compose.onNodeWithText(first.title).assertIsDisplayed()
        compose.runOnIdle {prepared.value=false}
        compose.waitForIdle()
        var hiddenReads=0
        compose.runOnIdle {hiddenReads=reads; incoming.value=latest}
        compose.waitForIdle()
        compose.runOnIdle {assertEquals("Hidden metadata must not read the new preview",hiddenReads,reads)}
        compose.onNodeWithText(first.title).assertExists()
        compose.onNodeWithText(latest.title).assertDoesNotExist()
        compose.runOnIdle {prepared.value=true}
        compose.onNodeWithText(latest.title).assertIsDisplayed()
        compose.onNodeWithText(first.title).assertDoesNotExist()
    }

    @Test fun initiallyHiddenIntroRevealsLatestPreviewAndDetailsFocusImmediately() {
        val prepared=mutableStateOf(false)
        val incoming=mutableStateOf(preview("First programme"))
        val provider=mutableStateOf<() -> HeroPreview?>({if(prepared.value) incoming.value else null})
        val details=FocusRequester()
        var opens=0
        render(provider,prepared,details) {opens++}
        compose.onNodeWithTag("hero_primary_action").assertDoesNotExist()
        compose.runOnIdle {incoming.value=preview("Latest programme"); prepared.value=true}
        compose.onNodeWithText("Latest programme").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(inputMode.requestInputMode(InputMode.Keyboard))
            assertTrue(details.requestFocus())
        }
        compose.onNodeWithTag("hero_primary_action").assertIsFocused()
            .performKeyInput {pressKey(Key.DirectionCenter)}
        compose.runOnIdle {assertEquals(1,opens)}
    }
}
