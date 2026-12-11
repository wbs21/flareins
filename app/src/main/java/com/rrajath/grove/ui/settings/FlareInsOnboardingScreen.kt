package com.rrajath.grove.ui.settings

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.coreui.ui.components.BrandMark
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.vault.SafVault
import com.rrajath.grove.vault.SafVaultRoots
import com.rrajath.grove.vault.VaultLocation
import com.rrajath.grove.vault.VaultMigration
import kotlinx.coroutines.launch

/**
 * FlareIns' first-run vault choice. Kept to one decision: use a user-picked
 * SAF folder, or keep the app-private library. No Syncthing tutorial and no
 * connection-code setup.
 */
@Composable
fun FlareInsOnboardingScreen(onDone: () -> Unit) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as GroveApplication
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val persisted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.isSuccess
        if (!persisted) {
            Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            working = true
            val roots = SafVault.prepare(context, uri, resources.getString(R.string.app_name))
            val copied = roots != null &&
                VaultMigration.privateToSaf(
                    context,
                    roots,
                    app.tasksRoot,
                    app.notesRoot,
                    app.checkinsRoot,
                    app.accountRoot,
                )
            if (roots == null || !copied) {
                working = false
                Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            VaultLocation.save(context, roots)
            app.settingsRepository.setVaultTreeUri(roots.root.toString())
            app.settingsRepository.setOnboardingDone(true, BuildConfig.VERSION_CODE)
            working = false
            onDone()
        }
    }

    fun useAppStorage() {
        scope.launch {
            working = true
            val stored = VaultLocation.load(context)
            val root = stored.root
            val flare = stored.flareDocId
            val tasks = stored.tasksDocId
            val notes = stored.notesDocId
            val copied = if (root != null && flare != null && tasks != null && notes != null) {
                val checkins = stored.checkinsDocId
                    ?: SafVault.ensureChild(context, root, flare, "checkins")
                val account = stored.accountDocId
                    ?: SafVault.ensureChild(context, root, flare, "account")
                VaultMigration.safToPrivate(
                    context,
                    SafVaultRoots(root, flare, tasks, notes, checkins, account),
                    app.tasksRoot,
                    app.notesRoot,
                    app.checkinsRoot,
                    app.accountRoot,
                )
            } else {
                true
            }
            if (!copied) {
                working = false
                Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            VaultLocation.clear(context)
            app.settingsRepository.clearVaultTreeUri()
            app.settingsRepository.setOnboardingDone(true, BuildConfig.VERSION_CODE)
            working = false
            onDone()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg),
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            BrandMark(tileSize = 74.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.flareins_onboarding_tagline),
                fontFamily = PlexSans,
                fontSize = 15.sp,
                color = c.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 280.dp),
            )
            Spacer(Modifier.weight(1f))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.surface)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row {
                Pill(
                    stringResource(R.string.flareins_onboarding_recommended),
                    fg = c.green,
                    bg = c.greenSoft,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                stringResource(R.string.flareins_onboarding_vault_title),
                fontFamily = PlexSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = c.ink,
            )
            Text(
                stringResource(R.string.flareins_onboarding_vault_desc),
                fontFamily = PlexSans,
                fontSize = 13.sp,
                color = c.ink2,
            )
        }

        Spacer(Modifier.height(22.dp))

        Box(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.accent)
                .clickable(enabled = !working) { folderPicker.launch(null) },
            contentAlignment = Alignment.Center,
        ) {
            if (working) {
                CircularProgressIndicator(color = c.accentInk, strokeWidth = 2.dp)
            } else {
                Text(
                    stringResource(R.string.flareins_onboarding_choose),
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = c.accentInk,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !working) { useAppStorage() }
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.flareins_onboarding_use_app_storage),
                fontFamily = PlexSans,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                color = c.ink2,
            )
            Text(
                stringResource(R.string.flareins_onboarding_app_storage_desc),
                fontFamily = PlexSans,
                fontSize = 11.5.sp,
                color = c.ink3,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
}