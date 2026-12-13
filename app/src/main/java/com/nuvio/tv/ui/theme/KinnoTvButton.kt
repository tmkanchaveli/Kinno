package com.nuvio.tv.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonBorder
import androidx.tv.material3.ButtonColors
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ButtonScale
import androidx.tv.material3.ButtonShape
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Surface

internal val kinnoDestructiveContentColor: Color
    @Composable get() = lerp(NuvioTheme.colors.Error, KinnoPetrol.Ivory, 0.58f)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun KinnoTvButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.colors(),
    shape: ButtonShape = ButtonDefaults.shape(),
    scale: ButtonScale = ButtonDefaults.scale(),
    border: ButtonBorder = ButtonDefaults.border(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    primary: Boolean = false,
    selected: Boolean = false,
    destructive: Boolean = false,
    radius: Dp = 12.dp,
    content: @Composable RowScope.() -> Unit,
) {
    if (!useKinnoPetrol) {
        Button(
            onClick = onClick, modifier = modifier, enabled = enabled, colors = colors,
            shape = shape, scale = scale, border = border, contentPadding = contentPadding, content = content,
        )
        return
    }
    val outline = RoundedCornerShape(radius)
    val ink = if (destructive) kinnoDestructiveContentColor else KinnoPetrol.Ivory
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.kinnoControlSurface(
            radius = radius, primary = primary && !destructive, selected = selected, enabled = enabled,
        ).semantics { role = Role.Button },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = ink,
            focusedContainerColor = Color.Transparent, focusedContentColor = ink,
            pressedContainerColor = KinnoPetrol.Ivory.copy(alpha = 0.09f), pressedContentColor = ink,
            disabledContainerColor = Color.Transparent, disabledContentColor = ink.copy(alpha = 0.48f),
        ),
        shape = ClickableSurfaceDefaults.shape(outline),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.5.dp, KinnoPetrol.Ivory), shape = outline),
            pressedBorder = Border(BorderStroke(1.5.dp, KinnoPetrol.Ivory), shape = outline),
        ),
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            // TV Material's stock content row sits at the top-start when the target is larger.
            Row(
                modifier = Modifier.align(Alignment.Center).defaultMinSize(58.dp, 40.dp).padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** An inset disc keeps the glyph and its focus ring clear of adjacent dividers. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun KinnoTvIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()
    val colors = NuvioTheme.colors
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        enabled = enabled,
        interactionSource = interactions,
        colors = IconButtonDefaults.colors(
            containerColor = Color.Transparent, contentColor = colors.TextPrimary,
            focusedContainerColor = Color.Transparent, focusedContentColor = colors.TextPrimary,
            pressedContainerColor = Color.Transparent, pressedContentColor = colors.TextPrimary,
            disabledContainerColor = Color.Transparent, disabledContentColor = colors.TextTertiary,
        ),
        border = IconButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None,
            focusedDisabledBorder = Border.None),
        scale = IconButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
    ) {
        Box(
            modifier = Modifier.size(36.dp)
                .kinnoControlSurface(radius = 18.dp, selected = enabled && pressed, enabled = enabled)
                .then(if (focused) Modifier.border(1.5.dp, colors.TextPrimary, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription, Modifier.size(20.dp))
        }
    }
}
