package com.nuvio.tv.ui.screens.search

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiscoverChoicesTest {
    @get:Rule val compose = createComposeRule()

    private fun SemanticsNodeInteraction.selectWithRemote() {
        performSemanticsAction(SemanticsActions.RequestFocus) { check(it()) }
        assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    @Test fun emptyFieldCanReachDiscoverAndNonEmptyFieldKeepsItsCaretInBothDirections() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val query = mutableStateOf("")
        val layout = mutableStateOf(LayoutDirection.Ltr)
        val voice = mutableStateOf(true)
        val input = FocusRequester()
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layout.value) {
                NuvioTheme {
                    SearchInputField(
                        query = query.value, canMoveToResults = false, voiceFocusRequester = remember { FocusRequester() },
                        searchFocusRequester = input, onQueryChanged = { query.value = it }, onSubmit = {},
                        showVoiceSearch = voice.value, isVoiceListening = false, voiceRmsLevel = 0f, onVoiceSearch = {},
                        onMoveToResults = {}, onOpenDiscover = {}, discoverFocusRequester = remember { FocusRequester() },
                        showDiscoverButton = true, keyboardController = null, clearHistoryFocusRequester = null
                    )
                }
            }
        }
        val discover = compose.onNodeWithText(context.getString(R.string.discover_title))
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val towardActions = if (direction == LayoutDirection.Ltr) Key.DirectionLeft else Key.DirectionRight
            val towardInput = if (direction == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
            compose.runOnIdle {
                layout.value = direction
                query.value = ""
                voice.value = true
            }
            compose.runOnIdle { input.requestFocus() }
            compose.onRoot().performKeyInput { pressKey(towardActions) }
            compose.onNodeWithContentDescription(context.getString(R.string.cd_voice_search)).assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(towardActions) }
            discover.assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(towardInput) }
            compose.onNodeWithContentDescription(context.getString(R.string.cd_voice_search)).assertIsFocused()
            compose.onRoot().performKeyInput { pressKey(towardInput) }
            compose.onNode(hasSetTextAction()).assertIsFocused()
            compose.runOnIdle { query.value = "Film" }
            compose.onRoot().performKeyInput { pressKey(towardActions) }
            compose.onNode(hasSetTextAction()).assertIsFocused()
            compose.runOnIdle {
                query.value = ""
                voice.value = false
            }
            compose.onRoot().performKeyInput { pressKey(towardActions) }
            discover.assertIsFocused()
        }
    }

    @Test fun hidesSingleChoicesAndKeepsDuplicateProviderListsSelectable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = DiscoverCatalog(
            key = "alpha:popular", addonId = "alpha", addonName = "Alpha", addonBaseUrl = "https://alpha.invalid",
            catalogId = "popular", catalogName = "Popular", type = "movie", genres = emptyList(),
            supportsSkip = false, skipStep = 0
        )
        val second = first.copy(key = "beta:popular", addonId = "beta", addonName = "Beta")
        val choices = mutableStateOf(listOf(first))
        val selectedKey = mutableStateOf(first.key)
        compose.setContent {
            NuvioTheme {
                DiscoverSection(
                    uiState = SearchUiState(discoverCatalogs = choices.value, selectedDiscoverCatalogKey = selectedKey.value),
                    posterCardStyle = PosterCardDefaults.Style, focusResults = false,
                    firstItemFocusRequester = remember { FocusRequester() }, focusedItemIndex = 0,
                    shouldRestoreFocusedItem = false, onRestoreFocusedItemHandled = {}, onNavigateToDetail = { _, _, _ -> },
                    onDiscoverItemFocused = {}, onSelectType = {}, onSelectCatalog = { selectedKey.value = it },
                    onSelectGenre = {}, onLoadMore = {}, onRetry = {}, onOpenAddons = {}
                )
            }
        }
        val type = context.getString(R.string.discover_filter_type)
        val genre = context.getString(R.string.discover_filter_genre)
        val list = context.getString(R.string.library_filter_list)
        compose.onNodeWithText(type).assertDoesNotExist()
        compose.onNodeWithText(genre).assertDoesNotExist()
        compose.onNodeWithText(list).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.catalog_from_addon, "Alpha"), substring = true).assertIsDisplayed()

        compose.runOnIdle {
            choices.value = listOf(first.copy(genres = listOf("Drama")), second, first.copy(key = "series", type = "series"))
        }
        compose.onNodeWithText(type).assertIsDisplayed()
        compose.onNodeWithText(genre).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.collections_editor_all_genres)).assertIsDisplayed()
        compose.onNodeWithText(list).selectWithRemote()
        val beta = context.getString(R.string.catalog_from_addon, "Beta")
        compose.onNodeWithText("Popular · " + beta).selectWithRemote()
        compose.runOnIdle { assertEquals(second.key, selectedKey.value) }
        compose.onNodeWithText(genre).assertDoesNotExist()
        compose.onNodeWithText(beta, substring = true).assertIsDisplayed()
    }

    @Test fun emptyDiscoverOpensSetupAndRestoresFocusAfterReturning() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val setup = mutableStateOf(false)
        val restore = mutableStateOf(false)
        val catalogs = mutableStateOf(emptyList<DiscoverCatalog>())
        compose.setContent {
            NuvioTheme {
                if (!setup.value) DiscoverSection(
                    uiState = SearchUiState(discoverInitialized = true, discoverCatalogs = catalogs.value,
                        selectedDiscoverCatalogKey = catalogs.value.firstOrNull()?.key),
                    posterCardStyle = PosterCardDefaults.Style, focusResults = false,
                    firstItemFocusRequester = remember { FocusRequester() }, focusedItemIndex = 0,
                    shouldRestoreFocusedItem = false, onRestoreFocusedItemHandled = {}, onNavigateToDetail = { _, _, _ -> },
                    onDiscoverItemFocused = {}, onSelectType = {}, onSelectCatalog = {}, onSelectGenre = {},
                    onLoadMore = {}, onRetry = {}, onOpenAddons = { setup.value = true },
                    restoreSetupFocus = restore.value, onSetupFocusRestored = { restore.value = false }
                )
            }
        }
        val manage = context.getString(R.string.web_manage_addons_title)
        compose.onNodeWithText(manage).selectWithRemote()
        compose.runOnIdle {
            check(setup.value)
            restore.value = true
            setup.value = false
        }
        compose.waitUntil(timeoutMillis = 5_000) { !restore.value }
        compose.onNodeWithText(manage).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            catalogs.value = listOf(DiscoverCatalog("first", "provider", "Provider", "", "popular", "Popular",
                "movie", listOf("Drama"), false, 0))
            restore.value = true
            setup.value = false
        }
        compose.waitUntil(timeoutMillis = 5_000) { !restore.value }
        compose.onNodeWithText(context.getString(R.string.discover_filter_genre)).assertIsFocused()
        compose.onNodeWithText(manage).assertDoesNotExist()
    }
}
