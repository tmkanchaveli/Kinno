package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.nuvio.tv.ui.theme.kinnoQuietSurface
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.kinnoFocusReflection
import com.nuvio.tv.ui.theme.useKinnoPetrol

/** The contextual title action leads. Library is available for profiles with saved titles. */
@Composable
internal fun ModernHeroActions(
    onResume: (() -> Unit)?,
    onDetails: () -> Unit,
    onEnterContent: () -> Unit,
    enabled: Boolean = true,
    detailsFocusRequester: FocusRequester? = null,
    resumeLabel: String = stringResource(R.string.cw_resume),
    available: State<Boolean>? = null,
    onLibrary: (() -> Unit)? = null,
    libraryFocusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    // Keep controls measured through the adjacent rail; only place and expose their
    // focus targets at the original availability boundary.
    val placement = if (available == null) Modifier else Modifier
        .layout { measurable, constraints ->
            val actionRow = measurable.measure(constraints)
            layout(actionRow.width, actionRow.height) {
                if (available.value) actionRow.placeRelative(0, 0)
            }
        }
    Row(horizontalArrangement = Arrangement.spacedBy(if (useKinnoPetrol) 6.dp else 8.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = placement.onFocusChanged { onFocusChanged(it.hasFocus) }.focusGroup()
            .focusProperties { if (available?.value == false) canFocus = false }
            .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                onEnterContent(); true
            } else false
        }) {
        val detailsLabel = stringResource(R.string.cw_action_go_to_details)
        val compact = onResume != null && onLibrary != null && LocalDensity.current.fontScale > 1.2f
        val buttonWidth = if (compact) Modifier.weight(1f, fill = false) else Modifier
        HeroActionButton(if (onResume != null) resumeLabel else detailsLabel,
            onClick = { if (available?.value != false) (onResume ?: onDetails)() }, enabled = enabled, primary = true, icon = if (onResume != null) Icons.Default.PlayArrow else Icons.Outlined.Info, tag = "hero_primary_action",
            compact = compact, modifier = if (onResume == null && detailsFocusRequester != null) buttonWidth.focusRequester(detailsFocusRequester) else buttonWidth)
        if (onResume != null) HeroActionButton(detailsLabel, { if (available?.value != false) onDetails() }, enabled,
            primary = false, tag = "hero_details_action", showLabel = true, compact = compact,
            visibleLabel = if (compact) stringResource(R.string.tmdb_details_title) else detailsLabel,
            modifier = detailsFocusRequester?.let { buttonWidth.focusRequester(it) } ?: buttonWidth)
        if (onLibrary != null) HeroActionButton(
            label = stringResource(R.string.nav_library),
            onClick = { if (available?.value != false) onLibrary() },
            enabled = enabled,
            primary = false,
            tag = "hero_library_action",
            icon = Icons.Default.BookmarkBorder,
            showLabel = true, compact = compact,
            modifier = libraryFocusRequester?.let { buttonWidth.focusRequester(it) } ?: buttonWidth
        )
    }
}

@Composable
private fun HeroActionButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    primary: Boolean,
    tag: String,
    icon: ImageVector = Icons.Outlined.Info,
    showLabel: Boolean = primary,
    compact: Boolean = false,
    visibleLabel: String = label,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val colors = NuvioTheme.colors
    val petrol = useKinnoPetrol
    val targetHeight = with(LocalDensity.current) { maxOf(48.dp, 24.sp.toDp() + 20.dp) }
    val actionLabelStyle = if (petrol) NuvioTheme.textStyles.button.copy(fontSize = 12.5.sp, lineHeight = 16.sp)
        else NuvioTheme.textStyles.button
    val opticalHeight = with(LocalDensity.current) { maxOf(29.dp, actionLabelStyle.lineHeight.toDp() + 6.dp) }
    val action = modifier.semantics { contentDescription = label }
    if (petrol) {
        Box(action.heightIn(min = targetHeight).widthIn(min = targetHeight)
            .focusProperties { canFocus = enabled }
            .onFocusChanged { focused = it.isFocused }
            .testTag(tag)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.CenterStart) {
            Row(Modifier.heightIn(min = opticalHeight).widthIn(min = opticalHeight)
                .kinnoQuietSurface(999.dp, enabled)
                .drawWithContent {
                    drawContent()
                    if (focused) {
                        val inset = 1.dp.toPx()
                        drawRoundRect(colors.TextPrimary, Offset(inset, inset),
                            Size(size.width - 2 * inset, size.height - 2 * inset),
                            CornerRadius(size.height / 2), style = Stroke(2.dp.toPx()))
                    }
                }
                .padding(horizontal = if (compact) 5.dp else if (showLabel) 11.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                if (!compact) Icon(icon,
                    contentDescription = null, modifier = Modifier.size(13.dp),
                    tint = colors.TextPrimary.copy(alpha = if (enabled) 1f else .45f))
                if (showLabel) Text(visibleLabel, color = colors.TextPrimary.copy(alpha = if (enabled) 1f else .45f),
                    style = actionLabelStyle, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        return
    }
    Box(action.heightIn(min = targetHeight).widthIn(min = targetHeight)
        .drawWithContent {
            drawContent()
            if (focused) {
                val offset = Offset(4.dp.toPx(), 4.dp.toPx())
                val area = Size(size.width - 8.dp.toPx(), size.height - 8.dp.toPx())
                val radius = CornerRadius(area.height / 2f)
                drawRoundRect(colors.TextPrimary, offset, area, radius, style = Stroke(2.dp.toPx()))
            }
        }
        .focusProperties { canFocus = enabled }
        .onFocusChanged { focused = it.isFocused }
        .testTag(tag)
        .clickable(interactionSource = interaction, indication = null,
            enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().padding(3.dp)
            .kinnoControlSurface(radius = 999.dp, primary = primary, enabled = enabled)
            .kinnoFocusReflection(focused && primary && enabled))
        Row(Modifier.padding(horizontal = if (compact) 5.dp else if (primary) 18.dp else 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!compact) Icon(icon,
                contentDescription = null, modifier = Modifier.size(20.dp),
                tint = colors.TextPrimary.copy(alpha = if (enabled) 1f else 0.45f))
            if (showLabel) Text(visibleLabel, color = colors.TextPrimary.copy(alpha = if (enabled) 1f else 0.45f),
                style = NuvioTheme.textStyles.button, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
