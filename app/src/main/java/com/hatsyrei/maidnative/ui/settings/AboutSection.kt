package com.hatsyrei.maidnative.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.ui.common.AppDialog

private const val REPOSITORY = "github.com/HatsyRei/maid-native"

/** The installed version, on a row that opens the About dialog. */
@Composable
internal fun AboutSection() {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val versionName = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    val version = stringResource(R.string.about_version, versionName)
    var showing by remember { mutableStateOf(false) }

    NavigationRow(
        title = stringResource(R.string.about_title),
        summary = version,
        onClick = {
            focusManager.clearFocus()
            showing = true
        },
    )

    if (showing) AboutDialog(version = version, onDismiss = { showing = false })
}

@Composable
private fun AboutDialog(version: String, onDismiss: () -> Unit) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon()
                Column {
                    Text(stringResource(R.string.app_name))
                    Text(
                        version,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.about_description))
                LinkRow(stringResource(R.string.about_source), REPOSITORY)
                LinkRow(stringResource(R.string.about_report_issue), "$REPOSITORY/issues")
                LinkRow(
                    title = stringResource(R.string.about_license),
                    address = "$REPOSITORY/blob/main/LICENSE",
                    summary = stringResource(R.string.about_license_summary),
                )
            }
        },
    )
}

@Composable
private fun LinkRow(title: String, address: String, summary: String = address) {
    val uriHandler = LocalUriHandler.current
    NavigationRow(
        title = title,
        summary = summary,
        onClick = {
            try {
                uriHandler.openUri("https://$address")
            } catch (_: IllegalArgumentException) {
                // No browser installed.
            }
        },
    )
}

/** The launcher icon, layered by hand as `painterResource` can't load an adaptive one. */
@Composable
private fun AppIcon() {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            // An adaptive icon shows the middle 72 of its 108 units.
            modifier = Modifier.requiredSize(72.dp),
        )
    }
}
