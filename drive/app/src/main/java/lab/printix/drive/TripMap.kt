package lab.printix.drive

import android.graphics.Color as AColor
import android.graphics.drawable.GradientDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

private fun segColor(p: Pt) = when {
    p.limit == 0 -> AColor.rgb(0x6B, 0x70, 0x84)
    p.kmh > p.limit + TripService.SCORE_TOL -> AColor.rgb(0xE5, 0x48, 0x4D)
    else -> AColor.rgb(0x2E, 0xB8, 0x72)
}

private fun evColor(type: String) = when (type) {
    EvType.SPEED -> AColor.rgb(0xE5, 0x48, 0x4D)
    EvType.BRAKE -> AColor.rgb(0xFF, 0xC2, 0x33)
    EvType.ACCEL -> AColor.rgb(0xFF, 0x8A, 0x3D)
    EvType.TURN -> AColor.rgb(0x4C, 0x9A, 0xFF)
    else -> AColor.rgb(0xB0, 0x6C, 0xFF)
}

/** Карта поездки: трек цветными кусками и точки событий. */
@Composable
fun TripMap(pts: List<Pt>, events: List<Ev>, modifier: Modifier) {
    val c = LocalContext.current
    val map = remember {
        Configuration.getInstance().userAgentValue = c.packageName
        Configuration.getInstance().osmdroidBasePath = c.cacheDir
        Configuration.getInstance().osmdroidTileCache = java.io.File(c.cacheDir, "tiles")
        MapView(c).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            build(this, pts, events)
            @Suppress("ClickableViewAccessibility")
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }
    DisposableEffect(Unit) { map.onResume(); onDispose { map.onPause(); map.onDetach() } }
    AndroidView({ map }, modifier)
}

private fun build(map: MapView, pts: List<Pt>, events: List<Ev>) {
    val density = map.context.resources.displayMetrics.density
    // зоны приватности — серыми кругами
    Prefs.zones.forEach { z ->
        map.overlays.add(Polygon(map).apply {
            points = Polygon.pointsAsCircle(GeoPoint(z.lat, z.lon), z.radius.toDouble())
            fillPaint.color = AColor.argb(40, 150, 150, 160)
            outlinePaint.color = AColor.argb(120, 150, 150, 160)
            outlinePaint.strokeWidth = 2 * density
            infoWindow = null
        })
    }
    // трек: соседние точки одного цвета — одна линия
    var i = 0
    while (i < pts.size - 1) {
        val col = segColor(pts[i])
        val line = Polyline(map).apply {
            outlinePaint.color = col; outlinePaint.strokeWidth = 6 * density
            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
            infoWindow = null
        }
        val g = ArrayList<GeoPoint>()
        g.add(GeoPoint(pts[i].lat, pts[i].lon))
        var j = i + 1
        while (j < pts.size) {
            g.add(GeoPoint(pts[j].lat, pts[j].lon))
            if (segColor(pts[j]) != col) break
            j++
        }
        line.setPoints(g); map.overlays.add(line)
        i = j.coerceAtMost(pts.size - 1).let { if (it == i) i + 1 else it }
    }
    // события
    events.forEach { e ->
        map.overlays.add(Marker(map).apply {
            position = GeoPoint(e.lat, e.lon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(evColor(e.type))
                setStroke((2 * density).toInt(), AColor.WHITE)
                setSize((16 * density).toInt(), (16 * density).toInt())
            }
            title = EvType.title(e.type) + when (e.type) {
                EvType.SPEED -> " +${e.value.toInt()} км/ч"; EvType.PHONE -> ""; else -> " %.2f g".format(e.value)
            }
        })
    }
    if (pts.size >= 2) {
        val box = BoundingBox.fromGeoPoints(pts.map { GeoPoint(it.lat, it.lon) })
        map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box.increaseByScale(1.2f), false) }
    } else if (pts.size == 1) {
        map.controller.setZoom(15.0); map.controller.setCenter(GeoPoint(pts[0].lat, pts[0].lon))
    }
}
