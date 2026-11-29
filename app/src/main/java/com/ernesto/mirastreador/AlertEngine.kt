package com.ernesto.mirastreador

import android.content.Context
import java.util.Locale

/**
 * Reglas de alerta compartidas por los SMS y el panel web: zona segura, exceso
 * de velocidad, batería baja y cambio de contacto (ACC). Así las alarmas siguen
 * funcionando aunque el usuario no tenga permiso de SMS.
 *
 * Solo notifica cuando el estado cambia o cuando salta un umbral, para no
 * llenar la barra de notificaciones en cada sondeo.
 */
object AlertEngine {

    /** Registro local de alarmas (incluidas las de firmware con código numérico). */
    fun log(ctx: Context, id: String, kind: String, at: Long = System.currentTimeMillis()) {
        TrackerStore.addAlarm(ctx, kind, at, id)
    }

    /** Evalúa una posición/estado recién llegado. Devuelve true si sonó una alarma. */
    fun evaluate(
        ctx: Context,
        id: String,
        pos: Position? = null,
        status: TrackerStatus? = null,
        now: Long = System.currentTimeMillis(),
        allowInfo: Boolean = true
    ): Boolean {
        val name = TrackerStore.name(ctx, id)
        var alarm = false

        if (pos != null) {
            val fences = TrackerStore.fences(ctx, id)
            if (fences.isNotEmpty()) {
                val lastKey = TrackerStore.fenceStateKey(ctx, id)
                var key = ""
                fences.forEachIndexed { i, f ->
                    val outside = GeoUtils.distance(pos.lat, pos.lon, f.lat, f.lon) > f.radius
                    key += if (outside) '1' else '0'
                    val prev = lastKey.getOrNull(i) == '1'
                    if (i == 0) TrackerStore.setFenceOutside(ctx, outside, id)
                    if (outside != prev) {
                        // La primera evaluación no cuenta como "salida" si ya estaba fuera.
                        if (lastKey.isNotEmpty()) {
                            if (outside) {
                                Alerts.alarm(
                                    ctx, "$name salió de la zona segura ${i + 1}",
                                    "Está a ${GeoUtils.fmtDist(GeoUtils.distance(pos.lat, pos.lon, f.lat, f.lon))} del centro.", id
                                )
                                log(ctx, id, "Salida de zona segura ${i + 1}", now)
                                TrackerStore.addFenceEvent(ctx, "Salida de la zona ${f.name.ifBlank { "#${i + 1}" }}", now, id)
                                alarm = true
                            } else if (allowInfo) {
                                Alerts.info(ctx, "$name volvió a la zona segura ${i + 1}",
                                    "Está dentro del radio de ${GeoUtils.fmtDist(f.radius.toFloat())}.", Alerts.ID_FENCE, id)
                                TrackerStore.addFenceEvent(ctx, "Entrada en la zona ${f.name.ifBlank { "#${i + 1}" }}", now, id)
                            }
                        }
                        TrackerStore.setFenceState(ctx, i, outside, id)
                    }
                }
                TrackerStore.setFenceStateKey(ctx, key, id)
            }

            val limit = TrackerStore.speedLimit(ctx, id)
            if (limit > 0 && pos.speedKmh > limit) {
                Alerts.alarm(
                    ctx, "Exceso de velocidad · $name",
                    String.format(Locale.US, "%.0f km/h (límite %d km/h)", pos.speedKmh, limit), id
                )
                log(ctx, id, "Exceso de velocidad", now)
                alarm = true
            }
        }

        if (status != null) {
            status.battery?.let { TrackerStatus.batteryPercent(it) }?.let { pct ->
                val min = TrackerStore.batteryMin(ctx, id)
                if (min > 0 && pct < min && !TrackerStore.batteryLow(ctx, id)) {
                    TrackerStore.setBatteryLow(ctx, true, id)
                    Alerts.alarm(ctx, "Batería baja · $name", "Batería: ${pct.toInt()}% (aviso por debajo de $min%).", id)
                    log(ctx, id, "Batería baja", now)
                    alarm = true
                } else if (pct >= min + 5 && TrackerStore.batteryLow(ctx, id)) {
                    TrackerStore.setBatteryLow(ctx, false, id)
                }
            }
            val acc = status.acc
            if (!acc.isNullOrBlank()) {
                val prev = TrackerStore.lastAcc(ctx, id)
                if (prev != null && prev != acc && allowInfo) {
                    Alerts.info(ctx, "Contacto del vehículo · $name", "ACC ahora: $acc", Alerts.ID_STATUS, id)
                }
                TrackerStore.setLastAcc(ctx, acc, id)
            }
        }
        return alarm
    }
}
