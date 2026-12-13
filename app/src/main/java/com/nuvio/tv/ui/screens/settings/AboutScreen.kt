@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.components.MemberBrandWordmark
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.KinnoTvButton
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation

internal const val KinnoRepositoryUrl = "https://github.com/tmkanchaveli/Kinno"
private const val ReleaseUrl = "$KinnoRepositoryUrl/releases/latest"
private const val PrivacyUrl = "$KinnoRepositoryUrl/blob/main/PRIVACY.md"

@Composable
fun AboutScreen(
    onNavigateToSupportersContributors: () -> Unit = {},
    onNavigateToLicensesAttributions: () -> Unit = {},
    onBackPress: () -> Unit = {}
) {
    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.about_title),
        subtitle = stringResource(R.string.about_subtitle)
    ) {
        AboutSettingsContent(
            onNavigateToSupportersContributors = onNavigateToSupportersContributors,
            onNavigateToLicensesAttributions = onNavigateToLicensesAttributions
        )
    }
}

@Composable
fun AboutSettingsContent(
    onNavigateToSupportersContributors: () -> Unit = {},
    onNavigateToLicensesAttributions: () -> Unit = {},
    initialFocusRequester: FocusRequester? = null
) {
    val aboutScrollState = rememberScrollState()

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.about_title),
            subtitle = stringResource(R.string.about_subtitle)
        )

        SettingsGroupCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            title = null
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                SettingsScrollColumn(
                    state = aboutScrollState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) { firstRowModifier ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MemberBrandWordmark(
                            height = 38.dp,
                            contentDescription = stringResource(R.string.cd_nuvio_logo)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                                style = MaterialTheme.typography.titleMedium,
                                color = NuvioTheme.colors.TextPrimary
                            )
                            Text(
                                text = stringResource(R.string.kinno_about_origin),
                                style = MaterialTheme.typography.bodySmall,
                                color = NuvioTheme.colors.TextSecondary
                            )
                        }
                    }

                    if (AppFeaturePolicy.inAppUpdatesEnabled) {
                        UpdateChannelSettings(initialFocusRequester, modifier = firstRowModifier)
                    }

                    AboutLinkRow(
                        title = stringResource(R.string.about_check_updates_subtitle),
                        url = ReleaseUrl,
                        modifier = if (!AppFeaturePolicy.inAppUpdatesEnabled) {
                            firstRowModifier.then(
                                if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester)
                                else Modifier
                            )
                        } else {
                            Modifier
                        }
                    )
                    AboutLinkRow(
                        title = stringResource(R.string.about_privacy_policy),
                        url = PrivacyUrl
                    )

                    if (AppFeaturePolicy.supportNuvioEnabled) {
                        SettingsActionRow(
                            title = stringResource(R.string.support_nuvio_name),
                            subtitle = stringResource(R.string.about_supporters_contributors_subtitle),
                            trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            onClick = onNavigateToSupportersContributors
                        )
                    }

                    SettingsActionRow(
                        title = stringResource(R.string.about_licenses_attributions),
                        subtitle = stringResource(R.string.about_licenses_attributions_subtitle),
                        trailingIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        onClick = onNavigateToLicensesAttributions
                    )
                }
                SettingsVerticalScrollIndicators(state = aboutScrollState)
            }
        }
    }
}

@Composable
private fun AboutLinkRow(title: String, url: String, modifier: Modifier = Modifier) {
    var showLink by remember(url) { mutableStateOf(false) }
    SettingsActionRow(
        title = title,
        subtitle = stringResource(R.string.essential_addon_show_qr),
        trailingIcon = Icons.Default.QrCode2,
        modifier = modifier,
        onClick = { showLink = true }
    )
    if (showLink) {
        AboutLinkDialog(title, url) { showLink = false }
    }
}

/** The address stays readable even on a TV that has no browser or cannot render the QR. */
@Composable
internal fun AboutLinkDialog(title: String, url: String, onDismiss: () -> Unit) {
    val qr = remember(url) { runCatching { QrCodeGenerator.generate(url).asImageBitmap() }.getOrNull() }
    val closeFocus = remember { FocusRequester() }
    NuvioDialog(title = title, onDismiss = onDismiss, width = 680.dp, usePlatformDefaultWidth = false) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (qr != null) {
                Image(
                    bitmap = qr,
                    contentDescription = stringResource(R.string.cd_qr_code),
                    modifier = Modifier.size(200.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (qr != null) {
                    Text(
                        text = stringResource(R.string.kinno_about_scan),
                        style = MaterialTheme.typography.bodyLarge,
                        color = NuvioTheme.colors.TextPrimary
                    )
                }
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    color = NuvioTheme.colors.TextSecondary
                )
                KinnoTvButton(
                    primary = true,
                    onClick = onDismiss,
                    modifier = Modifier.focusRequester(closeFocus).heightIn(min = 48.dp)
                        .tvPointerActivation(onClick = onDismiss)
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
        LaunchedEffect(Unit) { closeFocus.requestFocusAfterFrames() }
    }
}
