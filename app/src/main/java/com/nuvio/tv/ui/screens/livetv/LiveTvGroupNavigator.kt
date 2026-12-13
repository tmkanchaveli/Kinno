package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.util.tvPointerActivation

internal data class LiveTvGroupCategory(val id: String, val label: String, val count: Int)

internal fun channelGroupRailWidth(viewport: Dp, fontScale: Float): Dp =
    (192.dp * fontScale.coerceIn(1f, 1.7f)).coerceAtMost(viewport * .34f)

/** Persistent categories filter immediately on focus; only Right enters the channel list. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveTvGroupNavigator(
    categories: List<LiveTvGroupCategory>,
    selectedId: String,
    restoreFocusRequest: Int,
    onSelect: (String) -> Unit,
    onEnterChannels: () -> Unit,
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    // Focus followed by the same pointer/OK click must dispatch only one selection.
    // Keep the pending selection synchronously so rapid D-pad events do not await recomposition.
    val dispatchedSelection = remember { mutableStateOf(selectedId) }
    SideEffect { dispatchedSelection.value = selectedId }
    val selectCategory: (String) -> Unit = { id ->
        if (dispatchedSelection.value != id) {
            dispatchedSelection.value = id
            onSelect(id)
        }
    }
    val channelsKey = channelPaneKey(LocalLayoutDirection.current)
    val fontScale = LocalDensity.current.fontScale
    val countWidth = maxOf(18f, categories.maxOfOrNull { it.count.toString().length }?.times(7.5f * fontScale) ?: 18f).dp
    LaunchedEffect(restoreFocusRequest) {
        if (restoreFocusRequest == 0) return@LaunchedEffect
        val index = categories.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: return@LaunchedEffect
        listState.scrollToItem(index)
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.any { it.key == selectedId }) {
            requesters[selectedId]?.requestFocus()
        }
    }
    val divider = NuvioTheme.colors.TextSecondary.copy(alpha = .2f)
    val firstCategoryId = categories.firstOrNull { it.id.startsWith("group:") }?.id
    LazyColumn(
        state = listState,
        modifier = modifier.drawBehind {
            val x = if (layoutDirection == LayoutDirection.Ltr) size.width - .5.dp.toPx() else .5.dp.toPx()
            drawLine(divider, Offset(x, 0f), Offset(x, size.height), .5.dp.toPx())
        }
            .testTag("livetv_group_navigation").onFocusChanged { onFocusChanged(it.hasFocus) }.focusGroup(),
        contentPadding = PaddingValues(start = 0.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(categories, key = { it.id }) { category ->
            val selected = category.id == selectedId
            val requester = rememberLiveTvRowFocusRequester(category.id, requesters)
            val countDescription = pluralStringResource(R.plurals.livetv_count, category.count, category.count)
            val click = {
                requester.requestFocus()
                selectCategory(category.id)
            }
            Column {
                if (category.id == "all" || category.id == firstCategoryId) {
                    Text(stringResource(if (category.id == "all") R.string.library_title else R.string.collections_header),
                        Modifier.padding(start = 8.dp, top = if (category.id == "all") 0.dp else 10.dp, bottom = 6.dp).semantics { heading() },
                        style = MaterialTheme.typography.labelSmall, color = NuvioTheme.colors.TextSecondary)
                }
                val shape = RoundedCornerShape(5.dp)
                Surface(
                    onClick = click,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .then(if (selected) Modifier.background(KinnoPetrol.Amber.copy(alpha = .09f), shape).drawBehind {
                            val width = 2.dp.toPx()
                            val x = if (layoutDirection == LayoutDirection.Ltr) width / 2 else size.width - width / 2
                            val inset = 9.dp.toPx()
                            drawLine(KinnoPetrol.Amber, Offset(x, inset), Offset(x, size.height - inset), width)
                        } else Modifier)
                        .testTag("livetv_group_${category.id}")
                        .focusRequester(requester)
                        .onFocusChanged { if (it.isFocused) selectCategory(category.id) }
                        .semantics { this.selected = selected; stateDescription = countDescription }
                        .onPreviewKeyEvent {
                            if (it.key == channelsKey) {
                                if (it.type == KeyEventType.KeyDown && category.count > 0) onEnterChannels()
                                true
                            } else false
                        }.tvPointerActivation(onClick = click),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = NuvioTheme.colors.TextPrimary,
                        focusedContainerColor = Color.White.copy(alpha = 0.025f),
                        focusedContentColor = NuvioTheme.colors.TextPrimary,
                    ),
                    shape = ClickableSurfaceDefaults.shape(shape),
                    border = ClickableSurfaceDefaults.border(focusedBorder = Border(
                        BorderStroke(1.5.dp, KinnoPetrol.Ivory), shape = shape)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 7.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                            Icon(when (category.id) {
                                "all" -> Icons.Outlined.LiveTv
                                "favorites" -> Icons.Outlined.StarBorder
                                "recent" -> Icons.Outlined.History
                                else -> when (category.label.trim().lowercase(java.util.Locale.ROOT)) {
                                    "sport", "sports", "soccer" -> Icons.Outlined.SportsSoccer
                                    else -> Icons.Outlined.FolderOpen
                                }
                            }, contentDescription = null, modifier = Modifier.size(20.dp).testTag("livetv_group_icon_${category.id}"),
                                tint = if (selected) LIVE_TV_ORANGE_EDGE else NuvioTheme.colors.TextSecondary)
                        }
                        Text(category.label, modifier = Modifier.weight(1f).testTag("livetv_group_label_${category.id}"),
                            maxLines = if (category.label.any(Char::isWhitespace)) 2 else 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 14.sp, lineHeight = 20.sp, platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            fontWeight = FontWeight.Medium)
                        Text(category.count.toString(), modifier = Modifier.width(countWidth).testTag("livetv_group_count_${category.id}"),
                            textAlign = TextAlign.End, maxLines = 1, style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp, lineHeight = 16.sp, platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            color = NuvioTheme.colors.TextSecondary)
                    }
                }
            }
        }
    }
}

internal fun groupRailKey(direction: LayoutDirection): Key =
    if (direction == LayoutDirection.Rtl) Key.DirectionRight else Key.DirectionLeft

internal fun channelPaneKey(direction: LayoutDirection): Key =
    if (direction == LayoutDirection.Rtl) Key.DirectionLeft else Key.DirectionRight
