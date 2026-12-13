package com.nuvio.tv.ui.screens.stream

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StreamCardInputTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun accessibilityAndPointerCanSelectOrInspectExactlyOnce() {
        val source = Stream(
            name = "Test video", title = null, description = null,
            url = "https://example.invalid/video", ytId = null, infoHash = null,
            fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "Test", addonLogo = null,
        )
        var selects = 0
        var inspections = 0
        compose.setContent {
            NuvioTheme {
                StreamCard(
                    stream = source,
                    showFileSizeBadges = false,
                    badgePlacement = StreamBadgePlacement.BOTTOM,
                    onClick = { selects++ },
                    onLongClick = { inspections++ },
                )
            }
        }

        val row = compose.onNode(hasClickAction())
        row.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.runOnIdle { assertEquals(0 to 1, selects to inspections) }
        row.performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(1 to 1, selects to inspections) }
        row.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1 to 2, selects to inspections) }
        row.performTouchInput { click() }
        compose.runOnIdle { assertEquals(2 to 2, selects to inspections) }
    }
}
