package com.ernesto.mirastreador

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Acciones rápidas de las notificaciones, sin abrir la app. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(Alerts.EXTRA_TRACKER) ?: TrackerStore.currentId(ctx)
        when (intent.action) {
            ACTION_LOCATE -> SmsSender.send(ctx, Commands.text(ctx, "locate", id), id)
            ACTION_STOP_LIVE -> {
                TrackerStore.setWebLive(ctx, false, id)
                LiveTrackService.stop(ctx)
                WebTrackWorker.scheduleAll(ctx)
            }
        }
    }

    companion object {
        const val ACTION_LOCATE = "com.ernesto.mirastreador.ALERT_LOCATE"
        const val ACTION_STOP_LIVE = "com.ernesto.mirastreador.ALERT_STOP_LIVE"
    }
}
