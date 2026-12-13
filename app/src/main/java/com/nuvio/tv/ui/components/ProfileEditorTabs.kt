package com.nuvio.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.kinnoControlSurface
import com.nuvio.tv.ui.theme.useKinnoPetrol

enum class ProfileEditorTab {
    Avatar,
    Background
}

@Composable
fun ProfileEditorTabs(
    selectedTab: ProfileEditorTab,
    showBackgroundTab: Boolean,
    onTabSelected: (ProfileEditorTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        ProfileEditorTabItem(
            label = stringResource(R.string.profile_editor_tab_avatar),
            isSelected = selectedTab == ProfileEditorTab.Avatar,
            onClick = { onTabSelected(ProfileEditorTab.Avatar) }
        )
        if (showBackgroundTab) {
            ProfileEditorTabItem(
                label = stringResource(R.string.profile_editor_tab_background),
                isSelected = selectedTab == ProfileEditorTab.Background,
                onClick = { onTabSelected(ProfileEditorTab.Background) }
            )
        }
    }
}

@Composable
internal fun ProfileEditorTabItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(999.dp)
    val outline = if (useKinnoPetrol) BorderStroke(2.dp, KinnoPetrol.Ivory) else NuvioTheme.focusRing.border(2.dp)
    Box(
        modifier.heightIn(min = 48.dp)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(vertical = 5.dp)
            .kinnoControlSurface(radius = 999.dp, selected = isSelected)
            .then(if (isFocused) Modifier.border(outline, shape) else Modifier)
            .padding(horizontal = 15.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = NuvioTheme.colors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
