@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.ui.navigation.LocalPrimaryPageActive
import com.nuvio.tv.ui.theme.useKinnoPetrol

/** Bundled vector artwork; fixed layout, no image request, shader or focus-driven size change. */
@Composable
internal fun HomeNetworkLogoTile(
    network: HomeNetwork,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val artwork = networkTileArtwork(network.id)
    val caption = when (network.id) { 3353, 4330, 67, 1112 -> true; else -> false }
    val netflix = network.id == 213
    val inlineCaption = netflix || network.id == 3353 || network.id == 4330
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = if (inlineCaption) 12.5.sp else 12.sp,
        lineHeight = 16.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false))
    HomeBrowseTileButton(selected, enabled, onClick, modifier.semantics {
        if (artwork != null && !caption && !netflix) contentDescription = network.label
    }, cachePlate = useKinnoPetrol && LocalPrimaryPageActive.current) {
        when {
            artwork == null -> Text(network.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 14.sp, lineHeight = 16.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)))
            inlineCaption -> Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val markWidth = if (network.id == 4330) 14.dp else 10.dp
                NetworkTileImage(artwork, network.id, Modifier.width(markWidth).height(if (netflix) 19.dp else 14.dp))
                Text(network.label, style = labelStyle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            caption -> Column(horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                NetworkTileImage(artwork, network.id, Modifier.width(36.dp).height(14.dp))
                Text(network.label, modifier = Modifier.fillMaxWidth(), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    style = labelStyle)
            }
            else -> {
                val width = when (network.id) {
                    453 -> 44.dp
                    1024 -> 56.dp
                    else -> 60.dp
                }
                NetworkTileImage(artwork, network.id, Modifier.width(width).height(if (network.id == 2739) 22.dp else 18.dp))
            }
        }
    }
}

@Composable
private fun NetworkTileImage(resource: Int, id: Int, modifier: Modifier) {
    Image(painterResource(resource), contentDescription = null,
        modifier = modifier.testTag("network_logo_$id"), contentScale = ContentScale.Fit)
}

private fun networkTileArtwork(id: Int): Int? = when (id) {
    213 -> R.drawable.network_logo_netflix
    2739 -> R.drawable.network_logo_disney
    1024 -> R.drawable.network_logo_prime_video
    453 -> R.drawable.network_logo_hulu
    3353 -> R.drawable.network_logo_peacock
    4330 -> R.drawable.network_logo_paramount
    49 -> R.drawable.network_logo_hbo
    2552 -> R.drawable.network_logo_apple_tv
    67 -> R.drawable.network_logo_showtime
    174 -> R.drawable.network_logo_amc
    88 -> R.drawable.network_logo_fx
    4 -> R.drawable.network_logo_bbc_one
    1112 -> R.drawable.network_logo_crunchyroll
    56 -> R.drawable.network_logo_cartoon_network
    13 -> R.drawable.network_logo_nickelodeon
    else -> null
}
