package pt.felipe.logbook.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/**
 * Track points (lat, lon) from a GPX or KML file, as upstream's
 * FlightRecordAttachment/helpers.jsx extracts them: KML gx:Track first, a
 * FlightRadar24 export without its duplicate "Trail" folder, else every
 * coordinate in order.
 */
fun parseTrack(text: String, fileName: String): List<Pair<Double, Double>> {
    val kml = fileName.lowercase().endsWith(".kml")
    val p = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
    p.setInput(StringReader(text.removePrefix("﻿")))
    val gx = mutableListOf<Pair<Double, Double>>()
    val other = mutableListOf<Pair<Double, Double>>()
    val folders = ArrayDeque<String?>()
    var tag = ""
    var pendingFolderName = false
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        when (p.eventType) {
            XmlPullParser.START_TAG -> {
                tag = p.name
                when {
                    tag == "Folder" -> { folders.addLast(null); pendingFolderName = true }
                    !kml && (tag == "trkpt" || tag == "rtept" || tag == "wpt") -> {
                        val lat = p.getAttributeValue(null, "lat")?.toDoubleOrNull()
                        val lon = p.getAttributeValue(null, "lon")?.toDoubleOrNull()
                        if (lat != null && lon != null) other += lat to lon
                    }
                }
            }
            XmlPullParser.END_TAG -> {
                if (p.name == "Folder") folders.removeLastOrNull()
                tag = ""
            }
            XmlPullParser.TEXT -> {
                val t = p.text.trim()
                if (t.isEmpty()) continue
                if (tag == "name" && pendingFolderName && folders.isNotEmpty()) {
                    folders[folders.lastIndex] = t; pendingFolderName = false
                }
                if (!kml) continue
                if ("Trail" in folders) continue
                when (tag) {
                    "gx:coord" -> t.split(' ').let { if (it.size >= 2) gx += it[1].toDouble() to it[0].toDouble() }
                    "coordinates" -> t.split(Regex("\\s+")).forEach { c ->
                        val v = c.split(',')
                        if (v.size >= 2) runCatching { other += v[1].toDouble() to v[0].toDouble() }
                    }
                }
            }
        }
    }
    return gx.ifEmpty { other }
}
