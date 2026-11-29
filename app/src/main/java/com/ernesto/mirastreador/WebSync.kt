package com.ernesto.mirastreador

import android.content.Context
import android.content.Intent
import kotlin.math.min

/**
 * Una sola consulta al panel, reutilizada por el trabajo periódico y por el
 * servicio en vivo. Guarda la posición y avisa a la interfaz aunque esté cerrada.
 *
 * Los fallos de red ya no detienen el bucle: se cuenta el número de intentos
 * fallidos y el llamador aplica un backoff creciente.
 */
object WebSync {
    private const val MAX_FAILS = 6

    data class Result(val ok: Boolean, val reason: String = "", val failCount: Int = 0)

    fun sync(ctx: Context, id: String, allowInfo: Boolean = true): Result {
        if (!TrackerStore.webOn(ctx, id)) return Result(false, "Seguimiento web desactivado")
        return try {
            val r = WebTrack.fetchFull(ctx, id)
            if (r.pos == null && r.status == null) {
                val fails = TrackerStore.webFails(ctx, id) + 1
                TrackerStore.setWebFails(ctx, fails, id)
                TrackerStore.setWebLastError(ctx, r.diag.ifBlank { "El panel no devolvió datos" }, id)
                return Result(false, r.diag.ifBlank { "El panel no devolvió datos" }, min(fails, MAX_FAILS))
            }
            TrackerStore.setWebFails(ctx, 0, id)
            TrackerStore.setWebLastError(ctx, "", id)
            if (r.pos != null) TrackerStore.add(ctx, r.pos, id)
            var alarm = false
            if (r.status != null && r.status.hasData()) {
                TrackerStore.setStatus(ctx, r.status, id)
                if (AlertEngine.evaluate(ctx, id, status = r.status, allowInfo = allowInfo)) alarm = true
            }
            if (r.pos != null && AlertEngine.evaluate(ctx, id, pos = r.pos, allowInfo = allowInfo)) alarm = true
            if (alarm && TrackerStore.vigilOn(ctx, id)) VigilanceWorker.start(ctx, id, sendNow = false)
            if (r.device != null) TrackerStore.setDeviceInfo(ctx, r.device, id)
            ctx.sendBroadcast(Intent(TrackerStore.ACTION_UPDATE).setPackage(ctx.packageName))
            TrackerWidget.updateAll(ctx)
            Result(true)
        } catch (e: Exception) {
            val fails = TrackerStore.webFails(ctx, id) + 1
            TrackerStore.setWebFails(ctx, fails, id)
            val reason = e.message ?: "Error de red"
            TrackerStore.setWebLastError(ctx, reason, id)
            Result(false, reason, min(fails, MAX_FAILS))
        }
    }

    /** 30 s, 2 min, 5 min… con un pequeño jitter para no sincronizar todos a la vez. */
    fun backoffMs(failCount: Int): Long {
        val base = when {
            failCount <= 1 -> 30_000L
            failCount == 2 -> 120_000L
            else -> 300_000L
        }
        return base + (Math.random() * 5_000).toLong()
    }
}
