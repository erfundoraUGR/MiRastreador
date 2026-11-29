package com.ernesto.mirastreador

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager

/** Confirma si el SMS llegó al operador para no mostrar «esperando» si no salió. */
class SmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != SmsSender.ACTION_SENT) return
        val id = intent.getStringExtra(Alerts.EXTRA_TRACKER) ?: TrackerStore.currentId(ctx)
        val result = resultCode
        if (result == Activity.RESULT_OK) {
            TrackerStore.setLastRequestAt(ctx, System.currentTimeMillis(), id)
            TrackerStore.setSmsError(ctx, "", id)
        } else {
            val detail = when (result) {
                SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "fallo del operador"
                SmsManager.RESULT_ERROR_NO_SERVICE -> "sin cobertura"
                SmsManager.RESULT_ERROR_NULL_PDU -> "PDU nulo"
                SmsManager.RESULT_ERROR_RADIO_OFF -> "radio apagado"
                else -> "código $result"
            }
            TrackerStore.setSmsError(ctx, "No se pudo enviar el SMS ($detail)", id)
            Alerts.info(ctx, "SMS no enviado · ${TrackerStore.name(ctx, id)}",
                "El teléfono no pudo enviar el comando ($detail).", Alerts.ID_REPLY, id)
        }
        ctx.sendBroadcast(Intent(TrackerStore.ACTION_UPDATE).setPackage(ctx.packageName))
        TrackerWidget.updateAll(ctx)
    }
}
