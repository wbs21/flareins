package com.rrajath.grove.widget

/**
 * Compatibility shims for Android components that used to live in this package
 * before the widget feature moved to `:feature-widget`.
 *
 * Android identifies an AppWidget by its receiver [android.content.ComponentName]
 * and its `AppWidgetProviderInfo`; launchers keep that identity across app
 * upgrades. Existing home-screen widgets therefore keep pointing at these old
 * class names. They delegate to the feature implementations so updating the app
 * does not make already-placed widgets disappear.
 *
 * New widget declarations also use these names (see `AndroidManifest.xml`), so
 * there is a single canonical component identity rather than duplicate old/new
 * widgets in the launcher's picker.
 */
class CaptureWidgetReceiver : com.rrajath.grove.widgetfeature.widget.CaptureWidgetReceiver()

class ClockWidgetReceiver : com.rrajath.grove.widgetfeature.widget.ClockWidgetReceiver()

class LedgerWidgetReceiver : com.rrajath.grove.widgetfeature.widget.LedgerWidgetReceiver()

/** Old overlay Activity target retained for widget RemoteViews created before the move. */
class WidgetQuickAddActivity : com.rrajath.grove.widgetfeature.widget.WidgetQuickAddActivity()

/** Old overlay Activity target retained for widget RemoteViews created before the move. */
class WidgetViewPickerActivity : com.rrajath.grove.widgetfeature.widget.WidgetViewPickerActivity()

/**
 * Old Glance action callback names are embedded in RemoteViews already placed on
 * a user's home screen; keep the old classes so those taps keep working.
 */
class MarkDoneAction : com.rrajath.grove.widgetfeature.widget.MarkDoneAction()

class LoadMoreAction : com.rrajath.grove.widgetfeature.widget.LoadMoreAction()
