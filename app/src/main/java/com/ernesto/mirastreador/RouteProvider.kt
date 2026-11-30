package com.ernesto.mirastreador

import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Ruta por carretera con servidores públicos de OSRM (OpenStreetMap).
 * No hay servidor propio ni clave de API. Si los dos servidores no responden,
 * el llamador dibuja una línea directa para no dejar al usuario sin referencia.
 */
object RouteProvider {
    data class Route(val points: List<GeoPoint>, val distanceM: Double, val durationS: Double)

    private val ENDPOINTS = listOf(
        "https://router.project-osrm.org/route/v1/driving/",
        "https://routing.openstreetmap.de/routed-car/route/v1/driving/"
    )

    fun fetch(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route? {
        val coords = String.format(
            Locale.US, "%.6f,%.6f;%.6f,%.6f",
            fromLon, fromLat, toLon, toLat
        )
        for (base in ENDPOINTS) {
            val route = tryEndpoint(base + coords + "?overview=simplified&geometries=geojson&steps=false")
            if (route != null) return route
        }
        return null
    }

    private fun tryEndpoint(url: String): Route? {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.connectTimeout = 12_000
            c.readTimeout = 12_000
            c.setRequestProperty("User-Agent", "MiRastreador/3.0 (Android)")
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode !in 200..299) return null
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return null
            val coordinates = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
            val points = ArrayList<GeoPoint>(coordinates.length())
            for (i in 0 until coordinates.length()) {
                val pair = coordinates.optJSONArray(i) ?: continue
                val lon = pair.optDouble(0, Double.NaN)
                val lat = pair.optDouble(1, Double.NaN)
                if (!lon.isNaN() && !lat.isNaN()) points.add(GeoPoint(lat, lon))
            }
            if (points.size < 2) return null
            Route(points, route.optDouble("distance", 0.0), route.optDouble("duration", 0.0))
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
