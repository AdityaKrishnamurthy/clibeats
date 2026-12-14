package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.clibeats.R

private const val PREVIOUS_COLOUR_WIDTH = 64

/** Stable child IDs preserve the running launcher animation when a lyric or transport update arrives. */
@RequiresApi(Build.VERSION_CODES.S)
internal fun widgetMotionScene(
    content: RemoteViews,
    backdrop: Bitmap,
    previous: Bitmap?,
    songChanged: Boolean,
    generation: Int,
): RemoteViews {
    val pkg = content.`package`
    val scene = RemoteViews(pkg, if (songChanged) R.layout.widget_scene_slide else R.layout.widget_scene_focus)
    val colours =
        if (previous == null) {
            RemoteViews(pkg, R.layout.widget_still_backdrop).apply {
                setImageViewBitmap(R.id.widget_still, backdrop)
            }
        } else {
            val height = (PREVIOUS_COLOUR_WIDTH * previous.height / previous.width).coerceAtLeast(1)
            RemoteViews(pkg, R.layout.widget_colour_flow).apply {
                val outgoing = Bitmap.createScaledBitmap(previous, PREVIOUS_COLOUR_WIDTH, height, true)
                setImageViewBitmap(R.id.widget_drain, outgoing)
                setImageViewBitmap(R.id.widget_fill, backdrop)
            }
        }
    scene.removeAllViews(R.id.widget_colours)
    scene.addStableView(R.id.widget_colours, colours, 0)
    scene.removeAllViews(R.id.widget_foreground)
    content.setViewVisibility(R.id.widget_backdrop, View.GONE)
    scene.addStableView(R.id.widget_foreground, content, 0)
    return RemoteViews(pkg, R.layout.widget_motion_host).apply {
        removeAllViews(R.id.widget_scene)
        addStableView(R.id.widget_scene, scene, generation)
    }
}
