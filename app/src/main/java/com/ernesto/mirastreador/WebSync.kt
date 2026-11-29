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
        val pos = WebTrack.fetch(ctx, id) ?: return false
        TrackerStore.add(ctx, pos, id)
        ctx.sendBroadcast(Intent(TrackerStore.ACTION_UPDATE).setPackage(ctx.packageName))
        TrackerWidget.updateAll(ctx)
        return true
    }
}
