package com.ernesto.mirastreador

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Copia de seguridad completa (rastreadores, historial, zonas, comandos y ajustes) en un JSON. */
object Backup {

    /** Claves que no se escriben en el archivo de copia: contraseñas del usuario. */
    private val SECRET_KEYS = setOf("password", "webPass")

    private fun dump(sp: SharedPreferences): JSONObject {
        val o = JSONObject()
        for ((k, v) in sp.all) {
            if (k in SECRET_KEYS) continue
            val e = JSONObject()
            when (v) {
                is String -> { e.put("t", "s"); e.put("v", v) }
                is Int -> { e.put("t", "i"); e.put("v", v) }
                is Long -> { e.put("t", "l"); e.put("v", v) }
                is Boolean -> { e.put("t", "b"); e.put("v", v) }
                is Float -> { e.put("t", "f"); e.put("v", v.toDouble()) }
                else -> continue
            }
            o.put(k, e)
        }
        return o
    }

    private fun load(sp: SharedPreferences, o: JSONObject) {
        val e = sp.edit().clear()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val x = o.getJSONObject(k)
            when (x.getString("t")) {
                "s" -> e.putString(k, x.getString("v"))
                "i" -> e.putInt(k, x.getInt("v"))
                "l" -> e.putLong(k, x.getLong("v"))
                "b" -> e.putBoolean(k, x.getBoolean("v"))
                "f" -> e.putFloat(k, x.getDouble("v").toFloat())
            }
        }
        e.commit()
    }

    fun export(ctx: Context): String {
        val root = JSONObject()
        root.put("app", "MiRastreador")
        root.put("version", 1)
        root.put("created", System.currentTimeMillis())
        root.put("settings", dump(TrackerStore.appPrefs(ctx)))
        val trackers = JSONObject()
        TrackerStore.ids(ctx).forEach { id ->
            trackers.put(id, dump(ctx.getSharedPreferences(TrackerStore.prefsName(id), Context.MODE_PRIVATE)))
        }
        root.put("trackers", trackers)
        return root.toString()
    }

    /** Sustituye todos los datos por los de la copia. Devuelve cuántos rastreadores trae. */
    fun restore(ctx: Context, json: String): Int {
        val root = JSONObject(json)
        require(root.optString("app") == "MiRastreador") { "No es una copia de Mi Rastreador" }
        val settings = root.getJSONObject("settings")
        val trackers = root.getJSONObject("trackers")

        // Las contraseñas no viajan en la copia: se conservan las de este teléfono.
        val secrets = TrackerStore.ids(ctx).associateWith { id ->
            val sp = ctx.getSharedPreferences(TrackerStore.prefsName(id), Context.MODE_PRIVATE)
            SECRET_KEYS.mapNotNull { k -> sp.getString(k, null)?.let { k to it } }.toMap()
        }

        // Detener tareas y borrar los datos actuales
        TrackerStore.ids(ctx).forEach { id ->
            AutoTrackWorker.cancel(ctx, id)
            VigilanceWorker.stop(ctx, id)
            ctx.getSharedPreferences(TrackerStore.prefsName(id), Context.MODE_PRIVATE).edit().clear().commit()
        }

        load(TrackerStore.appPrefs(ctx), settings)
        val keys = trackers.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val sp = ctx.getSharedPreferences(TrackerStore.prefsName(id), Context.MODE_PRIVATE)
            load(sp, trackers.getJSONObject(id))
            val kept = secrets[id].orEmpty().toMutableMap()
            SECRET_KEYS.forEach { k ->
                if (trackers.getJSONObject(id).has(k)) kept.remove(k)
            }
            if (kept.isNotEmpty()) {
                val e = sp.edit()
                kept.forEach { (k, v) -> e.putString(k, v) }
                e.commit()
            }
        }
        TrackerStore.setFlag(ctx, "workMigrated3")
        WebTrack.clearAllSessions(ctx)
        LiveTrackService.stop(ctx)
        TrackerStore.ids(ctx).forEach {
            TrackerStore.setVigilUntil(ctx, 0L, it)
            TrackerStore.setWebFails(ctx, 0, it)
            TrackerStore.setWebLastError(ctx, "", it)
            TrackerStore.setBatteryLow(ctx, false, it)
        }
        AutoTrackWorker.scheduleAll(ctx)
        WebTrackWorker.scheduleAll(ctx)
        TrackerWidget.updateAll(ctx)
        return trackers.length()
    }
}
