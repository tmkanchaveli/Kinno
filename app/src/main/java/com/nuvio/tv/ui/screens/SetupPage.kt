package com.nuvio.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.BrandWordmark
import com.nuvio.tv.ui.theme.KinnoPetrol
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.tvPointerActivation

/** Both first-run decisions use the same vertical remote path, including at large font scales. */
@Composable
internal fun SetupPage(title: String, description: String, actions: @Composable ColumnScope.() -> Unit) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val stacked = maxWidth < 760.dp || largeText
        val body = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = if (maxWidth < 760.dp) 24.dp else 58.dp, vertical = 28.dp)
        val intro: @Composable () -> Unit = {
            if (!largeText) {
                BrandWordmark(Modifier.height(if (stacked) 32.dp else 44.dp), stringResource(R.string.app_name))
                Spacer(Modifier.height(if (stacked) 16.dp else 32.dp))
            }
            Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                color = NuvioTheme.colors.TextPrimary)
            Spacer(Modifier.height(12.dp))
            Text(description, style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
        }
        if (stacked) {
            Column(body) {
                intro()
                Spacer(Modifier.height(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = actions)
            }
        } else {
            Row(body, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(0.43f)) { intro() }
                Spacer(Modifier.width(48.dp))
                Column(Modifier.weight(0.57f), verticalArrangement = Arrangement.spacedBy(14.dp), content = actions)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SetupChoice(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().tvPointerActivation(onClick = onClick).semantics { role = Role.Button },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = KinnoPetrol.Ivory,
            focusedContentColor = KinnoPetrol.Ground,
            pressedContainerColor = KinnoPetrol.Amber,
            pressedContentColor = KinnoPetrol.Ground
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 100.dp).padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(icon, null, Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                    color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.8f))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}
