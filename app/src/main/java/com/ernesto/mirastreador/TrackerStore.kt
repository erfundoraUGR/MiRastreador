package com.ernesto.mirastreador

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Zona segura: centro y radio en metros. */
data class Fence(val lat: Double, val lon: Double, val radius: Int, val name: String = "")

data class TrackerInfo(val id: String, val name: String, val phone: String)

/**
 * Configuración e historial, guardados solo en el teléfono.
 *
 * Cada rastreador tiene su propio archivo de preferencias. El primero ("t1")
 * usa el archivo de las versiones anteriores, así no se pierde nada al actualizar.
 * Casi todas las funciones aceptan el id del rastreador; si se omite, se usa el actual.
 */
object TrackerStore {
    private const val MAX_HISTORY = 2000
    const val ACTION_UPDATE = "com.ernesto.mirastreador.UPDATE"
    const val LEGACY_ID = "t1"

    fun appPrefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
    fun prefsName(id: String): String = if (id == LEGACY_ID) "tracker" else "tracker_$id"
    private fun p(ctx: Context, id: String): SharedPreferences =
        ctx.getSharedPreferences(prefsName(id), Context.MODE_PRIVATE)

    // ---------- Lista de rastreadores ----------

    fun ids(ctx: Context): List<String> {
        val raw = appPrefs(ctx).getString("ids", null)
        if (raw.isNullOrBlank()) {
            appPrefs(ctx).edit().putString("ids", LEGACY_ID).apply()
            return listOf(LEGACY_ID)
        }
        return raw.split(",").filter { it.isNotBlank() }
    }

    fun currentId(ctx: Context): String {
        val ids = ids(ctx)
        val c = appPrefs(ctx).getString("current", null)
        return if (c != null && c in ids) c else ids.first()
    }

    fun setCurrent(ctx: Context, id: String) {
        if (id in ids(ctx)) appPrefs(ctx).edit().putString("current", id).apply()
    }

    fun addTracker(ctx: Context): String {
        val list = ids(ctx)
        val id = "t" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        appPrefs(ctx).edit().putString("ids", (list + id).joinToString(",")).putString("current", id).apply()
        p(ctx, id).edit().putString("name", "Vehículo ${list.size + 1}").apply()
        return id
    }

    fun removeTracker(ctx: Context, id: String) {
        val list = ids(ctx)
        if (list.size <= 1 || id !in list) return
        p(ctx, id).edit().clear().apply()
        val rest = list - id
        appPrefs(ctx).edit().putString("ids", rest.joinToString(",")).putString("current", rest.first()).apply()
    }

    fun all(ctx: Context): List<TrackerInfo> = ids(ctx).map { TrackerInfo(it, name(ctx, it), phone(ctx, it)) }

    fun findByPhone(ctx: Context, number: String?): String? =
        ids(ctx).firstOrNull { SmsParser.sameNumber(number, phone(ctx, it)) }

    // ---------- Datos del rastreador ----------

    fun phone(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("phone", "") ?: ""
    fun password(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("password", "123456") ?: "123456"
    fun name(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("name", "Mi vehículo") ?: "Mi vehículo"

    fun saveConfig(ctx: Context, name: String, phone: String, password: String, id: String = currentId(ctx)) {
        p(ctx, id).edit()
            .putString("name", name.trim().ifBlank { "Mi vehículo" })
            .putString("phone", phone.trim())
            .putString("password", password.trim().ifBlank { "123456" })
            .apply()
    }

    /** Sustituye {p} por la contraseña del rastreador. */
    fun fillCommand(ctx: Context, template: String, id: String = currentId(ctx)): String =
        template.replace("{p}", password(ctx, id))

    // ---------- Comandos editables (comunes a todos los rastreadores) ----------

    fun commandTemplate(ctx: Context, cmd: String): String? =
        appPrefs(ctx).getString("cmd_$cmd", null) ?: p(ctx, LEGACY_ID).getString("cmd_$cmd", null)

    fun setCommandTemplate(ctx: Context, cmd: String, template: String?) {
        val e = appPrefs(ctx).edit()
        if (template.isNullOrBlank()) e.remove("cmd_$cmd") else e.putString("cmd_$cmd", template.trim())
        e.apply()
        p(ctx, LEGACY_ID).edit().remove("cmd_$cmd").apply()
    }

    /** Historial de comandos enviados (texto y hora), para correlacionar la respuesta. */
    private fun pairsJson(items: List<Pair<String, Long>>): JSONArray {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("t", it.first).put("a", it.second)) }
        return arr
    }

    fun addCommand(ctx: Context, text: String, id: String = currentId(ctx)) {
        val arr = pairsJson(commandHistory(ctx, id))
        arr.put(JSONObject().put("t", text).put("a", System.currentTimeMillis()))
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }.takeLast(30)
        val out = JSONArray()
        items.forEach { out.put(it) }
        p(ctx, id).edit().putString("cmdHistory", out.toString()).apply()
    }

    fun commandHistory(ctx: Context, id: String = currentId(ctx)): List<Pair<String, Long>> =
        try {
            val arr = JSONArray(p(ctx, id).getString("cmdHistory", "[]") ?: "[]")
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                o.getString("t") to o.getLong("a")
            }
        } catch (_: Exception) { emptyList() }

    // ---------- Ajustes generales ----------

    fun lockOn(ctx: Context): Boolean = appPrefs(ctx).getBoolean("lockOn", false)
    fun setLockOn(ctx: Context, v: Boolean) = appPrefs(ctx).edit().putBoolean("lockOn", v).apply()

    fun offlineOn(ctx: Context): Boolean = appPrefs(ctx).getBoolean("offlineOn", false)
    fun setOfflineOn(ctx: Context, v: Boolean) = appPrefs(ctx).edit().putBoolean("offlineOn", v).apply()
    fun offlineFile(ctx: Context): String? = appPrefs(ctx).getString("offlineFile", null)
    fun setOfflineFile(ctx: Context, path: String?) = appPrefs(ctx).edit().putString("offlineFile", path).apply()

    fun flag(ctx: Context, key: String): Boolean = appPrefs(ctx).getBoolean(key, false)
    fun setFlag(ctx: Context, key: String) = appPrefs(ctx).edit().putBoolean(key, true).apply()

    // ---------- Seguimiento automático ----------

    fun autoMinutes(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("autoMinutes", 0)
    fun setAutoMinutes(ctx: Context, m: Int, id: String = currentId(ctx)) = p(ctx, id).edit().putInt("autoMinutes", m).apply()

    /** Horario del seguimiento (horas 0–23). -1 = todo el día. */
    fun windowStart(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("winStart", -1)
    fun windowEnd(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("winEnd", -1)
    fun setWindow(ctx: Context, start: Int, end: Int, id: String = currentId(ctx)) =
        p(ctx, id).edit().putInt("winStart", start).putInt("winEnd", end).apply()

    fun misses(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("misses", 0)
    fun setMisses(ctx: Context, v: Int, id: String = currentId(ctx)) = p(ctx, id).edit().putInt("misses", v).apply()
    fun autoPaused(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("autoPaused", false)
    fun setAutoPaused(ctx: Context, v: Boolean, id: String = currentId(ctx)) = p(ctx, id).edit().putBoolean("autoPaused", v).apply()

    // ---------- Modo vigilancia ----------

    fun vigilOn(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("vigilOn", true)
    fun vigilInterval(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("vigilInterval", 2)
    fun vigilDuration(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("vigilDuration", 20)
    fun setVigil(ctx: Context, on: Boolean, interval: Int, duration: Int, id: String = currentId(ctx)) =
        p(ctx, id).edit().putBoolean("vigilOn", on).putInt("vigilInterval", interval).putInt("vigilDuration", duration).apply()
    fun vigilUntil(ctx: Context, id: String = currentId(ctx)): Long = p(ctx, id).getLong("vigilUntil", 0L)
    fun setVigilUntil(ctx: Context, t: Long, id: String = currentId(ctx)) = p(ctx, id).edit().putLong("vigilUntil", t).apply()

    // ---------- Alertas ----------

    fun speedLimit(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("speedLimit", 0)
    fun setSpeedLimit(ctx: Context, v: Int, id: String = currentId(ctx)) = p(ctx, id).edit().putInt("speedLimit", v).apply()

    /** Compatible con la zona única de versiones anteriores. */
    fun fence(ctx: Context, id: String = currentId(ctx)): Fence? = fences(ctx, id).firstOrNull()

    fun fences(ctx: Context, id: String = currentId(ctx)): List<Fence> {
        val sp = p(ctx, id)
        val raw = sp.getString("fences", null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                return (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    Fence(o.getDouble("lat"), o.getDouble("lon"), o.getInt("r"), o.optString("n", ""))
                }
            } catch (_: Exception) {
            }
        }
        if (!sp.getBoolean("fenceOn", false)) return emptyList()
        return listOf(
            Fence(
                Double.fromBits(sp.getLong("fenceLatBits", 0L)),
                Double.fromBits(sp.getLong("fenceLonBits", 0L)),
                sp.getInt("fenceRadius", 500)
            )
        )
    }

    fun setFence(ctx: Context, f: Fence?, id: String = currentId(ctx)) = setFences(ctx, if (f == null) emptyList() else listOf(f), id)

    fun setFences(ctx: Context, list: List<Fence>, id: String = currentId(ctx)) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("lat", it.lat).put("lon", it.lon).put("r", it.radius).put("n", it.name)) }
        p(ctx, id).edit()
            .putString("fences", arr.toString())
            .putBoolean("fenceOn", list.isNotEmpty())
            .apply()
        if (list.isEmpty()) setFenceOutside(ctx, false, id)
        setFenceStateKey(ctx, "", id)
    }

    fun fenceOutside(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("fenceOutside", false)
    fun setFenceOutside(ctx: Context, v: Boolean, id: String = currentId(ctx)) = p(ctx, id).edit().putBoolean("fenceOutside", v).apply()

    /** Estado de cada geocerca ('1' fuera, '0' dentro), para avisar solo en los cambios. */
    fun fenceStateKey(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("fenceState", "") ?: ""
    fun setFenceStateKey(ctx: Context, key: String, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("fenceState", key).apply()
    fun setFenceState(ctx: Context, index: Int, outside: Boolean, id: String = currentId(ctx)) {
        val chars = fenceStateKey(ctx, id).padEnd(index + 1, '0').toCharArray()
        chars[index] = if (outside) '1' else '0'
        setFenceStateKey(ctx, String(chars), id)
    }

    /** Historial local de entradas/salidas de geocercas. */
    fun addFenceEvent(ctx: Context, text: String, at: Long = System.currentTimeMillis(), id: String = currentId(ctx)) {
        val arr = pairsJson(fenceEvents(ctx, id))
        arr.put(JSONObject().put("t", text).put("a", at))
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }.takeLast(50)
        val out = JSONArray()
        items.forEach { out.put(it) }
        p(ctx, id).edit().putString("fenceEvents", out.toString()).apply()
    }

    /** Registro consultable de alarmas (SMS y panel web). */
    fun addAlarm(ctx: Context, kind: String, at: Long = System.currentTimeMillis(), id: String = currentId(ctx)) {
        val arr = pairsJson(alarms(ctx, id))
        arr.put(JSONObject().put("t", kind.take(80)).put("a", at))
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }.takeLast(200)
        val out = JSONArray()
        items.forEach { out.put(it) }
        p(ctx, id).edit().putString("alarms", out.toString()).apply()
    }

    fun alarms(ctx: Context, id: String = currentId(ctx)): List<Pair<String, Long>> =
        try {
            val arr = JSONArray(p(ctx, id).getString("alarms", "[]") ?: "[]")
            (0 until arr.length()).map { val o = arr.getJSONObject(it); o.getString("t") to o.getLong("a") }
        } catch (_: Exception) { emptyList() }

    fun clearAlarms(ctx: Context, id: String = currentId(ctx)) = p(ctx, id).edit().remove("alarms").apply()

    fun fenceEvents(ctx: Context, id: String = currentId(ctx)): List<Pair<String, Long>> =
        try {
            val arr = JSONArray(p(ctx, id).getString("fenceEvents", "[]") ?: "[]")
            (0 until arr.length()).map { val o = arr.getJSONObject(it); o.getString("t") to o.getLong("a") }
        } catch (_: Exception) { emptyList() }

    fun batteryMin(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("batteryMin", 0)
    fun setBatteryMin(ctx: Context, v: Int, id: String = currentId(ctx)) = p(ctx, id).edit().putInt("batteryMin", v).apply()
    fun batteryLow(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("batteryLow", false)
    fun setBatteryLow(ctx: Context, v: Boolean, id: String = currentId(ctx)) = p(ctx, id).edit().putBoolean("batteryLow", v).apply()
    fun lastAcc(ctx: Context, id: String = currentId(ctx)): String? = p(ctx, id).getString("lastAcc", null)
    fun setLastAcc(ctx: Context, v: String, id: String = currentId(ctx)) = p(ctx, id).edit().putString("lastAcc", v).apply()

    // ---------- Saldo de la SIM del rastreador ----------

    fun balance(ctx: Context, id: String = currentId(ctx)): Double? =
        p(ctx, id).getString("balance", null)?.toDoubleOrNull()
    fun balanceAt(ctx: Context, id: String = currentId(ctx)): Long = p(ctx, id).getLong("balanceAt", 0L)
    fun setBalance(ctx: Context, v: Double, at: Long, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("balance", v.toString()).putLong("balanceAt", at).apply()
    fun balanceMin(ctx: Context, id: String = currentId(ctx)): Double =
        p(ctx, id).getString("balanceMin", null)?.toDoubleOrNull() ?: 0.0
    fun setBalanceMin(ctx: Context, v: Double, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("balanceMin", v.toString()).apply()

    // ---------- Seguimiento web (sin SMS, vía la cuenta del panel del rastreador) ----------

    fun webOn(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("webOn", false)
    fun webLiveOn(ctx: Context, id: String = currentId(ctx)): Boolean = p(ctx, id).getBoolean("webLive", false)
    fun setWebLive(ctx: Context, v: Boolean, id: String = currentId(ctx)) =
        p(ctx, id).edit().putBoolean("webLive", v).apply()

    /** Última respuesta cruda del panel: sirve para diagnosticar los campos de estado. */
    fun setWebRaw(ctx: Context, body: String, id: String = currentId(ctx)) {
        val value = body.take(20_000)
        if (p(ctx, id).getString("webRaw", null) != value)
            p(ctx, id).edit().putString("webRaw", value).apply()
    }
    fun webRaw(ctx: Context, id: String = currentId(ctx)): String? = p(ctx, id).getString("webRaw", null)

    /** Icono elegido para el vehículo en el mapa: car, moto o bike. */
    fun vehicleIcon(ctx: Context, id: String = currentId(ctx)): String =
        p(ctx, id).getString("vehicleIcon", "car") ?: "car"
    fun setVehicleIcon(ctx: Context, icon: String, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("vehicleIcon", icon).apply()
    fun webUser(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("webUser", "") ?: ""
    fun webPass(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("webPass", "") ?: ""
    fun webUserId(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("webUserId", "") ?: ""

    /** Formato de contraseña que aceptó el panel, para no probar las 5 variantes al reiniciar. */
    fun pwdVariant(ctx: Context, id: String = currentId(ctx)): String? = p(ctx, id).getString("pwdVariant", null)
    fun setPwdVariant(ctx: Context, v: String, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("pwdVariant", v).apply()

    /** Fallos consecutivos de sondeo, para aplicar backoff sin matar el bucle en vivo. */
    fun webFails(ctx: Context, id: String = currentId(ctx)): Int = p(ctx, id).getInt("webFails", 0)
    fun setWebFails(ctx: Context, v: Int, id: String = currentId(ctx)) = p(ctx, id).edit().putInt("webFails", v).apply()
    fun webLastError(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("webError", "") ?: ""
    fun setWebLastError(ctx: Context, v: String, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("webError", v.take(160)).apply()

    /** Datos del equipo leídos de la respuesta del panel. */
    fun setDeviceInfo(ctx: Context, info: DeviceInfo, id: String = currentId(ctx)) {
        val e = p(ctx, id).edit()
        if (p(ctx, id).getString("deviceInfo", null) != info.json.toString()) {
            e.putString("deviceInfo", info.json.toString())
        }
        e.apply()
    }
    fun deviceInfo(ctx: Context, id: String = currentId(ctx)): DeviceInfo? =
        p(ctx, id).getString("deviceInfo", null)?.let { DeviceInfo(JSONObject(it)) }

    fun setWebConfig(
        ctx: Context, on: Boolean, user: String, pass: String, userId: String,
        id: String = currentId(ctx)
    ) {
        val e = p(ctx, id).edit()
            .putBoolean("webOn", on)
            .putString("webUser", user.trim())
            .putString("webPass", pass.trim())
            .putString("webUserId", userId.trim())
        if (!on) e.putBoolean("webLive", false) // apagar el panel apaga también el modo en vivo
        e.apply()
    }

    // ---------- Estado del equipo (batería, señal, ACC, tensión, dirección) ----------

    fun setStatus(ctx: Context, s: TrackerStatus, id: String = currentId(ctx)) {
        val sp = p(ctx, id)
        val e = sp.edit()
        if (sp.getString("stBattery", null) != s.battery) e.putString("stBattery", s.battery)
        if (sp.getString("stSignal", null) != s.signal) e.putString("stSignal", s.signal)
        if (sp.getString("stAcc", null) != s.acc) e.putString("stAcc", s.acc)
        if (sp.getString("stVoltage", null) != s.voltage) e.putString("stVoltage", s.voltage)
        if (sp.getString("stAddress", null) != s.address) e.putString("stAddress", s.address)
        if (sp.getString("stMileage", null) != s.mileage) e.putString("stMileage", s.mileage)
        if (sp.getString("stAccuracy", null) != s.accuracy) e.putString("stAccuracy", s.accuracy)
        if (sp.getString("stPositioning", null) != s.positioning) e.putString("stPositioning", s.positioning)
        if (sp.getString("stSource", "") != s.source) e.putString("stSource", s.source)
        e.putLong("stAt", s.at)
        e.apply()
    }

    fun status(ctx: Context, id: String = currentId(ctx)): TrackerStatus? {
        val sp = p(ctx, id)
        val at = sp.getLong("stAt", 0L)
        if (at == 0L) return null
        return TrackerStatus(
            battery = sp.getString("stBattery", null),
            signal = sp.getString("stSignal", null),
            acc = sp.getString("stAcc", null),
            voltage = sp.getString("stVoltage", null),
            address = sp.getString("stAddress", null),
            mileage = sp.getString("stMileage", null),
            accuracy = sp.getString("stAccuracy", null),
            positioning = sp.getString("stPositioning", null),
            source = sp.getString("stSource", "") ?: "",
            at = at
        )
    }

    // ---------- Solicitudes y respuestas ----------

    fun lastRequestAt(ctx: Context, id: String = currentId(ctx)): Long = p(ctx, id).getLong("lastRequestAt", 0L)
    fun setLastRequestAt(ctx: Context, t: Long, id: String = currentId(ctx)) = p(ctx, id).edit().putLong("lastRequestAt", t).apply()
    fun smsError(ctx: Context, id: String = currentId(ctx)): String = p(ctx, id).getString("smsError", "") ?: ""
    fun setSmsError(ctx: Context, v: String, id: String = currentId(ctx)) =
        p(ctx, id).edit().putString("smsError", v.take(120)).apply()

    fun setLastReply(ctx: Context, body: String, at: Long, id: String = currentId(ctx)) {
        p(ctx, id).edit().putString("lastReply", body).putLong("lastReplyAt", at).apply()
    }

    fun lastReply(ctx: Context, id: String = currentId(ctx)): Pair<String, Long>? {
        val sp = p(ctx, id)
        val body = sp.getString("lastReply", null) ?: return null
        return body to sp.getLong("lastReplyAt", 0L)
    }

    // ---------- Historial ----------

    /** Caché en memoria: evita reparsar hasta 2.000 posiciones en el ticker de 5 s. */
    private val cache = mutableMapOf<String, Pair<String?, List<Position>>>()

    fun history(ctx: Context, id: String = currentId(ctx)): List<Position> {
        val raw = p(ctx, id).getString("history", null)
        val cached = cache[id]
        if (cached != null && cached.first == raw) return cached.second
        val list = try {
            val arr = JSONArray(raw ?: "[]")
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Position(
                    o.getDouble("lat"), o.getDouble("lon"), o.optDouble("spd", 0.0),
                    o.getLong("dt"), o.getLong("rx")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
        cache[id] = raw to list
        return list
    }

 fun add(ctx: Context, pos: Position, id: String = currentId(ctx)) {
        val list = history(ctx, id).toMutableList()
        // El rastreador a veces repite la misma posición: no se duplica
        if (list.any { it.deviceTime == pos.deviceTime && it.lat == pos.lat && it.lon == pos.lon }) return
        list.add(pos)
        list.sortBy { it.deviceTime }
        while (list.size > MAX_HISTORY) list.removeAt(0)
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("lat", it.lat); put("lon", it.lon); put("spd", it.speedKmh)
                put("dt", it.deviceTime); put("rx", it.receivedAt)
            })
        }
        val raw = arr.toString()
        p(ctx, id).edit().putString("history", raw).apply()
        cache[id] = raw to list
    }

    fun clearHistory(ctx: Context, id: String = currentId(ctx)) {
        p(ctx, id).edit().remove("history").apply()
        cache.remove(id)
    }

    /** Dirección geocodificada, cacheada por coordenadas redondeadas (4 decimales). */
    private val geocodeCache = mutableMapOf<String, String>()

    fun cachedAddress(lat: Double, lon: Double): String? =
        geocodeCache["%.4f,%.4f".format(Locale.US, lat, lon)]

    fun cacheAddress(lat: Double, lon: Double, address: String) {
        val key = "%.4f,%.4f".format(Locale.US, lat, lon)
        if (geocodeCache.size > 200) geocodeCache.clear()
        geocodeCache[key] = address
    }
}
