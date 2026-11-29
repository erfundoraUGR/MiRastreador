package com.ernesto.mirastreador

import android.content.Context
import android.content.Intent

/**
 * Una sola consulta al panel, reutilizada por el trabajo periódico y por el
 * servicio en vivo. Guarda la posición y avisa a la interfaz aunque esté cerrada.
 */
object WebSync {
    fun sync(ctx: Context, id: String): Boolean {
        if (!TrackerStore.webOn(ctx, id)) return false
        val (pos, status) = WebTrack.fetchWithStatus(ctx, id)
        if (pos == null && status == null) return false
        if (pos != null) TrackerStore.add(ctx, pos, id)
        if (status != null && status.hasData()) TrackerStore.setStatus(ctx, status, id)
        ctx.sendBroadcast(Intent(TrackerStore.ACTION_UPDATE).setPackage(ctx.packageName))
        TrackerWidget.updateAll(ctx)
        return true
    }
}
