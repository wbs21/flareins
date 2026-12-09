package com.rrajath.grove.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.checkinfeature.checkin.CheckinDetailScreen
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.coreui.ui.theme.grove

internal fun NavGraphBuilder.groveCheckinsGraph(
    app: GroveApplication,
) {
    screen(Routes.CHECKIN) { entry ->
        val fileName = entry.arguments?.getString("file").orEmpty()
        val store by app.checkinsStore.collectAsStateWithLifecycle()
        val ready = store
        if (ready != null) {
            CheckinDetailScreen(
                store = ready,
                fileName = fileName,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = androidx.compose.material3.MaterialTheme.grove.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
