package com.nuvio.tv.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.AssistChip
import androidx.tv.material3.AssistChipDefaults
import androidx.tv.material3.Icon
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.kinnoQuietSurface
import com.nuvio.tv.ui.theme.useKinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay as coroutineDelay

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RefreshFilterChip(
    onClick: () -> Unit,
    isLoading: Boolean = false,
    onFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val petrol = useKinnoPetrol
    val contentColor = if (petrol) KinnoPetrol.Ivory else if (isFocused) {
        NuvioTheme.colors.OnSecondary
    } else {
        NuvioTheme.colors.TextSecondary
    }

    val rotationAnimatable = remember { Animatable(0f) }
    var hasCompletedFullRotation by remember { mutableStateOf(false) }
    LaunchedEffect(isLoading) {
        if (isLoading) {
            // Spin continuously while loading
            coroutineDelay(100)
            hasCompletedFullRotation = false
            while (true) {
                val remaining = 360f - rotationAnimatable.value
                rotationAnimatable.animateTo(
                    targetValue = 360f,
                    animationSpec = tween(
                        durationMillis = (remaining / 360f * 1000).toInt(),
                        easing = LinearEasing
                    )
                )
                hasCompletedFullRotation = true
                rotationAnimatable.snapTo(0f)
            }
        } else {
            // Complete current rotation then stop
            if (hasCompletedFullRotation && rotationAnimatable.value > 0f) {
                val remaining = 360f - rotationAnimatable.value
                rotationAnimatable.animateTo(
                    targetValue = 360f,
                    animationSpec = tween(
                        durationMillis = (remaining / 360f * 1000).toInt(),
                        easing = LinearEasing
                    )
                )
            }
            rotationAnimatable.snapTo(0f)
            hasCompletedFullRotation = false
        }
    }

    val label = stringResource(R.string.cd_refresh)
    val shape = RoundedCornerShape(if (petrol) 12.dp else 20.dp)
    AssistChip(
        onClick = onClick,
        modifier = modifier.then(if (petrol) Modifier.kinnoQuietSurface(12.dp) else Modifier)
            .semantics { role = Role.Button; contentDescription = label }
            .onFocusChanged {
                isFocused = it.isFocused
                onFocusChanged(it.isFocused)
            },
        colors = AssistChipDefaults.colors(
            containerColor = if (petrol) Color.Transparent else NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = if (petrol) Color.Transparent else NuvioTheme.colors.Secondary,
            contentColor = contentColor,
            focusedContentColor = contentColor
        ),
        border = AssistChipDefaults.border(
            border = if (petrol) Border.None else Border(BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border), shape = shape),
            focusedBorder = Border(
                border = if (petrol) BorderStroke(1.5.dp, KinnoPetrol.Ivory)
                    else BorderStroke(NuvioTheme.spacing.xxs, NuvioTheme.colors.FocusRing),
                shape = shape
            )
        ),
        shape = AssistChipDefaults.shape(shape = shape)
    ) {
        Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = null,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = rotationAnimatable.value },
            tint = contentColor
        )
    }
}
