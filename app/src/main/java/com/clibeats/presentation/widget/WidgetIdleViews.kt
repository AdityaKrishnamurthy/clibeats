package com.clibeats.presentation.widget

import android.content.Context
import android.widget.RemoteViews
import com.clibeats.R

/** The empty state a widget shows when nothing is queued or playing. */
internal fun buildIdle(
    context: Context,
    snapshot: WidgetStateSnapshot,
    assets: WidgetVisualAssets,
    colors: WidgetColors,
): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_clibeats_idle)
    views.setImageViewBitmap(R.id.widget_backdrop, assets.backdrop)
    bindGlassLayers(views, snapshot, assets)
    views.setTextColor(R.id.widget_idle_prompt, colors.secondaryText)
    views.setTextColor(R.id.widget_idle_hint, colors.primaryText)
    bindResume(context, views, snapshot)
    views.setOnClickPendingIntent(R.id.widget_root, WidgetActions.openApp(context, openPlayer = false))
    return views
}
