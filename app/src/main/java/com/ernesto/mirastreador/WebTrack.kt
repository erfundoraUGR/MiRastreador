package com.ernesto.mirastreador

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Seguimiento por datos móviles (sin SMS): consulta la misma API que usa el panel
 * web del rastreador (dagps.net). El rastreador ya reporta por GPRS a ese servidor;
 * aquí solo se reproduce, con las credenciales del usuario, lo que hace el navegador.
 *
 * Flujo verificado con una captura real de red (nov 2026):
 *  1. GET /Skins/DefaultIndex/ -> cookie domainIndex=0
 *  2. POST /LoginByUser.aspx?method=loginSystem con domainIndex=0, userName=IMEI y
 *     pwd=clave (12 caracteres en la captura real; se prueban varias variantes).
 *     Responde 200 con ASP.NET_SessionId y el "mds" en el cuerpo.
 *  3. GET /TrackService.aspx?method=getUserAndGpsInfoByIDsUtc con
 *     Cookie: domainIndex=1; ASP.NET_SessionId=... y callback=startTrack.
 */
object WebTrack {
    private const val TAG = "WebTrack"
    private const val BASE = "https://www.dagps.net"
    private const val LOGIN_PAGE = "$BASE/Skins/DefaultIndex/"
    private const val TRACKING_PAGE = "$BASE/user/tracking.html"
    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val TIMEOUT_MS = 10_000

    private class Session {
        val cookies = mutableMapOf<String, String>()
        var mds: String? = null
    }

    private data class HttpResponse(
        val body: String,
        val status: Int,
        val cookies: Map<String, String>,
        val location: String?,
        val finalUrl: String
    )

    private data class LoginResult(val ok: Boolean, val detail: String)
    data class FetchResult(
        val pos: Position?, val diag: String, val status: TrackerStatus? = null,
        val device: DeviceInfo? = null, val raw: String = ""
    )

    /** Error de red (no culpar a la contraseña ni probar 5 variantes). */
    class NetworkException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private val sessionLock = Any()
    private val sessions = mutableMapOf<String, Session>()
    private val pwdVariants = mutableMapOf<String, String>()
    private val mdsRe = Regex("""mds["'=:\s]+([a-zA-Z0-9_-]{16,64})""")

    private fun session(id: String): Session = synchronized(sessionLock) { sessions.getOrPut(id) { Session() } }

    private fun request(
        url: String,
        id: String? = null,
        postBody: String? = null,
        referer: String? = null,
        cookieOverride: String? = null,
        followRedirects: Boolean = true
    ): HttpResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = followRedirects
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.requestMethod = if (postBody != null) "POST" else "GET"
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            if (referer != null) conn.setRequestProperty("Referer", referer)
            if (postBody != null) conn.setRequestProperty("Origin", BASE)
            if (cookieOverride != null) {
                conn.setRequestProperty("Cookie", cookieOverride)
            } else if (id != null) {
                val jar = synchronized(sessionLock) { session(id).cookies.toMap() }
                if (jar.isNotEmpty()) {
                    conn.setRequestProperty(
                        "Cookie",
                        jar.entries.sortedBy { it.key }.joinToString("; ") { "${it.key}=${it.value}" }
                    )
                }
            }
            if (postBody != null) {
                val bytes = postBody.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }

            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""

            // Algunos servidores escriben "set-cookie" en minúsculas: comparar sin distinguir.
            val jar = mutableMapOf<String, String>()
            conn.headerFields.forEach { (key, values) ->
                if (key.equals("Set-Cookie", ignoreCase = true)) {
                    values.forEach { header ->
                        val pair = header.substringBefore(';')
                        val i = pair.indexOf('=')
                        if (i > 0) jar[pair.substring(0, i).trim()] = pair.substring(i + 1).trim()
                    }
                }
            }
            return HttpResponse(body, status, jar, conn.getHeaderField("Location"), conn.url.toString())
        } catch (e: java.io.IOException) {
            throw NetworkException("Sin conexión con el panel: ${e.message}", e)
        } finally {
            conn.disconnect()
        }
    }

    private fun md5(s: String): String {
        val digest = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun pwdCandidates(pass: String): List<Pair<String, String>> = listOf(
        "plano" to pass,
        "md5" to md5(pass),
        "md5x2" to md5(md5(pass)),
        "md5[12]" to md5(pass).take(12),
        "md5x2[12]" to md5(md5(pass)).take(12)
    ).distinctBy { it.second }

    private fun loginWithCandidates(ctx: Context, id: String, user: String, pass: String): LoginResult {
        val preferred = TrackerStore.pwdVariant(ctx, id)
            ?.takeIf { it.isNotBlank() }
            ?: pwdVariants[id]
        var last = LoginResult(false, "")
        val tried = mutableListOf<String>()
        val all = pwdCandidates(pass)
        val preferredEntry = all.firstOrNull { it.first == preferred }
        val candidates = if (preferredEntry != null) listOf(preferredEntry) + all.filter { it.first != preferred } else all
        for ((label, pwd) in candidates) {
            tried += label
            val r = try {
                login(id, user, pwd, label)
            } catch (e: NetworkException) {
                // Un fallo de red no significa que la contraseña sea incorrecta:
                // probar las otras variantes solo generaría retraso y bloqueos.
                return LoginResult(false, e.message ?: "Error de red")
            }
            if (r.ok) {
                pwdVariants[id] = label
                TrackerStore.setPwdVariant(ctx, label, id)
                return r
            }
            last = r
        }
        return LoginResult(false, "${last.detail} (probado: ${tried.joinToString(", ")})")
    }

    private fun clearSession(id: String) = synchronized(sessionLock) { sessions.remove(id) }

    /** Tras restaurar una copia se descartan las cookies y la contraseña aprendida anteriores. */
    fun clearAllSessions(ctx: Context) {
        synchronized(sessionLock) {
            sessions.clear()
            pwdVariants.clear()
        }
        TrackerStore.ids(ctx).forEach { TrackerStore.setPwdVariant(ctx, "", it) }
    }

    private fun login(id: String, user: String, pwd: String, variant: String): LoginResult {
        val s = session(id)
        synchronized(sessionLock) {
            s.cookies.clear()
            s.mds = null
        }

        // La visita inicial deja domainIndex=0. Esa es la única cookie que el navegador
        // envía en el POST; mandar un ASP.NET_SessionId propio impide que el servidor
        // emita la suya y el login se contabiliza como fallido.
        val init = request(LOGIN_PAGE)
        init.cookies.forEach { (k, v) -> synchronized(sessionLock) { s.cookies[k] = v } }
        synchronized(sessionLock) { s.cookies["domainIndex"] = "0" }

        val form = listOf(
            "userName" to user,
            "pwd_" to "",
            "loginType" to "USER",
            "loginUrl" to LOGIN_PAGE,
            "pwd" to pwd,
            "timeZone" to "-4",
            "language" to "en",
            "checkPwd" to "1",
            "x" to "98",
            "y" to "14",
            "monitor" to "0"
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        val res = request(
            "$BASE/LoginByUser.aspx?method=loginSystem",
            postBody = form,
            referer = LOGIN_PAGE,
            cookieOverride = "domainIndex=0", // exactamente lo que envía el navegador
            followRedirects = false // para poder leer Location si el panel responde 302
        )
        res.cookies.forEach { (k, v) -> synchronized(sessionLock) { s.cookies[k] = v } }
        synchronized(sessionLock) { s.cookies["domainIndex"] = "1" }

        val detail = "HTTP ${res.status}; cookies=${s.cookies.keys.sorted()}; cuerpo=${res.body.take(400)}"

        // Si el cuerpo trae un mds válido, el login funcionó: que aparezca la cadena
        // "loginError" en algún script no debe contarlo como fallo.
        val mds = mdsRe.find(res.location ?: "")?.groupValues?.get(1)
            ?: mdsRe.find(res.finalUrl)?.groupValues?.get(1)
            ?: mdsRe.find(res.body)?.groupValues?.get(1)

        if (mds != null) {
            synchronized(sessionLock) { s.mds = mds }
            return LoginResult(true, variant)
        }

        val rejected = res.body.contains("loginError", ignoreCase = true)
        Log.w(TAG, "Login fallido (${if (rejected) "rechazado" else "sin mds"}, pwd=$variant) para $id: $detail")
        clearSession(id)
        return LoginResult(
            false,
            if (rejected) "El panel rechazó el login. $detail"
            else "El login entró pero no devolvió el mds. $detail"
        )
    }

    /** Pide la posición actual al panel. Null si falla o si falta configuración. */
    fun fetch(ctx: Context, id: String): Position? = fetchInternal(ctx, id).pos

    /** Posición y estado del equipo en una sola consulta. */
    fun fetchWithStatus(ctx: Context, id: String): Pair<Position?, TrackerStatus?> {
        val r = fetchInternal(ctx, id)
        return r.pos to r.status
    }

    /** Consulta completa: posición, estado, ficha del equipo y respuesta cruda. */
    fun fetchFull(ctx: Context, id: String): FetchResult = fetchInternal(ctx, id)

    private fun fetchInternal(ctx: Context, id: String): FetchResult = fetchInternal(
        ctx, id, TrackerStore.webUser(ctx, id), TrackerStore.webPass(ctx, id), TrackerStore.webUserId(ctx, id)
    )

    private fun fetchInternal(ctx: Context, id: String, user: String, pass: String, userId: String): FetchResult {
        if (user.isBlank() || pass.isBlank() || userId.isBlank())
            return FetchResult(null, "Faltan datos: completa usuario (IMEI), contraseña y user_id.")

        if (session(id).mds == null) {
            val lr = loginWithCandidates(ctx, id, user, pass)
            if (!lr.ok) return FetchResult(null, lr.detail)
        }

        var lastDiag = ""
        repeat(2) { attempt ->
            val mds = session(id).mds ?: return@repeat
            val timestamp = System.currentTimeMillis().toString()
            val url = "$BASE/TrackService.aspx?method=getUserAndGpsInfoByIDsUtc" +
                "&school_id=$userId&custid=$userId&mapType=GOOGLE&option=en" +
                "&user_id=$userId&callback=startTrack&mds=$mds&t=$timestamp"
            val referer = "$TRACKING_PAGE?school_id=$userId&mapType=GOOGLE&objectid=$userId" +
                "&lang=en&custid=$userId&mds=$mds&loginUrl=$BASE%2F&monitorUrl=$BASE%2F"

            val res = request(url, id = id, referer = referer)
            lastDiag = "HTTP ${res.status}; respuesta=${res.body.take(400)}"

            if (res.body.contains("loginouts", ignoreCase = true) ||
                res.body.contains("logout.aspx", ignoreCase = true)
            ) {
                clearSession(id)
                if (attempt == 0) {
                    val lr = loginWithCandidates(ctx, id, user, pass)
                    if (lr.ok) return@repeat
                    return FetchResult(null, "La sesión caducó y no se pudo renovar: ${lr.detail}")
                }
                return FetchResult(null, "La sesión caducó. $lastDiag")
            }

            val pos = parse(res.body)
            if (pos != null) {
                TrackerStore.setWebRaw(ctx, res.body, id)
                return FetchResult(pos, "", parseStatus(res.body), parseDevice(res.body), res.body)
            }
        }
        Log.w(TAG, "Sin posición web para $id: $lastDiag")
        return FetchResult(null, lastDiag.ifBlank { "El panel no devolvió datos." })
    }

    private fun parse(body: String): Position? {
        val start = body.indexOf('{')
        val end = body.lastIndexOf('}')
        if (start < 0 || end <= start) return null

        return try {
            val obj = JSONObject(body.substring(start, end + 1))
            val key = obj.optJSONObject("key")
            val records = obj.optJSONArray("records") ?: return null
            if (records.length() == 0) return null
            val row = records.opt(0) ?: return null

            fun index(vararg names: String): Int {
                if (key == null || row !is JSONArray) return -1
                for (name in names) {
                    val i = key.optInt(name, -1)
                    if (i in 0 until row.length()) return i
                }
                return -1
            }

            fun value(vararg names: String): Any? {
                if (row is JSONObject) {
                    for (name in names) {
                        val v = row.opt(name)
                        if (v != null && v != JSONObject.NULL) return v
                    }
                    return null
                }
                val i = index(*names)
                return if (i >= 0 && row is JSONArray) row.opt(i) else null
            }

            val lat = value("weidu", "lat", "latitude").toString().toDoubleOrNull() ?: return null
            val lon = value("jingdu", "lon", "lng", "longitude").toString().toDoubleOrNull() ?: return null
            if (lat == 0.0 && lon == 0.0) return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null

            val speed = value("su", "speed", "velocidad").toString().toDoubleOrNull() ?: 0.0
            val rawTime = value("datetime", "heart_time", "time", "fecha")
            val deviceTime = toMillis(rawTime)
            return Position(lat, lon, speed, deviceTime, System.currentTimeMillis())
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo interpretar la respuesta del panel: ${e.message}")
            null
        }
    }

    /**
     * Estado del equipo en la misma fila de la respuesta. Según el firmware los
     * nombres vienen en inglés o en pinyin; se prueban todos y solo se guarda lo
     * que el panel devolvió realmente (nada inventado).
     */
    private fun parseStatus(body: String): TrackerStatus? {
        val start = body.indexOf('{')
        val end = body.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val obj = JSONObject(body.substring(start, end + 1))
            val key = obj.optJSONObject("key")
            val records = obj.optJSONArray("records") ?: return null
            val row = records.opt(0) ?: return null

            fun index(vararg names: String): Int {
                if (key == null || row !is JSONArray) return -1
                for (name in names) {
                    val i = key.optInt(name, -1)
                    if (i in 0 until row.length()) return i
                }
                return -1
            }
            fun value(vararg names: String): Any? {
                if (row is JSONObject) {
                    for (name in names) {
                        val v = row.opt(name)
                        if (v != null && v != JSONObject.NULL) return v
                    }
                    return null
                }
                val i = index(*names)
                return if (i >= 0 && row is JSONArray) row.opt(i) else null
            }

            // Formato real capturado (nov 2026):
            //   electric = 100.0  -> batería
            //   statenumber = "281.040,0,0,,100,0,6,75,...,Parking,0,0"
            //                  [0] tensión informada por el panel, [6] satélites,
            //                  [7] cobertura GSM, y la palabra Parking/Running para ACC.
            val statenumber = value("statenumber", "statenum", "statusnumber")?.toString().orEmpty()
            val parts = statenumber.split(',')
            fun token(i: Int): String? = parts.getOrNull(i)?.trim()?.takeIf { it.isNotBlank() }

            val accRaw = when {
                statenumber.contains("Parking", ignoreCase = true) -> "Apagado"
                statenumber.contains("Running", ignoreCase = true) ||
                    statenumber.contains("Driving", ignoreCase = true) ||
                    statenumber.contains("Moving", ignoreCase = true) -> "Encendido"
                else -> value("acc", "accStatus", "accstate", "ignition", "key", "switch", "kaiguan")
            }

            val s = TrackerStatus(
                battery = TrackerStatus.battery(
                    value("electric", "dianchi", "battery", "bat", "batteryLevel", "electricity")
                ),
                signal = token(7)?.let { "$it%" }
                    ?: TrackerStatus.signal(value("xinhao", "signal", "gsm", "signalLevel", "signalStrength")),
                acc = TrackerStatus.acc(accRaw),
                // Se muestra el valor literal: el panel no indica la unidad.
                voltage = token(0)?.let { "$it (panel)" }
                    ?: TrackerStatus.voltage(value("dianya", "dianyaV", "voltage", "volt", "power", "v")),
                address = TrackerStatus.address(
                    value("dizhi", "address", "addr", "describe", "location", "place", "position")
                ),
                mileage = value("mileage", "licheng", "miles", "totalKm", "odometer")?.toString()?.trim()?.takeIf { it.isNotBlank() },
                accuracy = value("accuracy", "gpsAccuracy", "precision", "jindu")?.toString()?.trim()?.takeIf { it.isNotBlank() },
                positioning = value("positioning", "posMode", "positionMode", "locateMode", "定位模式")?.toString()?.trim()?.takeIf { it.isNotBlank() },
                source = "panel"
            )
            if (s.hasData()) s else null
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo interpretar el estado del panel: ${e.message}")
            null
        }
    }

    /** Campos de la ficha del equipo que realmente devolvió el panel. */
    private fun parseDevice(body: String): DeviceInfo? {
        val start = body.indexOf('{')
        val end = body.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val root = JSONObject(body.substring(start, end + 1))
            val obj = root.optJSONObject("device") ?: root.optJSONObject("info")
                ?: root.optJSONObject("userInfo") ?: root
            val key = root.optJSONObject("key")
            val records = root.optJSONArray("records")
            val row = records?.opt(0)
            val out = JSONObject()

            fun add(name: String, v: Any?) {
                val s = v?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: return
                if (s != "null" && !out.has(name)) out.put(name, s.take(120))
            }
            val deviceNames = listOf(
                "imei", "deviceId", "sim", "iccid", "plateNumber", "plate", "vin", "model",
                "expire_date", "expireDate", "userName", "user_name", "authList", "phone", "contact"
            )
            deviceNames.forEach { name ->
                add(name, obj.opt(name))
                if (key != null && row is JSONArray) {
                    val i = key.optInt(name, -1)
                    if (i in 0 until row.length()) add(name, row.opt(i))
                }
                if (row is JSONObject) add(name, row.opt(name))
            }
            if (out.length() == 0) null else DeviceInfo(out)
        } catch (_: Exception) {
            null
        }
    }

    /** Acepta epoch en ms, epoch en segundos y los formatos de fecha habituales del panel. */
    private fun toMillis(v: Any?): Long {
        if (v == null) return System.currentTimeMillis()
        if (v is Number) {
            val n = v.toLong()
            return if (n in 1L..999_999_999_999L) n * 1000L else n
        }
        val s = v.toString().trim()
        s.toLongOrNull()?.let { n -> return if (n in 1L..999_999_999_999L) n * 1000L else n }
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss", "MM/dd/yyyy HH:mm:ss"
        )
        for (p in patterns) {
            try {
                val f = SimpleDateFormat(p, Locale.US)
                f.timeZone = TimeZone.getTimeZone("UTC")
                f.isLenient = false
                return f.parse(s)?.time ?: continue
            } catch (_: Exception) {
            }
        }
        return System.currentTimeMillis()
    }

    /** Botón "Probar conexión": login + consulta real, con el motivo del fallo. */
    fun test(ctx: Context, id: String): String = test(ctx, id,
        TrackerStore.webUser(ctx, id), TrackerStore.webPass(ctx, id), TrackerStore.webUserId(ctx, id))

    /**
     * Prueba con credenciales todavía no guardadas (las del formulario de Ajustes).
     * No modifica la configuración existente si la prueba falla.
     */
    fun test(ctx: Context, id: String, user: String, pass: String, userId: String): String {
        if (user.isBlank() || pass.isBlank() || userId.isBlank())
            return "Faltan datos: completa usuario (IMEI), contraseña y user_id."

        return try {
            clearSession(id)
            val lr = loginWithCandidates(ctx, id, user, pass)
            if (!lr.ok) return "No se pudo iniciar sesión: ${lr.detail}"

            val r = fetchInternal(ctx, id, user, pass, userId)
            val pos = r.pos
                ?: return "Sesión iniciada, pero no llegó una posición válida: ${r.diag}"
            String.format(
                Locale.US, "Conexión correcta (pwd=%s). Posición: %.5f, %.5f",
                lr.detail, pos.lat, pos.lon
            )
        } catch (e: Exception) {
            "Error de red: ${e.message}"
        }
    }
}
