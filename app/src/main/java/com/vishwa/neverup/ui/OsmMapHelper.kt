package com.vishwa.neverup.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.vishwa.neverup.R
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay

data class OsmMapHolder(
    val container: FrameLayout,
    val mapView: MapView
)

/** Builds an OSM MapView inside a scroll-safe container with required OSM attribution. */
object OsmMapHelper {

    fun createMap(context: Context): OsmMapHolder {
        val mapView = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
            overlays.add(CopyrightOverlay(context))
        }

        val container = object : FrameLayout(context) {
            override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
                parent?.requestDisallowInterceptTouchEvent(true)
                return false
            }
        }
        container.addView(
            mapView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val attributionBadge = TextView(context).apply {
            text = context.getString(R.string.osm_attribution)
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B30B0E11"))
            val padH = UiHelpers.dp(context, 8)
            val padV = UiHelpers.dp(context, 4)
            setPadding(padH, padV, padH, padV)
        }
        val badgeParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            val m = UiHelpers.dp(context, 6)
            setMargins(m, m, m, m)
        }
        container.addView(attributionBadge, badgeParams)

        return OsmMapHolder(container, mapView)
    }
}
