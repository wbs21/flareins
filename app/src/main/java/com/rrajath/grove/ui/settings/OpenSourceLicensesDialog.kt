package com.rrajath.grove.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.grove
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Assets bundled for Apache-2.0 and third-party notice compliance. */
private val LICENSE_ASSETS = listOf(
    "licenses/LICENSE",
    "licenses/NOTICE",
    "licenses/THIRD_PARTY_NOTICES.md",
    "licenses/FONT_LICENSE_OFL.txt",
)

private const val GITHUB_LICENSES_URL =
    "https://github.com/wbs21/flareins/blob/main/OPEN_SOURCE_LICENSES.md"

/**
 * Read-only viewer for the license and notice files shipped inside the APK.
 * The files stay in assets so every distributed build carries the same text
 * that the repository's LICENSE and NOTICE files contain.
 */
@Composable
internal fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val unavailable = stringResource(R.string.settings_licenses_unavailable)
    val licenses by produceState(initialValue = "", context) {
        value = withContext(Dispatchers.IO) {
            LICENSE_ASSETS.mapNotNull { path ->
                runCatching {
                    context.assets.open(path).bufferedReader().use { it.readText() }
                }.getOrNull()
            }.joinToString("\n\n" + "=".repeat(72) + "\n\n")
        }.ifBlank { unavailable }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_about_licenses)) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = licenses,
                    fontFamily = PlexMono,
                    fontSize = 12.sp,
                    color = MaterialTheme.grove.ink2,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_licenses_close))
            }
        },
        dismissButton = {
            TextButton(onClick = { runCatching { uriHandler.openUri(GITHUB_LICENSES_URL) } }) {
                Text(stringResource(R.string.settings_licenses_view_github))
            }
        },
    )
}
