@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.ui.screens.detail.requestFocusIfAttached
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.getFontFamily
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun ThemeSettingsScreen(
    viewModel: ThemeSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit
) {
    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.appearance_title),
        subtitle = stringResource(R.string.appearance_preferences_summary)
    ) {
        ThemeSettingsContent(viewModel = viewModel)
    }
}

@Composable
fun ThemeSettingsContent(
    viewModel: ThemeSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
    ambientViewModel: AmbientModeSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showFontDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var pendingLanguageRestart by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val strLanguageSystem = stringResource(R.string.appearance_language_system)
    val supportedLocales = remember(strLanguageSystem) {
        val tags = listOf(
            "en", "ru", "ar", "bg", "bs", "da", "de", "el", "es", "es-419", "hu", "fr", "in", "it",
            "no", "pl", "pt-PT", "pt-BR", "tr", "uk", "cs", "sk", "sl", "sq", "sr-Latn", "sv", "ta", "ro", "ja",
            "nl", "vi", "hi", "lt", "he", "zh-CN", "zh-TW", "bn", "hr"
        )
        listOf(null to strLanguageSystem) + tags.map { tag ->
            val locale = Locale.forLanguageTag(tag)
            tag to locale.getDisplayName(locale).replaceFirstChar { it.uppercase() }
        }.sortedBy { it.second }
    }
    var selectedTag by remember {
        mutableStateOf(
            context.getSharedPreferences("app_locale", android.content.Context.MODE_PRIVATE)
                .getString("locale_tag", null)?.takeIf { it.isNotEmpty() }
        )
    }
    val currentLocaleName = supportedLocales.firstOrNull { it.first == selectedTag }?.second ?: stringResource(R.string.appearance_language_system)
    val strRestartHint = stringResource(R.string.appearance_language_restart_hint)

    LaunchedEffect(pendingLanguageRestart, showLanguageDialog) {
        if (pendingLanguageRestart && !showLanguageDialog) {
            // Let the dialog window detach before recreating the Activity to avoid focus/window ANRs.
            delay(150)
            context.findActivity()?.recreate()
                ?: Toast.makeText(context, strRestartHint, Toast.LENGTH_LONG).show()
            pendingLanguageRestart = false
        }
    }

    val ambient by ambientViewModel.uiState.collectAsStateWithLifecycle()
    val localToggleFocus = remember { FocusRequester() }
    val toggleFocus = initialFocusRequester ?: localToggleFocus
    val ready = ambient.settings != null
    LaunchedEffect(initialFocusRequester, ready) {
        if (ready) initialFocusRequester?.requestFocusAfterFrames()
    }

    val scrollState = rememberScrollState()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val showPreview = maxWidth >= 560.dp && LocalDensity.current.fontScale <= 1.25f
        val previewWidth = (maxWidth * 0.34f).coerceIn(176.dp, 280.dp)
        SettingsScrollColumn(
            state = scrollState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) { firstRow ->
            SettingsDetailHeader(
                title = stringResource(R.string.appearance_title),
                subtitle = stringResource(R.string.appearance_preferences_summary)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    AmbientModeSettingsCard(
                        uiState = ambient,
                        viewModel = ambientViewModel,
                        firstControl = firstRow.focusRequester(toggleFocus)
                    )

                    SettingsGroupCard(title = stringResource(R.string.appearance_font_and_language)) {
                        SettingsActionRow(
                            title = stringResource(R.string.appearance_font),
                            subtitle = stringResource(R.string.appearance_font_subtitle),
                            value = uiState.selectedFont.displayName,
                            onClick = { showFontDialog = true }
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.appearance_language),
                            subtitle = stringResource(R.string.appearance_language_subtitle),
                            value = currentLocaleName,
                            onClick = { showLanguageDialog = true }
                        )
                    }
                    uiState.colorRestoreProfileId?.let { profileId ->
                        SettingsActionRow(
                            title = stringResource(R.string.appearance_restore_kinno_colors),
                            subtitle = stringResource(R.string.appearance_restore_kinno_colors_summary),
                            onClick = {
                                toggleFocus.requestFocusIfAttached()
                                viewModel.onEvent(ThemeSettingsEvent.RestoreKinnoColors(profileId))
                            }
                        )
                    }
                }
                if (showPreview) {
                    ambient.settings?.let { settings ->
                        AmbientModePreview(settings = settings, modifier = Modifier.width(previewWidth))
                    }
                }
            }
        }
        SettingsVerticalScrollIndicators(state = scrollState)
    }

    if (showFontDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.appearance_font_dialog_title),
            options = AppFont.entries.map { font ->
                SettingsPickerOption(font, font.displayName, titleFontFamily = getFontFamily(font))
            },
            selectedValue = uiState.selectedFont,
            onOptionSelected = { font ->
                viewModel.onEvent(ThemeSettingsEvent.SelectFont(font))
                showFontDialog = false
            },
            onDismiss = { showFontDialog = false },
            width = 400.dp,
            maxHeight = 280.dp
        )
    }

    if (showLanguageDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.appearance_language_dialog_title),
            options = supportedLocales.map { (tag, name) ->
                SettingsPickerOption(tag, name)
            },
            selectedValue = selectedTag,
            onOptionSelected = { tag ->
                val previousTag = selectedTag
                val newTag = tag ?: ""
                context.getSharedPreferences("app_locale", android.content.Context.MODE_PRIVATE)
                    .edit().putString("locale_tag", newTag).apply()
                LocaleCache.localeTag = newTag
                selectedTag = tag
                showLanguageDialog = false
                if (previousTag != tag) {
                    pendingLanguageRestart = true
                }
            },
            onDismiss = { showLanguageDialog = false },
            width = 400.dp,
            maxHeight = 280.dp
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
