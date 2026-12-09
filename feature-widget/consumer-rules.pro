# Glance's ActionCallbacks (MarkDoneAction, LoadMoreAction) are constructed
# reflectively from the widget's RemoteViews, so R8 must keep their names.
-keep class com.rrajath.grove.widgetfeature.widget.MarkDoneAction { <init>(); }
-keep class com.rrajath.grove.widgetfeature.widget.LoadMoreAction { <init>(); }
