package pt.felipe.logbook.ui

import android.graphics.Color as AColor
import android.graphics.drawable.GradientDrawable
import android.util.Base64
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.JsonObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.customFieldsOf
import pt.felipe.logbook.engine.Api
import pt.felipe.logbook.engine.double
import pt.felipe.logbook.engine.list
import pt.felipe.logbook.engine.str

/** Airport coordinates, fetched once per code from the engine's airport database. */
object Airports {
    private val cache = mutableMapOf<String, GeoPoint?>()
    suspend fun point(code: String): GeoPoint? {
        if (code.isBlank()) return null
        if (code in cache) return cache[code]
        val a = runCatching { Store.api().get("/api/airport/$code") }.getOrNull()
        val p = a?.takeIf { it.str("icao").isNotEmpty() || it.double("lat") != 0.0 }?.let { GeoPoint(it.double("lat"), it.double("lon")) }
        cache[code] = p
        return p
    }
}

/** Enroute airports from the custom field of type "enroute", as upstream's getEnroute. */
fun enrouteOf(f: JsonObject): List<String> {
    val field = Store.customFields.value.firstOrNull { it.str("type") == "enroute" } ?: return emptyList()
    return customFieldsOf(f).str(field.str("uuid")).split(Regex("[,;\\s-]+")).map { it.trim().uppercase() }.filter { it.isNotEmpty() }
}

/** Routes as great circles (or the recorded track) with airport markers, on OpenStreetMap. */
@Composable
fun FlightMap(flights: List<JsonObject>, height: Dp? = 320.dp, modifier: Modifier = Modifier.fillMaxWidth()) {
    val ctx = LocalContext.current
    val primary = AColor.parseColor("#1A5FB4")
    remember { Configuration.getInstance().userAgentValue = ctx.packageName }
    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK); setMultiTouchControls(true); minZoomLevel = 2.0
            // Inside a scrolling page, a drag on the map pans the map instead of scrolling the page.
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    val dot = remember {
        val px = (10 * ctx.resources.displayMetrics.density).toInt()
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primary); setStroke(px / 5, AColor.WHITE); setSize(px, px)
        }
    }
    LaunchedEffect(flights) {
        map.overlays.clear()
        val all = mutableListOf<GeoPoint>()
        val marked = mutableSetOf<String>()
        for (f in flights) {
            val track = f.str("track")
            if (track.isNotEmpty()) {
                val pts = runCatching {
                    Api.json.parseToJsonElement(Base64.decode(track, Base64.DEFAULT).decodeToString()).list
                        .map { GeoPoint(it.list[0].toString().toDouble(), it.list[1].toString().toDouble()) }
                }.getOrDefault(emptyList())
                if (pts.size > 1) {
                    map.overlays += Polyline(map).apply { setPoints(pts); outlinePaint.color = primary; outlinePaint.strokeWidth = 4f }
                    all += pts
                }
            }
            val codes = listOf(f.str("departure.place")) + enrouteOf(f) + listOf(f.str("arrival.place"))
            val points = codes.filter { it.isNotBlank() }.mapNotNull { c -> Airports.point(c)?.let { c to it } }
            if (track.isEmpty() && points.size > 1) {
                map.overlays += Polyline(map).apply {
                    setPoints(points.map { it.second }); isGeodesic = true
                    outlinePaint.color = primary; outlinePaint.strokeWidth = 3f
                }
            }
            points.forEach { (code, p) ->
                all += p
                if (marked.add(code)) map.overlays += Marker(map).apply {
                    position = p; title = code
                    icon = dot // a small dot, like the web map, instead of osmdroid's large pin
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
            }
        }
        map.invalidate()
        if (all.size == 1) {
            map.controller.setZoom(9.0); map.controller.setCenter(all[0])
        } else if (all.size > 1) {
            map.post { runCatching { map.zoomToBoundingBox(BoundingBox.fromGeoPoints(all).increaseByScale(1.3f), false) } }
        }
    }
    // osmdroid draws tiles past its own edges while it pans; without the clip they cover the page around it.
    AndroidView({ map }, (if (height != null) modifier.height(height) else modifier).clipToBounds())
}
