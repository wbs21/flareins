package com.rrajath.grove.capture

import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capturefeature.capture.PageTitleFetcher
import com.rrajath.grove.capturefeature.capture.ShareIntake

/**
 * Production wiring for [ShareIntake] over [GroveApplication]. Lives in `:app`
 * so the feature module only sees the injected [ShareIntake.Deps].
 */
fun shareIntakeDeps(app: GroveApplication): ShareIntake.Deps = ShareIntake.Deps(
    settings = app.settingsRepository,
    vault = app.vault,
    sync = app.syncManager,
    context = app,
    newOrgId = { app.orgIdAllocator.next() },
    fetchTitle = { url -> PageTitleFetcher.fetch(url, app) },
    notify = ShareIntake.toaster(app),
)
