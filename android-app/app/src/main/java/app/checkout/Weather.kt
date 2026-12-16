package app.checkout

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Open-Meteo weather (free, no key). Blocking - call from a background thread. */
object Weather {
    private val WMO = mapOf(
        0 to "clear", 1 to "mainly clear", 2 to "partly cloudy", 3 to "overcast", 45 to "fog", 48 to "fog",
        51 to "light drizzle", 53 to "drizzle", 55 to "heavy drizzle", 61 to "light rain", 63 to "rain", 65 to "heavy rain",
        71 to "light snow", 73 to "snow", 75 to "heavy snow", 80 to "rain showers", 81 to "rain showers", 82 to "violent showers",
        95 to "thunderstorm", 96 to "thunderstorm with hail", 99 to "thunderstorm with hail",
    )

    private data class Place(val lat: Double, val lon: Double, val label: String)

    fun json(context: Context, place: String?): String {
        val p = when {
            place != null -> geocode(place)
            else -> here(context) ?: Store.city.takeIf { it.isNotBlank() }?.let { geocode(it) }
                ?: error("Location is unavailable (no location fix and no home city in settings). Ask the user which city they're in, then call get_weather with place.")
        }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&timezone=auto&forecast_hours=14&forecast_days=2" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,weather_code,uv_index&daily=sunrise,sunset"
        val w = JSONObject(get(url))
        val c = w.getJSONObject("current")
        val h = w.getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val hours = JSONArray()
        for (i in 0 until times.length()) hours.put(JSONObject()
            .put("time", times.getString(i).takeLast(5))
            .put("temp_c", h.getJSONArray("temperature_2m").opt(i))
            .put("feels_c", h.getJSONArray("apparent_temperature").opt(i))
            .put("rain_pct", h.getJSONArray("precipitation_probability").opt(i))
            .put("sky", sky(h.getJSONArray("weather_code").optInt(i)))
            .put("uv", h.getJSONArray("uv_index").opt(i)))
        return JSONObject()
            .put("location", p.label)
            .put("now", JSONObject()
                .put("time", c.optString("time")).put("temp_c", c.opt("temperature_2m")).put("feels_like_c", c.opt("apparent_temperature"))
                .put("humidity_pct", c.opt("relative_humidity_2m")).put("precipitation_mm", c.opt("precipitation"))
                .put("sky", sky(c.optInt("weather_code"))).put("wind_kmh", c.opt("wind_speed_10m")))
            .put("sunrise", w.getJSONObject("daily").getJSONArray("sunrise"))
            .put("sunset", w.getJSONObject("daily").getJSONArray("sunset"))
            .put("next_hours", hours)
            .toString()
    }

    private fun sky(code: Int) = WMO[code] ?: "code $code"

    private fun geocode(name: String): Place {
        val r = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(name, "UTF-8")))
        val p = r.optJSONArray("results")?.optJSONObject(0) ?: error("Couldn't find a place called \"$name\".")
        val label = listOf(p.optString("name"), p.optString("admin1"), p.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        return Place(p.getDouble("latitude"), p.getDouble("longitude"), label)
    }

    private fun here(context: Context): Place? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val recent = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        val loc = if (recent != null && System.currentTimeMillis() - recent.time < 6 * 3600_000L) recent else fresh(lm) ?: recent
        return loc?.let { Place(it.latitude, it.longitude, "your current location") }
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun fresh(lm: LocationManager): Location? {
        if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
        val latch = CountDownLatch(1)
        var result: Location? = null
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, { it.run() }) { result = it; latch.countDown() }
            } else {
                lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, LocationListener { result = it; latch.countDown() }, Looper.getMainLooper())
            }
        }
        latch.await(8, TimeUnit.SECONDS)
        return result
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        try {
            if (c.responseCode !in 200..299) error("Weather service error ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
