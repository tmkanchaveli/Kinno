package com.nuvio.tv.ui.screens.addon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.server.AddonWebConfigMode
import com.nuvio.tv.ui.screens.SetupChoice
import com.nuvio.tv.ui.screens.SetupPage
import com.nuvio.tv.ui.theme.KinnoTvButton
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation

@Composable
fun EssentialAddonSetupScreen(
    onSkip: () -> Unit,
    viewModel: AddonManagerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    DisposableEffect(viewModel) { onDispose { viewModel.stopQrMode() } }

    // Only the visible page participates in D-pad navigation while pairing.
    Box(Modifier.fillMaxSize()) {
        if (state.isQrModeActive) {
            QrCodeOverlay(
                qrBitmap = state.qrCodeBitmap,
                serverUrl = state.serverUrl,
                instruction = stringResource(R.string.addon_qr_addons_only_scan_instruction),
                onClose = viewModel::stopQrMode,
                hasPendingChange = state.pendingChange != null
            )
        } else {
            EssentialSourceChoices(
                state = state,
                onPhone = { viewModel.startQrMode(AddonWebConfigMode.ADDONS_ONLY) },
                onEdit = viewModel::onInstallUrlChange,
                onInstall = viewModel::installAddon,
                onSkip = onSkip
            )
        }
        state.pendingChange?.let { pending ->
            ConfirmAddonChangesDialog(
                pendingChange = pending,
                onConfirm = viewModel::confirmPendingChange,
                onReject = viewModel::rejectPendingChange
            )
        }
    }
}

@Composable
internal fun EssentialSourceChoices(
    state: AddonManagerUiState,
    onPhone: () -> Unit,
    onEdit: (String) -> Unit,
    onInstall: () -> Unit,
    onSkip: () -> Unit
) {
    val phone = remember { FocusRequester() }
    val remote = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var enteringUrl by rememberSaveable { mutableStateOf(false) }
    var returnToRemote by rememberSaveable { mutableStateOf(false) }

    fun changeMethod() {
        keyboard?.hide()
        onEdit(state.installUrl)
        enteringUrl = false
        returnToRemote = true
    }
    fun submit() {
        if (state.isInstalling || state.installUrl.isBlank()) return
        keyboard?.hide()
        onInstall()
    }

    BackHandler(enabled = enteringUrl) { if (!state.isInstalling) changeMethod() }
    LaunchedEffect(enteringUrl) {
        when {
            enteringUrl -> field
            returnToRemote -> remote
            else -> phone
        }.requestFocus()
    }

    if (!enteringUrl) {
        SetupPage(
            title = stringResource(R.string.essential_addon_setup_title),
            description = stringResource(R.string.essential_addon_setup_subtitle)
        ) {
            SetupChoice(
                title = stringResource(R.string.kinno_setup_phone),
                subtitle = stringResource(R.string.kinno_setup_phone_hint),
                icon = Icons.Default.QrCode2, onClick = onPhone, modifier = Modifier.focusRequester(phone)
            )
            SetupChoice(
                title = stringResource(R.string.kinno_setup_remote),
                subtitle = stringResource(R.string.kinno_setup_remote_hint),
                icon = Icons.Default.Link, modifier = Modifier.focusRequester(remote),
                onClick = {
                    onEdit(state.installUrl)
                    enteringUrl = true
                }
            )
            SourceSetupError(state.error)
            KinnoTvButton(
                onClick = onSkip,
                modifier = Modifier.heightIn(min = 48.dp).tvPointerActivation(onClick = onSkip)
            ) { Text(stringResource(R.string.essential_addon_continue_for_now)) }
        }
    } else {
        val install = remember { FocusRequester() }
        val back = remember { FocusRequester() }
        val canInstall = !state.isInstalling && state.installUrl.isNotBlank()
        val fieldLabel = stringResource(R.string.kinno_setup_remote)
        // The TV keyboard floats over the lower half of the screen, even at 200% type.
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 58.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(fieldLabel, style = MaterialTheme.typography.titleLarge,
                color = NuvioTheme.colors.TextPrimary)
            val shape = RoundedCornerShape(12.dp)
            var focused by remember { mutableStateOf(false) }
            BasicTextField(
                value = state.installUrl,
                onValueChange = onEdit,
                readOnly = state.isInstalling,
                modifier = Modifier.fillMaxWidth().focusRequester(field).onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = fieldLabel }
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.DirectionDown || state.isInstalling) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown) {
                            keyboard?.hide()
                            if (canInstall) install.requestFocus() else back.requestFocus()
                        }
                        true
                    }
                    .background(NuvioTheme.colors.BackgroundCard, shape)
                    .border(2.dp, if (focused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border, shape),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = NuvioTheme.colors.TextPrimary, textDirection = TextDirection.Ltr
                ),
                cursorBrush = SolidColor(NuvioTheme.colors.TextPrimary),
                decorationBox = { inner ->
                    Box(Modifier.heightIn(min = 56.dp).padding(16.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.installUrl.isEmpty()) {
                            Text(stringResource(R.string.addon_install_placeholder),
                                style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
                        }
                        inner()
                    }
                }
            )
            SourceSetupError(state.error)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KinnoTvButton(
                    onClick = ::submit, enabled = canInstall, primary = true,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(install)
                        .tvPointerActivation(canInstall, onClick = ::submit)
                ) {
                    Text(stringResource(if (state.isInstalling) R.string.addon_installing else R.string.addon_install_btn))
                }
                KinnoTvButton(
                    onClick = ::changeMethod, enabled = !state.isInstalling,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(back)
                        .tvPointerActivation(!state.isInstalling, onClick = ::changeMethod)
                ) { Text(stringResource(R.string.action_back)) }
            }
        }
    }
}

@Composable
private fun SourceSetupError(message: String?) {
    if (message != null) {
        Text(message, color = NuvioTheme.colors.Error, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
