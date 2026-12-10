package com.rrajath.grove.widget

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards the pre-:feature-widget component names. Android stores an AppWidget's
 * receiver ComponentName on the launcher side, so these classes must stay
 * declared across app upgrades even though their implementation now lives in
 * `:feature-widget`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LegacyWidgetComponentsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `legacy widget receivers keep their manifest identities`() {
        for (receiver in listOf(
            CaptureWidgetReceiver::class.java,
            ClockWidgetReceiver::class.java,
            LedgerWidgetReceiver::class.java,
        )) {
            val info = context.packageManager.getReceiverInfo(ComponentName(context, receiver), 0)
            assertTrue("${receiver.name} must stay exported", info.exported)
        }
    }

    @Test
    fun `legacy widget overlay activities keep their manifest identities`() {
        for (activity in listOf(
            WidgetQuickAddActivity::class.java,
            WidgetViewPickerActivity::class.java,
        )) {
            val info = context.packageManager.getActivityInfo(ComponentName(context, activity), 0)
            assertFalse("${activity.name} must stay internal", info.exported)
            assertTrue(
                "${activity.name} must keep its transparent overlay theme",
                info.themeResource != 0,
            )
        }
    }
}
