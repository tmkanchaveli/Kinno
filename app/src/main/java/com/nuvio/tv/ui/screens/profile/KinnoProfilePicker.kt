@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.profile

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.kinnoQuietSurface
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker

@Composable
internal fun ProfileSelectionMainContent(
    screenTitle: String,
    screenSubtitle: String,
    screenHint: String,
    isManagementMode: Boolean,
    profiles: List<UserProfile>,
    activeProfileId: Int,
    canAddProfile: Boolean,
    profilePinEnabled: Map<Int, Boolean>,
    avatarImageUrlsById: Map<String, String>,
    onManageProfilesClick: (() -> Unit)? = null,
    onProfileFocused: (UserProfile?) -> Unit,
    onProfileSelected: (UserProfile) -> Unit,
    onProfileLongPress: (UserProfile) -> Unit,
    onAddProfileClick: () -> Unit,
) {
    val ids = profiles.map { it.id }
    val profileFocus = remember(ids) { ids.associateWith { FocusRequester() } }
    val addFocus = remember { FocusRequester() }
    val manageFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var lastFocusedId by remember { mutableStateOf<Int?>(null) }
    var portraitRowFocused by remember { mutableStateOf(false) }
    val initialIndex = profiles.indexOfFirst { it.id == activeProfileId }.coerceAtLeast(0)
    val actionsFocus = if (onManageProfilesClick != null) manageFocus else addFocus.takeIf { canAddProfile }
    val returnFocus = profileFocus[lastFocusedId] ?: profileFocus[activeProfileId] ?: profileFocus.values.firstOrNull()
    LaunchedEffect(ids, activeProfileId, canAddProfile, isManagementMode) {
        if (profiles.isNotEmpty()) listState.scrollToItem(initialIndex)
        withFrameNanos { }
        val target = profiles.getOrNull(initialIndex)?.let { profileFocus[it.id] } ?: actionsFocus
        target?.requestFocus()
    }

    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 440.dp || maxWidth < 640.dp
        val inset = (maxWidth * 0.065f).coerceIn(24.dp, 76.dp)
        val availableWidth = maxWidth - inset * 2
        val gap = if (compact || profiles.size >= 5) 12.dp else 28.dp
        val fitWidth = (availableWidth - gap * (profiles.size - 1).coerceAtLeast(0)) / profiles.size.coerceAtLeast(1)
        // A crowded row scrolls rather than shrinking the names or portraits below their usable size.
        val tileWidth = fitWidth.coerceIn(105.dp, if (compact) 136.dp else 164.dp) * fontScale.coerceAtMost(1.25f)
        val portraitSize = minOf(tileWidth - 12.dp, if (compact) 98.dp else 136.dp)
        val compactFooter = availableWidth < 440.dp * fontScale
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
            .padding(horizontal = inset, vertical = if (compact) 18.dp else 26.dp)) {
            Image(painterResource(R.drawable.kinno_wordmark_vector), stringResource(R.string.kinno_profile_brand),
                modifier = Modifier.height(if (compact) 24.dp else 29.dp).testTag("profile_picker_brand"),
                contentScale = ContentScale.Fit)
            Spacer(Modifier.height(if (compact) 15.dp else 26.dp))
            Text(screenTitle, modifier = Modifier.testTag("profile_picker_title").semantics { heading() },
                color = KinnoPetrol.Ivory,
                style = MaterialTheme.typography.displayMedium.copy(textDirection = screenTitle.contentTextDirection()),
                fontSize = if (compact) 36.sp else 46.sp, lineHeight = if (compact) 44.sp else 54.sp,
                letterSpacing = (-1.25).sp, fontWeight = FontWeight.SemiBold)
            if (isManagementMode) {
                Spacer(Modifier.height(4.dp))
                Text(screenSubtitle, color = KinnoPetrol.SecondaryText, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(if (compact) 17.dp else 32.dp))
            if (profiles.isEmpty()) {
                Text(stringResource(R.string.profile_selection_empty), color = KinnoPetrol.SecondaryText)
            } else {
                LazyRow(state = listState, modifier = Modifier.fillMaxWidth().testTag("profile_picker_tiles")
                    .onFocusChanged { portraitRowFocused = it.hasFocus }.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    items(profiles, key = { it.id }) { profile ->
                        KinnoProfilePortrait(profile,
                            avatarImageUrl = profile.avatarUrl?.takeIf(String::isNotBlank)
                                ?: profile.avatarId?.let(avatarImageUrlsById::get)?.takeIf(String::isNotBlank),
                            pinProtected = profilePinEnabled[profile.id] == true,
                            current = profile.id == activeProfileId, width = tileWidth, diameter = portraitSize,
                            focusRequester = profileFocus.getValue(profile.id), downRequester = actionsFocus,
                            onFocused = { lastFocusedId = profile.id; onProfileFocused(profile) },
                            onClick = { onProfileSelected(profile) }, onLongPress = { onProfileLongPress(profile) })
                    }
                }
            }
            Spacer(Modifier.height(if (compact) 16.dp else 27.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(KinnoPetrol.SecondaryText.copy(alpha = 0.20f)))
            Spacer(Modifier.height(if (compact) 9.dp else 14.dp))
            // Keep the measured hint space when focus moves to a footer action.
            val hintVisibility = if (portraitRowFocused) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                onManageProfilesClick?.let { manage ->
                    PickerAction("profile_manage", stringResource(if (isManagementMode) R.string.kinno_profile_done else R.string.profile_manage_button),
                        if (isManagementMode) Icons.Outlined.Check else Icons.Outlined.Edit, manageFocus, returnFocus,
                        if (compactFooter) Modifier.weight(1f) else Modifier, onClick = manage)
                }
                if (canAddProfile) PickerAction("profile_add", stringResource(R.string.profile_add_new),
                    Icons.Outlined.Add, addFocus, returnFocus, if (compactFooter) Modifier.weight(1f) else Modifier,
                    onFocused = { onProfileFocused(null) }, onClick = onAddProfileClick)
                if (!compactFooter) Text(screenHint, color = KinnoPetrol.SecondaryText,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, modifier = Modifier.weight(1f).then(hintVisibility))
            }
            if (compactFooter) {
                Spacer(Modifier.height(8.dp))
                Text(screenHint, modifier = hintVisibility, color = KinnoPetrol.SecondaryText, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun KinnoProfilePortrait(
    profile: UserProfile, avatarImageUrl: String?, pinProtected: Boolean, current: Boolean,
    width: Dp, diameter: Dp, focusRequester: FocusRequester, downRequester: FocusRequester?,
    onFocused: () -> Unit, onClick: () -> Unit, onLongPress: () -> Unit,
) {
    val primaryLabel = stringResource(R.string.kinno_profile_primary)
    val currentLabel = stringResource(R.string.kinno_profile_current)
    val protectedLabel = stringResource(R.string.kinno_profile_protected)
    val states = listOfNotNull(primaryLabel.takeIf { profile.isPrimary }, currentLabel.takeIf { current },
        protectedLabel.takeIf { pinProtected }).joinToString(", ")
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(width).testTag("profile_card_${profile.id}").focusRequester(focusRequester)
        .focusProperties { if (downRequester != null) down = downRequester }
        .semantics { contentDescription = profile.name; stateDescription = states }
        .pickerInput(onFocus = { focused = it; if (it) onFocused() }, onClick = onClick, onLongPress = onLongPress),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val profileColor = remember(profile.avatarColorHex) {
            runCatching { Color(android.graphics.Color.parseColor(profile.avatarColorHex)) }.getOrDefault(KinnoPetrol.DockTop)
        }
        Box(Modifier.size(diameter).testTag("profile_portrait_${profile.id}")
            .then(if (focused) Modifier.border(2.dp, KinnoPetrol.Ivory, CircleShape) else Modifier),
            contentAlignment = Alignment.Center) {
            ProfilePickerAvatar(profile.name, profileColor, avatarImageUrl, "profile_avatar_${profile.id}")
            if (pinProtected) Box(Modifier.align(Alignment.BottomEnd).padding(3.dp).size(22.dp)
                .background(KinnoPetrol.DockBottom, CircleShape).border(1.dp, KinnoPetrol.SecondaryText, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(13.dp), tint = KinnoPetrol.Ivory)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(profile.name, color = KinnoPetrol.Ivory,
            style = MaterialTheme.typography.titleMedium.copy(textDirection = profile.name.contentTextDirection()),
            fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().testTag("profile_name_${profile.id}"))
        if (current || profile.isPrimary) {
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (current) Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = KinnoPetrol.Amber)
                Text(if (current) currentLabel else primaryLabel, color = if (current) KinnoPetrol.Amber else KinnoPetrol.SecondaryText,
                    style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("profile_status_${profile.id}"))
            }
        }
    }
}

@Composable
private fun ProfilePickerAvatar(name: String, color: Color, imageUrl: String?, tag: String) {
    var hasArtwork by remember(imageUrl) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().clip(CircleShape).drawWithCache {
        val tint = Brush.radialGradient(
            0f to lerp(KinnoPetrol.Ground, color, 0.67f), 0.60f to lerp(KinnoPetrol.Ground, color, 0.37f),
            1f to lerp(KinnoPetrol.Ground, color, 0.10f), center = Offset(size.width * 0.28f, size.height * 0.18f),
            radius = size.minDimension.coerceAtLeast(1f))
        onDrawBehind { drawRect(tint) }
    }.testTag(tag).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        if (!hasArtwork) Text(remember(name) { profilePickerInitials(name) }, color = KinnoPetrol.Ivory,
            fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.testTag("${tag}_initials"))
        if (!imageUrl.isNullOrBlank()) AsyncImage(model = imageUrl, contentDescription = null,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            onLoading = { hasArtwork = false }, onSuccess = { hasArtwork = true }, onError = { hasArtwork = false })
    }
}

internal fun profilePickerInitials(name: String): String = name.trim().split(Regex("\\s+")).take(2)
    .filter(String::isNotEmpty).joinToString("") { String(Character.toChars(it.codePointAt(0))).uppercase() }.ifEmpty { "?" }

@Composable
private fun PickerAction(
    tag: String, label: String, icon: ImageVector, requester: FocusRequester, upRequester: FocusRequester?,
    modifier: Modifier, onFocused: () -> Unit = {}, onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(modifier.heightIn(min = 48.dp).testTag(tag).focusRequester(requester)
        .focusProperties { if (upRequester != null) up = upRequester }
        .pickerInput(onFocus = { focused = it; if (it) onFocused() }, onClick = onClick)
        .padding(vertical = 5.dp)
        .kinnoQuietSurface(999.dp)
        .then(if (focused) Modifier.border(2.dp, KinnoPetrol.Ivory, CircleShape) else Modifier)
        .padding(horizontal = 15.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = KinnoPetrol.Ivory)
        Text(label, modifier = Modifier.testTag("${tag}_label"), color = KinnoPetrol.Ivory,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun Modifier.pickerInput(
    onFocus: (Boolean) -> Unit, onClick: () -> Unit, onLongPress: (() -> Unit)? = null,
): Modifier {
    var longPressTriggered by remember { mutableStateOf(false) }
    val tracker = rememberLongPressKeyTracker()
    val interaction = remember { MutableInteractionSource() }
    val longClickLabel = stringResource(R.string.kinno_profile_manage_single)
    return this.onFocusChanged {
        onFocus(it.isFocused)
        if (!it.isFocused) longPressTriggered = false
    }
        .onPreviewKeyEvent { event ->
            val manage = onLongPress ?: return@onPreviewKeyEvent false
            val key = event.nativeKeyEvent
            if (key.action == AndroidKeyEvent.ACTION_DOWN && key.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                // A dialog can consume the release while this composition retains logical focus.
                if (key.repeatCount == 0 || !longPressTriggered) { longPressTriggered = true; manage() }
                return@onPreviewKeyEvent true
            }
            if (key.action == AndroidKeyEvent.ACTION_DOWN && key.repeatCount == 0 && isPickerSelectKey(key.keyCode)) {
                longPressTriggered = false
            }
            if (tracker.handle(key, ::isPickerSelectKey) { longPressTriggered = true; manage() }) {
                if (key.action == AndroidKeyEvent.ACTION_UP) longPressTriggered = false
                return@onPreviewKeyEvent true
            }
            if (key.action == AndroidKeyEvent.ACTION_UP && longPressTriggered &&
                (isPickerSelectKey(key.keyCode) || key.keyCode == AndroidKeyEvent.KEYCODE_MENU)) {
                longPressTriggered = false
                return@onPreviewKeyEvent true
            }
            false
        }
        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
        .semantics {
            role = Role.Button
            if (onLongPress != null) onLongClick(longClickLabel) { onLongPress(); true }
        }
}

private fun isPickerSelectKey(keyCode: Int) = keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
    keyCode == AndroidKeyEvent.KEYCODE_ENTER || keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER

/** The fixed petrol falloff is drawn once per frame only when the screen needs repainting. */
internal fun Modifier.kinnoProfileBackdrop(): Modifier = drawWithCache {
    val gradient = Brush.radialGradient(
        listOf(Color(0xFF2A5158), KinnoPetrol.Ground, Color(0xFF0B171E)),
        center = Offset(size.width * 0.74f, -size.height * 0.12f),
        radius = maxOf(size.width * 0.86f, size.height).coerceAtLeast(1f))
    onDrawBehind { drawRect(gradient) }
}
