package com.nuvio.tv.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.nuvio.tv.R
import com.nuvio.tv.data.local.ExperienceModeDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.HomeLayout
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class ExperienceModeSelectionViewModel @Inject constructor(
    private val experienceModeDataStore: ExperienceModeDataStore,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore
) : ViewModel() {
    suspend fun choose(mode: ExperienceMode) {
        // Selecting Essential can dispose this screen immediately. Save its layout first.
        if (mode == ExperienceMode.ESSENTIAL) {
            layoutPreferenceDataStore.setLayout(HomeLayout.MODERN)
        }
        experienceModeDataStore.setMode(mode, firstRun = true)
    }
}

@Composable
fun ExperienceModeSelectionScreen(
    onContinue: (ExperienceMode) -> Unit,
    viewModel: ExperienceModeSelectionViewModel = hiltViewModel()
) {
    val coroutineScope = rememberCoroutineScope()
    val essentialFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        essentialFocusRequester.requestFocus()
    }

    var choosing by remember { mutableStateOf(false) }
    fun choose(mode: ExperienceMode) {
        if (choosing) return
        choosing = true
        coroutineScope.launch {
            viewModel.choose(mode)
            onContinue(mode)
        }
    }

    SetupPage(
        title = stringResource(R.string.experience_mode_choose_title),
        description = stringResource(R.string.experience_mode_choose_subtitle)
    ) {
        SetupChoice(
            title = stringResource(R.string.experience_mode_essential),
            subtitle = stringResource(R.string.experience_mode_essential_card_subtitle),
            icon = Icons.Default.VideoSettings,
            onClick = { choose(ExperienceMode.ESSENTIAL) },
            modifier = Modifier.focusRequester(essentialFocusRequester)
        )
        SetupChoice(
            title = stringResource(R.string.experience_mode_advanced),
            subtitle = stringResource(R.string.experience_mode_advanced_card_subtitle),
            icon = Icons.Default.Tune,
            onClick = { choose(ExperienceMode.ADVANCED) }
        )
    }
}
