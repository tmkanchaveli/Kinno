@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun TmdbApiKeyDialog(
    hasUserKey: Boolean,
    storageError: Boolean,
    isSaving: Boolean,
    error: TmdbApiKeyError?,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Never expose the stored key or put a draft into saved instance state.
    var draft by remember { mutableStateOf("") }
    NuvioDialog(
        title = stringResource(R.string.tmdb_api_key_title),
        onDismiss = onDismiss,
        width = 620.dp,
        suppressFirstKeyUp = false,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            Text(
                text = stringResource(if (hasUserKey) R.string.tmdb_api_key_replace_help else R.string.tmdb_api_key_help),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary,
            )
            InputField(
                value = draft,
                onValueChange = { if (!isSaving) draft = it.take(256) },
                placeholder = stringResource(R.string.tmdb_api_key_placeholder),
                keyboardType = KeyboardType.Password,
                isPassword = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Text(
                    text = stringResource(if (error == TmdbApiKeyError.INVALID_KEY) R.string.tmdb_api_key_invalid else R.string.tmdb_api_key_save_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.Error,
                )
            }
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_cancel),
                    enabled = !isSaving,
                    onClick = onDismiss,
                )
                if (hasUserKey || storageError) {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.tmdb_api_key_clear),
                        destructive = true,
                        enabled = !isSaving,
                        onClick = onClear,
                    )
                }
                SettingsDialogActionButton(
                    text = stringResource(if (isSaving) R.string.tmdb_api_key_saving else R.string.tmdb_api_key_save),
                    primary = true,
                    enabled = !isSaving && draft.isNotBlank(),
                    onClick = { onSave(draft) },
                )
            }
        }
    }
}
