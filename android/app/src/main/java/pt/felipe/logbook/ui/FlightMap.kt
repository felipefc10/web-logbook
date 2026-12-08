package pt.felipe.logbook.ui

import android.graphics.Color as AColor
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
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
import kotlin.math.ln
import kotlinx.serialization.json.JsonObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.TileSystem
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.customFieldsOf
import pt.felipe.logbook.engine.Api
import pt.felipe.logbook.engine.double
import pt.felipe.logbook.engine.list
import pt.felipe.logbook.engine.str

/** An airport's position and its map label: ICAO, or ICAO/IATA when both exist, as the web map. */
data class AirportPoint(val point: GeoPoint, val label: String)

/** Airport coordinates, fetched once per code from the engine's airport database. */
object Airports {
    private val cache = mutableMapOf<String, AirportPoint?>()
    private var version = 0
    suspend fun point(code: String): AirportPoint? {
        if (code.isBlank()) return null
        // The airport database was rebuilt: look every code up again.
        val current = Store.airportsVersion.value
        if (current != version) { cache.clear(); version = current }
        if (code in cache) return cache[code]
        val a = runCatching { Store.api().get("/api/airport/$code") }.getOrNull()
        val p = a?.takeIf { it.str("icao").isNotEmpty() || it.double("lat") != 0.0 }?.let {
            val icao = it.str("icao").ifEmpty { code }
            val iata = it.str("iata")
            AirportPoint(GeoPoint(it.double("lat"), it.double("lon")), if (iata.isNotEmpty() && iata != icao) "$icao/$iata" else icao)
        }
        cache[code] = p
        return p
    }
}

/** The airport dot with its code on the right, outlined in white so it reads on any tile. */
private fun Marker.labelledDot(ctx: Context, code: String, color: Int) {
    val d = ctx.resources.displayMetrics.density
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; typeface = Typeface.DEFAULT_BOLD }
    val r = 6 * d
    val textW = paint.measureText(code)
    val h = maxOf(2 * r, paint.fontSpacing).toInt() + 2
    val x = 2 * r + 4 * d // where the text starts
    val w = (x + textW + 2 * d).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cy = h / 2f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.color = AColor.WHITE; c.drawCircle(r, cy, r, fill)
    fill.color = color; c.drawCircle(r, cy, r * 0.8f, fill)
    val y = cy - (paint.ascent() + paint.descent()) / 2
    paint.style = Paint.Style.STROKE; paint.strokeWidth = 3 * d; paint.color = AColor.WHITE
    c.drawText(code, x, y, paint)
    paint.style = Paint.Style.FILL; paint.color = AColor.parseColor("#222222")
    c.drawText(code, x, y, paint)
    icon = BitmapDrawable(ctx.resources, bmp)
    setAnchor(r / w, 0.5f) // the dot's centre sits on the airport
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
            isVerticalMapRepetitionEnabled = false // one world from pole to pole, not a column of them
            // Inside a scrolling page, a drag on the map pans the map instead of scrolling the page.
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    val airportsVersion by Store.airportsVersion.collectAsState()
    LaunchedEffect(flights, airportsVersion) {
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
            val points = codes.filter { it.isNotBlank() }.mapNotNull { c -> Airports.point(c) }
            if (track.isEmpty() && points.size > 1) {
                map.overlays += Polyline(map).apply {
                    setPoints(points.map { it.point }); isGeodesic = true
                    outlinePaint.color = primary; outlinePaint.strokeWidth = 3f
                }
            }
            points.forEach { (p, label) ->
                all += p
                if (marked.add(label)) map.overlays += Marker(map).apply {
                    position = p; title = label
                    // A small dot with the code beside it, like the web map, instead of osmdroid's large pin.
                    labelledDot(ctx, label, primary)
                }
            }
        }
        map.invalidate()
        if (all.isEmpty()) {
            // No flights: the world zoomed so it fills the map's height (about 70N to 40S on the Fold,
            // centred on 17N) instead of a small band with blank space; it repeats sideways.
            map.post {
                val world = map.height / 0.476
                map.controller.setZoom(maxOf(map.minZoomLevel, ln(world / TileSystem.getTileSize()) / ln(2.0)))
                map.controller.setCenter(GeoPoint(17.0, 0.0))
            }
        } else if (all.size == 1) {
            map.controller.setZoom(9.0); map.controller.setCenter(all[0])
        } else if (all.size > 1) {
            // Labels stand to the right of the dots: give the box room on the east side for them.
            val b = BoundingBox.fromGeoPoints(all).increaseByScale(1.3f)
            val box = BoundingBox(b.latNorth, minOf(180.0, b.lonEast + b.longitudeSpan * 0.15), b.latSouth, b.lonWest)
            map.post { runCatching { map.zoomToBoundingBox(box, false) } }
        }
    }
    // osmdroid draws tiles past its own edges while it pans; without the clip they cover the page around it.
    AndroidView({ map }, (if (height != null) modifier.height(height) else modifier).clipToBounds())
}
